package com.github.mytv.core.update

import android.content.Context
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

enum class MirrorKind { PREFIX, RAW_HOST }

/** One update route. [prefix] is a URL prefix for [MirrorKind.PREFIX], a host for [MirrorKind.RAW_HOST]. */
data class UpdateMirror(
    val id: String,
    val label: String,
    val prefix: String,
    val kind: MirrorKind,
    val tier: Int,
    val enabled: Boolean = true,
) {
    fun urlFor(target: String): String? = when (kind) {
        MirrorKind.PREFIX ->
            if (prefix.isEmpty()) target else prefix.trimEnd('/') + "/" + target
        MirrorKind.RAW_HOST ->
            if (target.startsWith(RAW_URL_PREFIX)) {
                target.replaceFirst(RAW_URL_PREFIX, "https://${prefix.trimEnd('/')}/")
            } else {
                null
            }
    }
}

private const val RAW_URL_PREFIX = "https://raw.githubusercontent.com/"

const val TIER_FAST = 0
const val TIER_DIRECT = 1
const val TIER_SLOW = 2
const val TIER_RAW_ONLY = 3

/**
 * Compiled-in routes are the offline fallback; the gitee list only refreshes them.
 * A remote mirror can add or override a route, but direct stays available.
 */
object UpdateMirrors {
    const val AUTO = "auto"
    const val DIRECT = "direct"
    const val REMOTE_LIST_URL = "https://gitee.com/mytv-android/my-mirror/raw/master/mirrors.json"

    private const val SCHEMA = "mytv.mirror/v1"
    private const val PREFS_NAME = "launcher_mirrors"
    private const val KEY_LIST = "list"
    private const val KEY_LIST_AT = "list_at"
    private const val LIST_TTL_MS = 6L * 60 * 60 * 1000
    private const val MAX_REMOTE_ENTRIES = 40
    private const val USER_AGENT = "myLauncher-Android"

    val builtIn: List<UpdateMirror> = listOf(
        UpdateMirror(DIRECT, "github.com", "", MirrorKind.PREFIX, TIER_DIRECT),
        UpdateMirror("gh-proxy.org", "gh-proxy.org", "https://gh-proxy.org/", MirrorKind.PREFIX, TIER_FAST),
        UpdateMirror("gh-proxy.com", "gh-proxy.com", "https://gh-proxy.com/", MirrorKind.PREFIX, TIER_FAST),
        UpdateMirror("ghfile.geekertao.top", "ghfile.geekertao.top", "https://ghfile.geekertao.top/", MirrorKind.PREFIX, TIER_FAST),
        UpdateMirror("ghfast.top", "ghfast.top", "https://ghfast.top/", MirrorKind.PREFIX, TIER_FAST),
        UpdateMirror("gh.3w.pm", "gh.3w.pm", "https://gh.3w.pm/", MirrorKind.PREFIX, TIER_FAST),
        UpdateMirror("cors.isteed.cc", "cors.isteed.cc", "https://cors.isteed.cc/", MirrorKind.PREFIX, TIER_FAST),
        UpdateMirror("ghproxy.net", "ghproxy.net", "https://ghproxy.net/", MirrorKind.PREFIX, TIER_SLOW),
        UpdateMirror("raw.githack.com", "raw.githack.com", "raw.githack.com", MirrorKind.RAW_HOST, TIER_RAW_ONLY),
        UpdateMirror("rawcdn.githack.com", "rawcdn.githack.com", "rawcdn.githack.com", MirrorKind.RAW_HOST, TIER_RAW_ONLY),
        UpdateMirror("githack.com", "githack.com", "githack.com", MirrorKind.RAW_HOST, TIER_RAW_ONLY),
    )

    /** Mirrors only rewrite GitHub hosts; custom update URLs (mock server, LAN) stay untouched. */
    fun isMirrorable(target: String): Boolean {
        val host = runCatching { URI(target.trim()).host?.lowercase() }.getOrNull() ?: return false
        return host == "github.com" || host == "www.github.com" ||
            host == "api.github.com" || host == "raw.githubusercontent.com"
    }

    fun candidates(
        routes: List<UpdateMirror>,
        target: String,
        selectedId: String,
    ): List<UpdateMirror> {
        val applicable = routes.filter { it.enabled && it.urlFor(target) != null }
        val pinned = applicable.firstOrNull { it.id == selectedId } ?: return applicable
        return listOf(pinned) + applicable.filterNot { it.id == pinned.id }
    }

    fun routes(context: Context): List<UpdateMirror> {
        val cached = runCatching { prefs(context).getString(KEY_LIST, "").orEmpty() }.getOrDefault("")
        return merge(builtIn, parseRemote(cached).orEmpty())
    }

    fun merge(builtIn: List<UpdateMirror>, remote: List<UpdateMirror>): List<UpdateMirror> {
        if (remote.isEmpty()) return builtIn.filter { it.enabled }.sortedBy { it.tier }
        val merged = LinkedHashMap<String, UpdateMirror>()
        builtIn.forEach { merged[it.id] = it }
        remote.forEach { merged[it.id] = it }
        merged[DIRECT]?.let { direct ->
            merged[DIRECT] = direct.copy(tier = TIER_DIRECT, enabled = true)
        }
        return merged.values
            .filter { it.enabled }
            .sortedBy { it.tier }
    }

    fun parseRemote(body: String): List<UpdateMirror>? {
        if (body.isBlank()) return null
        val root = runCatching { JSONObject(body) }.getOrNull() ?: return null
        if (root.optString("schema") != SCHEMA) return null
        val array = root.optJSONArray("mirrors") ?: return emptyList()
        val result = ArrayList<UpdateMirror>(array.length())
        val seen = HashSet<String>()
        for (index in 0 until array.length()) {
            if (result.size >= MAX_REMOTE_ENTRIES) break
            val entry = array.optJSONObject(index) ?: continue
            val id = entry.optString("id").trim()
            val base = entry.optString("base").trim()
            if (id.isEmpty() || base.isEmpty() || !seen.add(id)) continue
            val kind = if (entry.optString("kind").equals("raw_host", ignoreCase = true)) {
                MirrorKind.RAW_HOST
            } else {
                MirrorKind.PREFIX
            }
            val prefix = when (kind) {
                MirrorKind.PREFIX -> base.trimEnd('/') + "/"
                MirrorKind.RAW_HOST -> base.trimEnd('/')
            }
            val checkUrl = if (kind == MirrorKind.RAW_HOST) "https://$prefix/" else prefix
            if (!isSafeBase(checkUrl)) continue
            result += UpdateMirror(
                id = id,
                label = entry.optString("label").trim().ifBlank { id },
                prefix = prefix,
                kind = kind,
                tier = entry.optInt("tier", TIER_FAST).coerceIn(TIER_FAST, TIER_RAW_ONLY),
                enabled = entry.optBoolean("enabled", true),
            )
        }
        return result
    }

    suspend fun refreshIfStale(context: Context): Boolean {
        val cachedAt = runCatching { prefs(context).getLong(KEY_LIST_AT, 0L) }.getOrDefault(0L)
        if (System.currentTimeMillis() - cachedAt < LIST_TTL_MS) return false
        return refresh(context)
    }

    suspend fun refresh(context: Context): Boolean = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            connection = URL(REMOTE_LIST_URL).openConnection() as HttpURLConnection
            connection.requestMethod = "GET"
            connection.connectTimeout = 6_000
            connection.readTimeout = 10_000
            connection.setRequestProperty("User-Agent", USER_AGENT)
            connection.setRequestProperty("Cache-Control", "no-cache")
            if (connection.responseCode !in 200..299) return@withContext false
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            if (parseRemote(body) == null) return@withContext false
            prefs(context).edit()
                .putString(KEY_LIST, body)
                .putLong(KEY_LIST_AT, System.currentTimeMillis())
                .apply()
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        } finally {
            connection?.disconnect()
        }
    }

    private fun isSafeBase(base: String): Boolean {
        val uri = runCatching { URI(base.trim()) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        if (!uri.userInfo.isNullOrEmpty()) return false
        if (uri.rawQuery != null || uri.rawFragment != null) return false
        if (uri.port != -1 && uri.port != 443) return false
        val host = uri.host?.lowercase() ?: return false
        return !isLocalHost(host)
    }

    private fun isLocalHost(host: String): Boolean {
        val normalized = host.trim().trimEnd('.').lowercase()
        if (normalized.isEmpty()) return true
        if (normalized == "localhost" || normalized.endsWith(".localhost") ||
            normalized.endsWith(".local") || normalized.endsWith(".lan") ||
            normalized.endsWith(".internal") || normalized.endsWith(".home.arpa")
        ) {
            return true
        }
        val bare = normalized.removePrefix("[").removeSuffix("]")
        if (bare.isEmpty()) return false
        if (bare.all { it in '0'..'9' || it == '.' }) return true
        if (bare.contains(':')) return true
        if (bare.startsWith("0x", ignoreCase = true)) return true
        return bare.all { it in '0'..'9' } && bare.length in 8..10
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}

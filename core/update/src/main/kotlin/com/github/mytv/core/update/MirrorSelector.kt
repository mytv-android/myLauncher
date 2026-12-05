package com.github.mytv.core.update

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

fun interface MirrorProbe {
    /** Latency in milliseconds, or [Long.MAX_VALUE] when the route is not reachable. */
    suspend fun latencyMillis(url: String): Long
}

class HttpMirrorProbe(
    private val timeoutMs: Int = 3_000,
) : MirrorProbe {
    override suspend fun latencyMillis(url: String): Long {
        val started = System.nanoTime()
        val reachable = withTimeoutOrNull(timeoutMs.toLong() + 500) {
            withContext(Dispatchers.IO) {
                var connection: HttpURLConnection? = null
                try {
                    connection = URL(url).openConnection() as HttpURLConnection
                    connection.requestMethod = "HEAD"
                    connection.instanceFollowRedirects = true
                    connection.connectTimeout = timeoutMs
                    connection.readTimeout = timeoutMs
                    connection.useCaches = false
                    connection.setRequestProperty("User-Agent", USER_AGENT)
                    val code = connection.responseCode
                    code in 200..399 || code == 405
                } catch (_: Exception) {
                    false
                } finally {
                    connection?.disconnect()
                }
            }
        } == true
        return if (reachable) (System.nanoTime() - started) / 1_000_000 else Long.MAX_VALUE
    }

    private companion object {
        const val USER_AGENT = "myLauncher-Android"
    }
}

object MirrorOrdering {
    /** Sorts reachable routes by latency; unreachable routes stay at the end as a fallback. */
    suspend fun probeOrder(
        routes: List<UpdateMirror>,
        target: String,
        probe: MirrorProbe,
    ): List<UpdateMirror> = coroutineScope {
        routes.map { route ->
            async {
                val url = route.urlFor(target)
                route to if (url == null) Long.MAX_VALUE else probe.latencyMillis(url)
            }
        }.awaitAll()
            .sortedWith(compareBy({ it.second }, { it.first.tier }))
            .map { it.first }
    }
}

/**
 * Resolves the routes for one target. Auto probes every route and takes the fastest;
 * a pinned route is tried first and the rest is speed ordered as fallback.
 */
class MirrorSelector(
    private val context: Context,
    private val probe: MirrorProbe = HttpMirrorProbe(),
    private val now: () -> Long = System::currentTimeMillis,
) {
    private class Entry(val expiresAt: Long, val urls: List<String>)

    private val cache = HashMap<String, Entry>()

    fun invalidate() = synchronized(cache) { cache.clear() }

    suspend fun urls(target: String, selectedId: String): List<String> {
        if (!UpdateMirrors.isMirrorable(target)) return listOf(target)
        val key = selectedId + "\u0000" + target
        synchronized(cache) {
            cache[key]?.takeIf { now() < it.expiresAt }?.let { return it.urls }
        }
        val routes = UpdateMirrors.candidates(UpdateMirrors.routes(context), target, selectedId)
        val pinned = routes.firstOrNull { it.id == selectedId }
        val rest = if (pinned == null) routes else routes.filterNot { it.id == pinned.id }
        val ordered = if (pinned == null) {
            MirrorOrdering.probeOrder(rest, target, probe)
        } else {
            listOf(pinned) + MirrorOrdering.probeOrder(rest, target, probe)
        }
        val urls = ordered.mapNotNull { it.urlFor(target) }.distinct()
            .ifEmpty { listOf(target) }
        synchronized(cache) {
            if (cache.size > 32) cache.clear()
            cache[key] = Entry(now() + PROBE_TTL_MS, urls)
        }
        return urls
    }

    companion object {
        const val PROBE_TTL_MS = 5L * 60 * 1000
    }
}

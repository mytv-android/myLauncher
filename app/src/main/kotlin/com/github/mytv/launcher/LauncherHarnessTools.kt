package com.github.mytv.launcher

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaCodecList
import android.media.MediaMetadataRetriever
import android.net.ConnectivityManager
import android.os.Build
import com.github.mytv.core.ambient.AmbientQuality
import com.github.mytv.core.harness.JArray
import com.github.mytv.core.harness.JObject
import com.github.mytv.core.harness.LogcatFormat
import com.github.mytv.core.harness.LogRedaction
import com.github.mytv.core.harness.PendingToolCall
import com.github.mytv.core.harness.ToolPermission
import com.github.mytv.data.channels.ChannelEntry
import com.github.mytv.data.channels.ChannelProgram
import com.github.mytv.data.channels.WatchNextEntry
import com.github.mytv.data.harness.HarnessToolFacade
import com.github.mytv.data.harness.PlaybackEventRecorder
import com.github.mytv.data.harness.ToolPreview
import com.github.mytv.data.media.UserClips
import java.io.File
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

class LauncherHarnessTools(
    private val controller: LauncherHarnessController,
) : HarnessToolFacade {
    private val model get() = controller.model
    private val context get() = controller.appContext
    private val versions = context.getSharedPreferences("harness_settings_meta", android.content.Context.MODE_PRIVATE)
    private val webClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .build()

    override fun readGranted(category: String): Boolean = controller.preferenceBoolean("read_$category")

    override fun grantRead(category: String, granted: Boolean) {
        if (category in LauncherHarnessController.READ_CATEGORIES) controller.setPreferenceBoolean("read_$category", granted)
    }

    override suspend fun preview(call: PendingToolCall, arguments: JObject): ToolPreview =
        withContext(Dispatchers.Main.immediate) { previewOnMain(call, arguments) }

    private fun previewOnMain(call: PendingToolCall, arguments: JObject): ToolPreview {
        val definition = com.github.mytv.core.harness.HarnessCatalog.tool(call.name)
            ?: throw IllegalArgumentException("UNKNOWN_TOOL")
        val permission = definition.permission
        val preview = when (call.name) {
            "settings.set" -> {
                val key = arguments.optString("key")
                val setting = SETTINGS.firstOrNull { it.key == key } ?: throw IllegalArgumentException("SETTING_NOT_ALLOWED")
                val value = normalizedValue(setting, arguments.opt("value"))
                ToolPreview(call.callId, call.name, permission, "settings.set", key,
                    JObject().put("value", model.harnessSettingValue(key)).put("version", settingVersion(key)).toString(),
                    JObject().put("value", value).toString())
            }
            "watchlist.set" -> {
                val content = resolveContent(arguments.optString("contentId"))
                ToolPreview(call.callId, call.name, permission, "watchlist.set", content.title,
                    JObject().put("included", inWatchlist(arguments.optString("contentId"))).toString(),
                    JObject().put("included", arguments.optBoolean("included")).toString(), "media")
            }
            "apps.organize" -> {
                val app = model.apps.firstOrNull { it.packageName == arguments.optString("packageName") }
                    ?: throw IllegalArgumentException("APP_NOT_FOUND")
                ToolPreview(call.callId, call.name, permission, arguments.optString("action"), app.label,
                    JObject().put("hidden", app.tag in model.hiddenApps)
                        .put("folders", JArray(model.folders.filter { app.tag in it.apps }.map { it.id }.toMutableList())).toString(),
                    JObject().put("action", arguments.optString("action")).put("folderId", arguments.optString("folderId"))
                        .put("targetIndex", arguments.optInt("targetIndex", -1)).toString(), "apps")
            }
            "channels.set_visibility" -> {
                val channel = channel(arguments.optString("channelId"))
                ToolPreview(call.callId, call.name, permission, "channels.set_visibility", channel.title,
                    JObject().put("visible", channel.approved).toString(),
                    JObject().put("visible", arguments.optBoolean("visible")).toString())
            }
            "network.probe" -> ToolPreview(call.callId, call.name, permission, "network.probe",
                PlaybackEventRecorder.redactedOrigin(arguments.optString("origin")), null,
                JObject().put("method", "HEAD").put("body", false).toString())
            "web.search" -> ToolPreview(call.callId, call.name, permission, "web.search", arguments.optString("query"),
                null, JObject().put("service", "DuckDuckGo").put("query", arguments.optString("query")).toString())
            "logs.app" -> ToolPreview(call.callId, call.name, permission, "logs.app", "launcher app log", null, null, "logs")
            "logs.logcat" -> ToolPreview(call.callId, call.name, permission, "logs.logcat",
                if (arguments.optString("scope").ifBlank { "launcher" } == "system") "system logcat" else "launcher logcat",
                null, null, "logs")
            else -> ToolPreview(call.callId, call.name, permission, call.name,
                targetFor(call.name, arguments), null, null, categoryOf(call.name))
        }
        return preview
    }

    private suspend fun <T> onMain(block: () -> T): T = withContext(Dispatchers.Main.immediate) { block() }

    override suspend fun execute(call: PendingToolCall, arguments: JObject): JObject {
        val target = targetFor(call.name, arguments).take(80)
        return try {
            val result = executeTool(call, arguments)
            val error = result.optJSONObject("error")
            if (error != null) {
                LauncherAppLog.w("Tool", "${call.name} failed target=$target code=${error.optString("code")}")
            } else {
                LauncherAppLog.i("Tool", "${call.name} ok target=$target")
            }
            result
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            LauncherAppLog.w("Tool", "${call.name} error target=$target: ${error.message}")
            throw error
        }
    }

    private suspend fun executeTool(call: PendingToolCall, arguments: JObject): JObject = when (call.name) {
        "app.get_context" -> onMain { appContextJson() }
        "settings.search" -> onMain { settingsSearch(arguments.optString("query")) }
        "settings.set" -> onMain { setSetting(arguments) }
        "ui.open" -> {
            val route = arguments.optString("route")
            require(onMain { model.harnessOpenRoute(route) }) { "ROUTE_NOT_ALLOWED" }
            JObject().put("opened", route)
        }
        "content.search" -> onMain { contentSearch(arguments) }
        "content.open" -> onMain { openContent(arguments.optString("contentId")) }
        "watchlist.set" -> onMain { setWatchlist(arguments) }
        "history.query" -> {
            val range = timeRange(arguments)
            controller.history.query(range.first, range.second, arguments.optInt("limit", 50), arguments.optString("cursor").toLongOrNull() ?: 0)
        }
        "history.aggregate" -> {
            val range = timeRange(arguments)
            controller.history.aggregate(range.first, range.second)
        }
        "playback.get_status" -> onMain { playbackStatus() }
        "playback.list_events" -> {
            val sessionId = arguments.optString("sessionId")
            require(sessionId.length <= 80) { "INVALID_SESSION" }
            if (sessionId.isBlank()) controller.playback.sessions(arguments.optInt("limit", 100))
            else controller.playback.events(sessionId, arguments.optInt("limit", 2000))
        }
        "logs.app" -> appLogQuery(arguments)
        "logs.logcat" -> logcatQuery(arguments)
        "media.inspect" -> inspectMedia(arguments.optString("mediaId"))
        "device.get_capabilities" -> onMain { deviceCapabilities() }
        "network.probe" -> probe(arguments.optString("origin"))
        "apps.list" -> onMain { appsList(arguments.optString("query")) }
        "apps.organize" -> onMain { organizeApp(arguments) }
        "channels.list" -> onMain { channelsList(arguments.optString("query")) }
        "channels.set_visibility" -> onMain {
            val channel = channel(arguments.optString("channelId"))
            val visible = arguments.optBoolean("visible")
            model.harnessSetChannelVisibility(channel, visible)
            JObject().put("channelId", channel.rowId).put("visible", visible)
        }
        "web.search" -> webSearch(arguments.optString("query"))
        else -> throw IllegalArgumentException("UNKNOWN_TOOL")
    }

    private fun appContextJson(): JObject {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        return JObject().put("page", model.page).put("focus", model.focus.current?.tag)
            .put("appVersion", info.versionName).put("sdk", Build.VERSION.SDK_INT)
            .put("glassTier", model.glassTier.name).put("deviceTier", model.deviceTier.name)
            .put("restrictedMode", model.restrictedMode).put("ambientSource", model.ambientState.source.wireName)
    }

    private fun settingsSearch(query: String): JObject {
        val needle = query.trim().lowercase()
        val items = SETTINGS.filter { needle.isEmpty() || needle in it.key.lowercase() || needle in it.label.lowercase() }
        return JObject().put("items", JArray().apply {
            items.forEach { setting ->
                put(JObject().put("key", setting.key).put("label", setting.label).put("type", setting.type)
                    .put("value", model.harnessSettingValue(setting.key)).put("allowedValues", JArray(setting.allowed.toMutableList()))
                    .put("version", settingVersion(setting.key)))
            }
        }).put("writable", true)
    }

    private fun setSetting(arguments: JObject): JObject {
        val key = arguments.optString("key")
        val setting = SETTINGS.firstOrNull { it.key == key } ?: throw IllegalArgumentException("SETTING_NOT_ALLOWED")
        val expected = arguments.optInt("expectedVersion", -1)
        synchronized(versions) {
            val current = settingVersion(key)
            require(expected == current) { "STALE_SETTING_VERSION" }
            val value = normalizedValue(setting, arguments.opt("value"))
            val written = model.harnessWriteSetting(key, value)
            require(written == value) { "SETTING_READBACK_MISMATCH" }
            val next = current + 1
            versions.edit().putInt(key, next).apply()
            return JObject().put("key", key).put("value", written).put("version", next).put("readBack", true)
        }
    }

    private fun settingVersion(key: String): Int = versions.getInt(key, 0)

    private fun normalizedValue(setting: SettingDefinition, raw: Any?): String {
        val value = when (setting.type) {
            "boolean" -> when (raw) {
                is Boolean -> raw.toString()
                is String -> raw.toBooleanStrictOrNull()?.toString()
                else -> null
            }
            "number" -> when (raw) {
                is Number -> raw.toString()
                is String -> raw.toDoubleOrNull()?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() }
                else -> null
            }
            else -> raw as? String
        } ?: throw IllegalArgumentException("INVALID_SETTING_VALUE")
        require(value in setting.allowed) { "SETTING_VALUE_NOT_ALLOWED" }
        return value
    }

    private fun contentSearch(arguments: JObject): JObject {
        val query = arguments.optString("query").trim().lowercase()
        val type = arguments.optString("type")
        val limit = arguments.optInt("limit", 12).coerceIn(1, 12)
        val seen = mutableSetOf<String>()
        val found = mutableListOf<JObject>()
        fun add(id: String, title: String, kind: String, source: String, subtitle: String = "", duration: Long = 0) {
            if (found.size >= limit || !seen.add(id) || query.isNotEmpty() && query !in title.lowercase() && query !in subtitle.lowercase()) return
            if (type.isNotBlank() && type != kind) return
            found += JObject().put("contentId", id).put("title", title).put("type", kind)
                .put("source", source).put("subtitle", subtitle).put("durationMs", duration)
        }
        model.continueItems.forEach { entry -> add(entry.key, entry.title, "watch_next", entry.packageName, entry.description.orEmpty(), entry.durationMillis) }
        model.watchlistEntries.forEach { entry -> add(entry.key, entry.title, "watchlist", entry.packageName, entry.description.orEmpty(), entry.durationMillis) }
        val visibleRows = model.channelEntries.filter { it.approved }.map { it.rowId }.toSet()
        model.channelPrograms.forEach { (row, programs) ->
            if (row in visibleRows) programs.forEach { program ->
                add(program.tag, program.title, if (program.isChannel) "live" else "program", program.packageName,
                    program.description.orEmpty(), program.durationMillis)
            }
        }
        UserClips.files(context).forEach { file -> add(UserClips.idOf(file), file.name, "own_video", "myLauncher", duration = UserClips.durationMs(context, file) ?: 0) }
        return JObject().put("scope", "visible_launcher_content_and_authorized_local_media")
            .put("items", JArray(found.toMutableList())).put("truncated", found.size == limit)
    }

    private fun openContent(id: String): JObject {
        val content = resolveContent(id)
        val opened = when (val resolved = content.resolved) {
            is WatchNextEntry -> model.launchWatchNextOwned(resolved)
            is ChannelProgram -> model.launchProgramOwned(resolved)
            is File -> model.harnessOpenClip(resolved)
            else -> false
        }
        require(opened) { "CONTENT_OPEN_FAILED" }
        return JObject().put("opened", id).put("title", content.title)
    }

    private fun setWatchlist(arguments: JObject): JObject {
        val id = arguments.optString("contentId")
        val included = arguments.optBoolean("included")
        val content = resolveContent(id)
        val entry = when (val resolved = content.resolved) {
            is WatchNextEntry -> resolved
            is ChannelProgram -> resolved.toWatchNext()
            else -> throw IllegalArgumentException("CONTENT_NOT_WATCHLISTABLE")
        }
        model.harnessSetWatchlist(entry, included)
        return JObject().put("contentId", id).put("included", included)
    }

    private fun resolveContent(id: String): ResolvedContent {
        require(id.length <= 600) { "CONTENT_NOT_FOUND" }
        model.continueItems.firstOrNull { it.key == id }?.let { return ResolvedContent(id, it.title, it) }
        model.watchlistEntries.firstOrNull { it.key == id || it.watchlistKey == id }?.let { return ResolvedContent(id, it.title, it) }
        model.channelPrograms.values.flatten().firstOrNull { it.tag == id }?.let { program ->
            require(model.channelEntries.any { it.approved && it.rowId == program.rowId }) { "CONTENT_NOT_VISIBLE" }
            return ResolvedContent(id, program.title, program)
        }
        if (id.startsWith("own:")) {
            val file = UserClips.fileOf(context, id.removePrefix("own:")) ?: throw IllegalArgumentException("CONTENT_NOT_FOUND")
            return ResolvedContent(id, file.name, file)
        }
        throw IllegalArgumentException("CONTENT_NOT_FOUND")
    }

    private fun inWatchlist(id: String): Boolean {
        val content = resolveContent(id).resolved
        val key = when (content) {
            is WatchNextEntry -> content.watchlistKey
            is ChannelProgram -> content.toWatchNext().watchlistKey
            else -> return false
        }
        return model.watchlistEntries.any { it.watchlistKey == key }
    }

    private fun playbackStatus(): JObject = JObject()
        .put("viewerVisible", model.page == "viewer")
        .put("player", JObject().put("visible", model.page == "player")
            .put("state", model.playerHandle.status.state).put("positionMs", model.playerHandle.status.positionMs)
            .put("durationMs", model.playerHandle.status.durationMs))
        .put("ambient", JObject().put("source", model.ambientState.source.wireName)
            .put("state", model.ambientState.player.wireName).put("positionMs", model.ambientState.positionMs)
            .put("clipId", model.ambientState.clip?.id).put("origin", PlaybackEventRecorder.redactedOrigin(model.ambientState.clip?.url)))
        .put("scope", "launcher_owned_only")

    private suspend fun inspectMedia(id: String): JObject = withContext(Dispatchers.IO) {
        val resolved = resolveContent(id).resolved as? File ?: throw IllegalArgumentException("LOCAL_MEDIA_NOT_FOUND")
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(resolved.absolutePath)
            val mime = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE).orEmpty()
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val hasVideo = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes"
            val hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
            JObject().put("mediaId", id).put("name", resolved.name).put("containerMime", mime)
                .put("durationMs", duration).put("width", width).put("height", height)
                .put("hasVideo", hasVideo).put("hasAudio", hasAudio).put("pathIncluded", false)
                .put("decoderAvailable", hasVideo && decoderAvailable(mime))
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun decoderAvailable(mime: String): Boolean {
        if (mime.isBlank()) return false
        return try {
            MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.any { info ->
                !info.isEncoder && info.supportedTypes.any { it.equals(mime, true) }
            }
        } catch (_: Exception) { false }
    }

    private fun readLogsGranted(): Boolean =
        context.checkSelfPermission(Manifest.permission.READ_LOGS) == PackageManager.PERMISSION_GRANTED

    private fun appLogQuery(arguments: JObject): JObject {
        val level = LogcatFormat.normalizeLevel(arguments.optString("level"), 'I').toString().replace('V', 'D').replace('F', 'E')
            .replace('A', 'E')
        val lines = arguments.optInt("lines", 120).coerceIn(1, 300)
        val minutes = arguments.optInt("minutes", 60).coerceIn(0, 1440)
        val query = arguments.optString("query").take(120)
        val result = LauncherAppLog.read(level, query, minutes, lines)
        val entries = JArray(result.entries.map { entry ->
            JObject().put("time", entry.timeMillis).put("level", entry.level).put("tag", entry.tag).put("message", entry.message)
        }.toMutableList())
        return JObject().put("source", "launcher app log").put("level", level).put("count", result.entries.size)
            .put("totalMatched", result.matched).put("truncated", result.truncated)
            .put("fileSizeBytes", result.fileSizeBytes).put("entries", entries).put("untrustedData", true)
    }

    private fun logcatQuery(arguments: JObject): JObject {
        val scope = arguments.optString("scope").ifBlank { "launcher" }
        require(scope == "launcher" || scope == "system") { "INVALID_LOG_SCOPE" }
        val level = LogcatFormat.normalizeLevel(arguments.optString("level"), 'I')
        val lines = arguments.optInt("lines", 120).coerceIn(1, 300)
        val minutes = arguments.optInt("minutes", 30).coerceIn(0, 1440)
        val tag = arguments.optString("tag").trim().take(80)
        val query = arguments.optString("query").trim().take(120)
        val systemAllowed = readLogsGranted()
        if (scope == "system" && !systemAllowed) {
            return JObject().put("error", JObject().put("code", "LOG_ACCESS_DENIED")
                .put("message", "READ_LOGS is not granted; only launcher-process logcat is available"))
        }
        val fetch = (lines * 12 + 600).coerceIn(300, 6000)
        val raw = runLogcat(listOf("-d", "-v", "epoch", "-t", fetch.toString()))
        val now = System.currentTimeMillis()
        val since = if (minutes > 0) now - minutes * 60_000L else 0L
        val pid = if (scope == "launcher") android.os.Process.myPid() else null
        val parsed = LogcatFormat.parse(raw)
        val (selected, truncated) = LogcatFormat.filter(parsed, level, tag, query, since, pid, lines)
        val entries = JArray(selected.map { line ->
            JObject().put("time", line.timeMillis).put("pid", line.pid).put("tid", line.tid)
                .put("level", line.level.toString()).put("tag", line.tag)
                .put("message", LogRedaction.redact(line.message).take(1000))
        }.toMutableList())
        return JObject().put("scope", scope).put("level", level).put("count", entries.length)
            .put("truncated", truncated).put("systemScopeAvailable", systemAllowed)
            .put("entries", entries).put("untrustedData", true)
    }

    private fun runLogcat(arguments: List<String>): String {
        val process = try {
            ProcessBuilder(listOf("/system/bin/logcat") + arguments).redirectErrorStream(false).start()
        } catch (error: Exception) {
            throw IllegalStateException("LOGCAT_UNAVAILABLE", error)
        }
        val out = StringBuilder()
        val reader = Thread {
            runCatching {
                process.inputStream.bufferedReader().use { input ->
                    val buffer = CharArray(8192)
                    var total = 0
                    while (total < 2 * 1024 * 1024) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        out.append(buffer, 0, count)
                        total += count
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        try {
            if (!process.waitFor(6, TimeUnit.SECONDS)) process.destroyForcibly()
            reader.join(1000)
        } catch (_: InterruptedException) {
            process.destroyForcibly()
        } finally {
            runCatching { process.errorStream.close() }
            runCatching { process.inputStream.close() }
            runCatching { process.destroy() }
        }
        return synchronized(out) { out.toString() }
    }

    private fun deviceCapabilities(): JObject {
        val metrics = context.resources.displayMetrics
        val connectivity = context.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val capabilities = connectivity?.getNetworkCapabilities(connectivity.activeNetwork)
        val network = when {
            capabilities == null -> "unknown"
            capabilities.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            capabilities.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            else -> "other"
        }
        val codecs = JArray()
        try {
            MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.filter { !it.isEncoder }.forEach { info ->
                info.supportedTypes.forEach { type -> codecs.put(type.lowercase()) }
            }
        } catch (_: Exception) { }
        val uniqueCodecs = JArray((0 until codecs.length).mapNotNull { codecs.opt(it)?.toString() }.distinct().sorted().toMutableList())
        return JObject().put("sdk", Build.VERSION.SDK_INT).put("manufacturer", Build.MANUFACTURER)
            .put("model", Build.MODEL).put("widthPixels", metrics.widthPixels).put("heightPixels", metrics.heightPixels)
            .put("densityDpi", metrics.densityDpi).put("networkType", network).put("decoderMimes", uniqueCodecs)
            .put("fingerprintIncluded", false).put("serialIncluded", false).put("ipIncluded", false)
            .put("ambientQuality", model.harnessSettingValue("ambient_quality"))
            .put("readLogsGranted", readLogsGranted())
            .put("logcatScopes", JArray(if (readLogsGranted()) mutableListOf("launcher", "system") else mutableListOf("launcher")))
    }

    private suspend fun probe(rawOrigin: String): JObject = withContext(Dispatchers.IO) {
        val origin = PlaybackEventRecorder.redactedOrigin(rawOrigin)
        require(origin.isNotBlank() && origin == rawOrigin.trim().trimEnd('/')) { "ORIGIN_ONLY_REQUIRED" }
        val sessions = controller.playback.sessions(100).optJSONArray("sessions")
        var registered = false
        if (sessions != null) for (index in 0 until sessions.length) {
            val session = sessions.optJSONObject(index) ?: continue
            if (session.optString("origin") == origin && session.optString("lastError").isNotBlank()) registered = true
        }
        require(registered) { "ORIGIN_NOT_REGISTERED_FROM_FAILED_PLAYBACK" }
        val request = Request.Builder().url(origin).head().header("User-Agent", controller.userAgent()).build()
        webClient.newCall(request).execute().use { response ->
            if (response.code in 300..399) return@withContext JObject().put("origin", origin)
                .put("status", response.code).put("redirectBlocked", true)
            JObject().put("origin", origin).put("status", response.code)
                .put("contentType", response.header("Content-Type")).put("server", response.header("Server"))
                .put("bodyRead", false)
        }
    }

    private fun appsList(query: String): JObject {
        val needle = query.trim().lowercase()
        val items = model.apps.filter { needle.isEmpty() || needle in it.label.lowercase() || needle in it.packageName.lowercase() }
        return JObject().put("apps", JArray().apply {
            items.forEach { app -> put(JObject().put("packageName", app.packageName).put("className", app.className)
                .put("label", app.label).put("versionCode", app.versionCode).put("hidden", app.tag in model.hiddenApps)
                .put("folderIds", JArray(model.folders.filter { app.tag in it.apps }.map { it.id }.toMutableList()))) }
        }).put("scope", "authorized_launcher_apps")
    }

    private fun organizeApp(arguments: JObject): JObject {
        val packageName = arguments.optString("packageName")
        val action = arguments.optString("action")
        require(action in setOf("hide", "show", "move", "group", "ungroup")) { "APP_ACTION_NOT_ALLOWED" }
        val result = model.harnessOrganizeApp(packageName, action, arguments.optString("folderId"), arguments.optInt("targetIndex", -1))
        return JObject().put("packageName", packageName).put("action", action).put("changed", result)
    }

    private fun channelsList(query: String): JObject {
        val needle = query.trim().lowercase()
        return JObject().put("channels", JArray().apply {
            model.manageChannels().filter { needle.isEmpty() || needle in it.title.lowercase() || needle in it.packageName.lowercase() }
                .forEach { channel -> put(JObject().put("channelId", channel.rowId).put("title", channel.title)
                    .put("packageName", channel.packageName).put("visible", channel.approved).put("browsable", channel.browsable)
                    .put("series", channel.series)) }
        })
    }

    private suspend fun webSearch(query: String): JObject = withContext(Dispatchers.IO) {
        require(query.isNotBlank() && query.length <= 500) { "INVALID_QUERY" }
        val url = "https://html.duckduckgo.com/html/?q=" + URLEncoder.encode(query, "UTF-8")
        val request = Request.Builder().url(url).header("User-Agent", controller.userAgent()).build()
        webClient.newCall(request).execute().use { response ->
            require(response.isSuccessful) { "WEB_SEARCH_HTTP_${response.code}" }
            val raw = response.body?.source()?.readUtf8(256 * 1024).orEmpty()
            val results = JArray()
            val pattern = Regex("<a[^>]+class=\"result__a\"[^>]+href=\"([^\"]+)\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL)
            pattern.findAll(raw).take(8).forEach { match ->
                val href = decodeHtml(match.groupValues[1])
                val title = decodeHtml(match.groupValues[2].replace(Regex("<[^>]+>"), ""))
                val actual = href.substringAfter("uddg=", "").substringBefore('&').takeIf { it.isNotBlank() }
                    ?.let { java.net.URLDecoder.decode(it, "UTF-8") } ?: href
                val uri = runCatching { URI(actual) }.getOrNull()
                if ((uri?.scheme == "http" || uri?.scheme == "https") && !uri.host.isNullOrBlank()) {
                    results.put(JObject().put("title", title.take(300)).put("url", actual.take(2000)).put("source", uri.host))
                }
            }
            JObject().put("query", query).put("results", results).put("untrustedData", true)
                .put("localPlayabilityVerified", false)
        }
    }

    private fun channel(id: String): ChannelEntry = model.manageChannels().firstOrNull { it.rowId == id }
        ?: throw IllegalArgumentException("CHANNEL_NOT_FOUND")

    private fun timeRange(arguments: JObject): Pair<Long, Long> {
        val from = arguments.optLong("fromMillis", -1)
        val to = arguments.optLong("toMillis", -1)
        require(from >= 0 && to > from && to - from <= 366L * 24 * 60 * 60 * 1000) { "INVALID_TIME_RANGE" }
        return from to to
    }

    private fun categoryOf(tool: String): String? = when {
        tool.startsWith("history.") -> "history"
        tool.startsWith("playback.") -> "playback"
        tool.startsWith("apps.") -> "apps"
        tool.startsWith("media.") || tool == "content.search" -> "media"
        tool.startsWith("logs.") -> "logs"
        else -> null
    }

    private fun targetFor(tool: String, arguments: JObject): String = when (tool) {
        "settings.set" -> arguments.optString("key")
        "ui.open" -> arguments.optString("route")
        "logs.app" -> arguments.optString("query").ifBlank { "app.log" }
        "logs.logcat" -> arguments.optString("scope").ifBlank { "launcher" } + ":" + arguments.optString("level").ifBlank { "I" }
        "media.inspect", "content.open", "watchlist.set" -> arguments.optString("contentId").ifBlank { arguments.optString("mediaId") }
        "channels.set_visibility" -> arguments.optString("channelId")
        "network.probe" -> arguments.optString("origin")
        "web.search" -> arguments.optString("query")
        "content.search" -> arguments.optString("query")
        "history.query", "history.aggregate" -> "${arguments.optLong("fromMillis")}..${arguments.optLong("toMillis")}"
        "playback.list_events" -> arguments.optString("sessionId").ifBlank { "recent" }
        "media.inspect" -> arguments.optString("mediaId")
        "apps.list" -> arguments.optString("query").ifBlank { "apps" }
        else -> tool
    }

    private fun decodeHtml(raw: String): String = raw.replace("&amp;", "&").replace("&quot;", "\"")
        .replace("&#x27;", "'").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">").trim()

    private data class SettingDefinition(val key: String, val label: String, val type: String, val allowed: List<String>)
    private data class ResolvedContent(val id: String, val title: String, val resolved: Any)

    companion object {
        private val SETTINGS = listOf(
            SettingDefinition("color_source", "Dynamic color source", "string", listOf("content", "icon", "wallpaper", "fixed")),
            SettingDefinition("glass_tier", "Glass tier", "string", listOf("auto", "T1", "T2", "T3")),
            SettingDefinition("scheme_style", "Color scheme style", "string", listOf("tonal", "content", "vibrant", "expressive")),
            SettingDefinition("contrast", "Contrast", "number", listOf("0", "0.5", "1")),
            SettingDefinition("high_contrast_focus", "High contrast focus", "boolean", listOf("true", "false")),
            SettingDefinition("ambient_idle_s", "Ambient idle seconds", "number", listOf("0", "10", "30", "60")),
            SettingDefinition("saver_idle_s", "Screensaver idle seconds", "number", listOf("0", "60", "300", "600", "1800", "3600")),
            SettingDefinition(AmbientSources.KEY_SOURCE, "Ambient source", "string", listOf("aerial", "own", "photo", "bing", "wallpaper")),
            SettingDefinition(AmbientSources.KEY_OWN_LOOP, "Own video loop", "string", listOf("all", "one")),
            SettingDefinition(AmbientSources.KEY_PHOTO_ROTATE, "Photo rotation", "boolean", listOf("true", "false")),
            SettingDefinition("ambient_quality", "Ambient decoder quality", "string",
                listOf("h264_1080p", "hevc_4k", "dolby_vision_4k")),
        )
    }
}

private fun ChannelProgram.toWatchNext(): WatchNextEntry = WatchNextEntry(
    packageName = packageName,
    internalProviderId = internalId,
    id = id,
    title = title,
    posterArtUri = posterArtUri,
    intentUri = intentUri,
    durationMillis = durationMillis,
    playbackPositionMillis = playbackPositionMillis,
    type = type,
    seasonNumber = seasonNumber,
    episodeNumber = episodeNumber,
    lastEngagementTimeMillis = lastEngagementTimeMillis,
    description = description,
)

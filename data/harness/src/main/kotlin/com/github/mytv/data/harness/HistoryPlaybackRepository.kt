package com.github.mytv.data.harness

import android.content.Context
import com.github.mytv.core.harness.JArray
import com.github.mytv.core.harness.JObject
import java.net.URI
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class HistoryRepository(context: Context, private val database: HarnessDatabase) {
    private val preferences = context.applicationContext.getSharedPreferences("harness_privacy", Context.MODE_PRIVATE)
    private val dao get() = database.historyPlaybackDao()

    val collectionEnabled: Boolean get() = preferences.getBoolean("history_collection", false)

    fun setCollectionEnabled(enabled: Boolean) {
        preferences.edit().putBoolean("history_collection", enabled).apply()
    }

    suspend fun record(
        type: String,
        contentId: String,
        title: String,
        sourcePackage: String,
        durationMs: Long = 0,
        positionMs: Long = 0,
    ) = withContext(Dispatchers.IO) {
        if (!collectionEnabled) return@withContext
        require(type in TYPES) { "UNKNOWN_HISTORY_TYPE" }
        dao.insertHistory(HistoryEventEntity(
            type = type,
            contentId = contentId.take(500),
            title = title.take(500),
            sourcePackage = sourcePackage.take(200),
            timestamp = System.currentTimeMillis(),
            durationMs = durationMs.coerceAtLeast(0),
            positionMs = positionMs.coerceAtLeast(0),
        ))
        dao.pruneHistory(System.currentTimeMillis() - RETENTION_MS)
    }

    suspend fun query(from: Long, to: Long, limit: Int = 50, cursor: Long = 0): JObject = withContext(Dispatchers.IO) {
        val safeLimit = limit.coerceIn(1, 50)
        val items = dao.history(from, to, cursor, safeLimit)
        JObject().put("scope", "launcher_only").put("items", JArray().apply { items.forEach { put(it.json()) } })
            .put("nextCursor", if (items.size == safeLimit) items.last().id.toString() else "")
            .put("truncated", items.size == safeLimit)
    }

    suspend fun aggregate(from: Long, to: Long): JObject = withContext(Dispatchers.IO) {
        val items = dao.historyForAggregate(from, to)
        val byType = JObject()
        items.groupingBy { it.type }.eachCount().forEach { (type, count) -> byType.put(type, count) }
        val latest = items.groupBy { it.contentId }.mapNotNull { (_, entries) -> entries.maxByOrNull { it.timestamp } }
        JObject().put("scope", "launcher_only").put("fromMillis", from).put("toMillis", to)
            .put("eventCount", items.size).put("contentOpens", items.count { it.type == "content_opened" })
            .put("uniqueContent", items.map { it.contentId }.distinct().size)
            .put("unfinished", latest.count { it.durationMs > 0 && it.positionMs < it.durationMs })
            .put("byType", byType).put("rawEntriesIncluded", false)
    }

    suspend fun clear() = withContext(Dispatchers.IO) { dao.clearHistory() }

    private fun HistoryEventEntity.json() = JObject().put("id", id).put("type", type).put("contentId", contentId)
        .put("title", title).put("sourcePackage", sourcePackage).put("timestamp", timestamp)
        .put("durationMs", durationMs).put("positionMs", positionMs)

    companion object {
        private val TYPES = setOf("content_opened", "playback_started", "playback_progress", "playback_finished", "search_performed")
        private const val RETENTION_MS = 30L * 24 * 60 * 60 * 1000
    }
}

class PlaybackEventRecorder(private val database: HarnessDatabase) {
    private val dao get() = database.historyPlaybackDao()

    suspend fun startSession(owner: String, mediaId: String, title: String, sourceUrl: String?, quality: String = ""): String =
        withContext(Dispatchers.IO) {
            val id = UUID.randomUUID().toString()
            val now = System.currentTimeMillis()
            dao.putPlaybackSession(PlaybackSessionEntity(id, owner.take(20), mediaId.take(500), title.take(500), redactedOrigin(sourceUrl), now, 0, "", quality.take(80)))
            insertEvent(id, "session_started", "", 0, 0, JObject().put("owner", owner).put("quality", quality))
            id
        }

    suspend fun record(
        sessionId: String,
        type: String,
        code: String = "",
        positionMs: Long = 0,
        durationMs: Long = 0,
        details: JObject = JObject(),
    ) = withContext(Dispatchers.IO) {
        insertEvent(sessionId, type, code, positionMs, durationMs, details)
        if (type == "error") {
            dao.playbackSession(sessionId)?.let { dao.putPlaybackSession(it.copy(lastError = code.take(120))) }
        }
    }

    suspend fun finishSession(sessionId: String, positionMs: Long = 0, durationMs: Long = 0) = withContext(Dispatchers.IO) {
        insertEvent(sessionId, "released", "", positionMs, durationMs, JObject())
        dao.playbackSession(sessionId)?.let { dao.putPlaybackSession(it.copy(endedAt = System.currentTimeMillis())) }
    }

    suspend fun sessions(limit: Int = 100): JObject = withContext(Dispatchers.IO) {
        val items = dao.playbackSessions(limit.coerceIn(1, 100))
        JObject().put("sessions", JArray().apply {
            items.forEach { session -> put(JObject().put("sessionId", session.id).put("owner", session.owner)
                .put("mediaId", session.mediaId).put("title", session.title).put("origin", session.origin)
                .put("startedAt", session.startedAt).put("endedAt", session.endedAt)
                .put("lastError", session.lastError).put("quality", session.quality)) }
        }).put("source", "launcher_owned_playback_only")
    }

    suspend fun events(sessionId: String, limit: Int = 2000): JObject = withContext(Dispatchers.IO) {
        val items = dao.playbackEvents(sessionId, limit.coerceIn(1, 2000))
        JObject().put("sessionId", sessionId).put("events", JArray().apply {
            items.forEach { event -> put(JObject().put("seq", event.seq).put("timestamp", event.timestamp)
                .put("type", event.type).put("code", event.code).put("positionMs", event.positionMs)
                .put("durationMs", event.durationMs).put("details", JObject(event.details))) }
        })
    }

    private suspend fun insertEvent(sessionId: String, type: String, code: String, positionMs: Long, durationMs: Long, details: JObject) {
        val sequence = dao.lastPlaybackSequence(sessionId) + 1
        dao.insertPlaybackEvent(PlaybackEventEntity(
            sessionId = sessionId,
            seq = sequence,
            timestamp = System.currentTimeMillis(),
            type = type.take(60),
            code = code.take(120),
            positionMs = positionMs.coerceAtLeast(0),
            durationMs = durationMs.coerceAtLeast(0),
            details = details.toString().let { raw ->
                if (raw.length <= 2000) raw else JObject().put("truncated", true).put("summary", raw.take(1500)).toString()
            },
        ))
        dao.prunePlaybackEvents(sessionId)
        dao.prunePlaybackSessions()
        dao.pruneOrphanPlaybackEvents()
    }

    companion object {
        @Volatile private var instance: PlaybackEventRecorder? = null
        fun get(context: Context): PlaybackEventRecorder = instance ?: synchronized(this) {
            instance ?: PlaybackEventRecorder(HarnessDatabase.get(context)).also { instance = it }
        }

        fun redactedOrigin(raw: String?): String {
            if (raw.isNullOrBlank()) return ""
            return try {
                val uri = URI(raw)
                if (uri.scheme.isNullOrBlank() || uri.host.isNullOrBlank()) "" else buildString {
                    append(uri.scheme.lowercase()).append("://").append(uri.host.lowercase())
                    if (uri.port >= 0) append(':').append(uri.port)
                }
            } catch (_: Exception) { "" }
        }
    }
}

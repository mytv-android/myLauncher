package com.github.mytv.data.harness

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

@Entity(tableName = "harness_history")
data class HistoryEventEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Long = 0,
    @ColumnInfo(name = "type") val type: String,
    @ColumnInfo(name = "content_id") val contentId: String,
    @ColumnInfo(name = "title") val title: String,
    @ColumnInfo(name = "source_package") val sourcePackage: String,
    @ColumnInfo(name = "timestamp") val timestamp: Long,
    @ColumnInfo(name = "duration_ms") val durationMs: Long,
    @ColumnInfo(name = "position_ms") val positionMs: Long,
)

@Entity(tableName = "harness_playback_sessions")
data class PlaybackSessionEntity(
    @PrimaryKey @ColumnInfo(name = "id") val id: String,
    @ColumnInfo(name = "owner") val owner: String,
    @ColumnInfo(name = "media_id") val mediaId: String,
    @ColumnInfo(name = "title") val title: String,
    @ColumnInfo(name = "origin") val origin: String,
    @ColumnInfo(name = "started_at") val startedAt: Long,
    @ColumnInfo(name = "ended_at") val endedAt: Long,
    @ColumnInfo(name = "last_error") val lastError: String,
    @ColumnInfo(name = "quality") val quality: String,
)

@Entity(tableName = "harness_playback_events")
data class PlaybackEventEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Long = 0,
    @ColumnInfo(name = "session_id") val sessionId: String,
    @ColumnInfo(name = "seq") val seq: Long,
    @ColumnInfo(name = "timestamp") val timestamp: Long,
    @ColumnInfo(name = "type") val type: String,
    @ColumnInfo(name = "code") val code: String,
    @ColumnInfo(name = "position_ms") val positionMs: Long,
    @ColumnInfo(name = "duration_ms") val durationMs: Long,
    @ColumnInfo(name = "details") val details: String,
)

@Dao
interface HistoryPlaybackDao {
    @Insert
    suspend fun insertHistory(event: HistoryEventEntity): Long

    @Query("SELECT * FROM harness_history WHERE timestamp >= :from AND timestamp <= :to AND (:cursor = 0 OR id < :cursor) ORDER BY timestamp DESC LIMIT :limit")
    suspend fun history(from: Long, to: Long, cursor: Long, limit: Int): List<HistoryEventEntity>

    @Query("SELECT * FROM harness_history WHERE timestamp >= :from AND timestamp <= :to ORDER BY timestamp DESC LIMIT 5000")
    suspend fun historyForAggregate(from: Long, to: Long): List<HistoryEventEntity>

    @Query("DELETE FROM harness_history")
    suspend fun clearHistory()

    @Query("DELETE FROM harness_history WHERE timestamp < :before")
    suspend fun pruneHistory(before: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putPlaybackSession(session: PlaybackSessionEntity)

    @Query("SELECT * FROM harness_playback_sessions ORDER BY started_at DESC LIMIT :limit")
    suspend fun playbackSessions(limit: Int = 100): List<PlaybackSessionEntity>

    @Query("SELECT * FROM harness_playback_sessions WHERE id = :id")
    suspend fun playbackSession(id: String): PlaybackSessionEntity?

    @Query("SELECT COALESCE(MAX(seq), 0) FROM harness_playback_events WHERE session_id = :sessionId")
    suspend fun lastPlaybackSequence(sessionId: String): Long

    @Insert
    suspend fun insertPlaybackEvent(event: PlaybackEventEntity)

    @Query("SELECT * FROM harness_playback_events WHERE session_id = :sessionId ORDER BY seq LIMIT :limit")
    suspend fun playbackEvents(sessionId: String, limit: Int = 2000): List<PlaybackEventEntity>

    @Query("DELETE FROM harness_playback_sessions WHERE id NOT IN (SELECT id FROM harness_playback_sessions ORDER BY started_at DESC LIMIT 100)")
    suspend fun prunePlaybackSessions()

    @Query("DELETE FROM harness_playback_events WHERE session_id NOT IN (SELECT id FROM harness_playback_sessions)")
    suspend fun pruneOrphanPlaybackEvents()

    @Query("DELETE FROM harness_playback_events WHERE session_id = :sessionId AND id NOT IN (SELECT id FROM harness_playback_events WHERE session_id = :sessionId ORDER BY seq DESC LIMIT 2000)")
    suspend fun prunePlaybackEvents(sessionId: String)
}

package com.github.mytv.feature.viewer

import com.github.mytv.core.harness.JObject
import com.github.mytv.data.harness.PlaybackEventRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Serializes playback recorder calls on a private IO coroutine.
 *
 * The session is opened asynchronously and every command is queued in FIFO order, so events wait
 * for the session ID without blocking the main thread. [finish] drains queued events before closing
 * the session, and the queue survives composable disposal until that final write completes.
 */
internal class PlaybackSessionRecorder(
    private val recorder: PlaybackEventRecorder,
    owner: String,
    mediaId: String,
    title: String,
    sourceUrl: String?,
    quality: String,
) {
    private sealed interface Command {
        class Event(
            val type: String,
            val code: String,
            val positionMs: Long,
            val durationMs: Long,
            val details: JObject,
        ) : Command

        class Finish(val positionMs: Long, val durationMs: Long) : Command
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val commands = Channel<Command>(Channel.UNLIMITED)
    private val finished = AtomicBoolean(false)

    init {
        scope.launch {
            try {
                val sessionId = try {
                    recorder.startSession(owner, mediaId, title, sourceUrl, quality)
                } catch (_: Exception) {
                    commands.cancel()
                    return@launch
                }
                for (command in commands) {
                    when (command) {
                        is Command.Event -> try {
                            recorder.record(
                                sessionId = sessionId,
                                type = command.type,
                                code = command.code,
                                positionMs = command.positionMs,
                                durationMs = command.durationMs,
                                details = command.details,
                            )
                        } catch (_: Exception) {
                            // Recording failures must never interrupt playback.
                        }

                        is Command.Finish -> {
                            try {
                                recorder.finishSession(sessionId, command.positionMs, command.durationMs)
                            } catch (_: Exception) {
                                // Recording failures must never interrupt playback.
                            }
                            break
                        }
                    }
                }
            } finally {
                commands.cancel()
                scope.cancel()
            }
        }
    }

    fun record(
        type: String,
        positionMs: Long = 0L,
        durationMs: Long = 0L,
        code: String = "",
        details: JObject = JObject(),
    ) {
        if (!finished.get()) {
            commands.trySend(Command.Event(type, code, positionMs.coerceAtLeast(0L), durationMs.coerceAtLeast(0L), details))
        }
    }

    fun finish(positionMs: Long, durationMs: Long) {
        if (finished.compareAndSet(false, true)) {
            commands.trySend(Command.Finish(positionMs.coerceAtLeast(0L), durationMs.coerceAtLeast(0L)))
        }
    }
}

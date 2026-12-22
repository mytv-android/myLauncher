package com.github.mytv.launcher

import com.github.mytv.core.ambient.AmbientClip
import com.github.mytv.core.ambient.AmbientPlaybackEvents
import com.github.mytv.core.ambient.AmbientQuality
import com.github.mytv.core.harness.JObject
import com.github.mytv.data.harness.HistoryRepository
import com.github.mytv.data.harness.PlaybackEventRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

class HarnessAmbientPlaybackEvents(
    private val recorder: PlaybackEventRecorder,
    private val history: HistoryRepository?,
    private val owner: String,
) : AmbientPlaybackEvents {
    private sealed interface Command {
        class Start(val clip: AmbientClip, val quality: AmbientQuality) : Command
        class Event(
            val type: String,
            val code: String,
            val positionMs: Long,
            val durationMs: Long,
            val details: Map<String, Any?>,
        ) : Command
        class Finish(val positionMs: Long, val durationMs: Long) : Command
    }

    private val commands = Channel<Command>(Channel.UNLIMITED)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private var active = false

    init {
        scope.launch {
            var sessionId: String? = null
            var mediaId = ""
            var title = ""
            try {
                for (command in commands) {
                    when (command) {
                        is Command.Start -> {
                            LauncherAppLog.i("Ambient", "play clip=${command.clip.id.take(80)} quality=${command.quality.name}")
                            val sourceUrl = command.clip.urlFor(command.quality).takeIf { it.startsWith("http://") || it.startsWith("https://") }
                            sessionId = runCatching {
                                recorder.startSession(owner, command.clip.id, command.clip.title.ifBlank { command.clip.id },
                                    sourceUrl, command.quality.name)
                            }.getOrNull()
                            mediaId = command.clip.id
                            title = command.clip.title.ifBlank { command.clip.id }
                            if (sessionId != null) runCatching {
                                history?.record("playback_started", mediaId, title, "myLauncher", command.clip.durationMs)
                            }
                        }
                        is Command.Event -> {
                            if (command.type.contains("error") || command.code.contains("error")) {
                                LauncherAppLog.w("Ambient", "${command.type} code=${command.code} pos=${command.positionMs} dur=${command.durationMs}")
                            } else {
                                LauncherAppLog.d("Ambient", "${command.type} code=${command.code} pos=${command.positionMs}")
                            }
                            sessionId?.let { id ->
                                val details = JObject().apply { command.details.forEach { (key, value) -> put(key, value) } }
                                runCatching {
                                    recorder.record(id, command.type, command.code, command.positionMs, command.durationMs, details)
                                }
                            }
                        }
                        is Command.Finish -> {
                            sessionId?.let { id ->
                                runCatching { recorder.finishSession(id, command.positionMs, command.durationMs) }
                                runCatching {
                                    history?.record("playback_finished", mediaId, title, "myLauncher",
                                        command.durationMs, command.positionMs)
                                }
                            }
                            sessionId = null
                        }
                    }
                }
            } finally {
                scope.cancel()
            }
        }
    }

    override fun sessionStarted(clip: AmbientClip, quality: AmbientQuality) {
        synchronized(lock) {
            if (active) commands.trySend(Command.Finish(0L, 0L))
            active = true
            commands.trySend(Command.Start(clip, quality))
        }
    }

    override fun event(type: String, code: String, positionMs: Long, durationMs: Long, details: Map<String, Any?>) {
        if (synchronized(lock) { active }) {
            commands.trySend(Command.Event(type, code, positionMs.coerceAtLeast(0), durationMs.coerceAtLeast(0), details))
        }
    }

    override fun sessionFinished(positionMs: Long, durationMs: Long) {
        synchronized(lock) {
            if (!active) return
            active = false
            commands.trySend(Command.Finish(positionMs.coerceAtLeast(0), durationMs.coerceAtLeast(0)))
        }
    }
}

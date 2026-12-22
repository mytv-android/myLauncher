package com.github.mytv.launcher

import android.content.Context
import android.util.Log
import com.github.mytv.core.harness.AppLogCodec
import com.github.mytv.core.harness.AppLogEntry
import com.github.mytv.core.harness.LogRedaction
import java.io.File

data class AppLogRead(
    val entries: List<AppLogEntry>,
    val matched: Int,
    val truncated: Boolean,
    val fileSizeBytes: Long,
)

object LauncherAppLog {
    private const val MAX_BYTES = 256 * 1024
    private const val KEEP_BYTES = 128 * 1024
    private const val MAX_MESSAGE = 1000
    private val lock = Any()

    @Volatile
    private var logFile: File? = null

    fun init(context: Context) {
        if (logFile == null) synchronized(lock) {
            if (logFile == null) logFile = File(context.applicationContext.filesDir, "diag/app.log")
        }
    }

    fun d(tag: String, message: String) = write("D", tag, message)
    fun i(tag: String, message: String) = write("I", tag, message)
    fun w(tag: String, message: String) = write("W", tag, message)
    fun e(tag: String, message: String) = write("E", tag, message)

    private fun write(level: String, tag: String, message: String) {
        val safeTag = tag.take(40)
        val clean = LogRedaction.redact(message.replace('\n', ' ')).take(MAX_MESSAGE)
        when (level) {
            "E" -> Log.e(LOGCAT_TAG, "$safeTag: $clean")
            "W" -> Log.w(LOGCAT_TAG, "$safeTag: $clean")
            "D" -> Log.d(LOGCAT_TAG, "$safeTag: $clean")
            else -> Log.i(LOGCAT_TAG, "$safeTag: $clean")
        }
        val target = logFile ?: return
        val line = AppLogCodec.encode(AppLogEntry(System.currentTimeMillis(), level, safeTag, clean)) + "\n"
        runCatching {
            synchronized(lock) {
                target.parentFile?.mkdirs()
                target.appendText(line, Charsets.UTF_8)
                if (target.length() > MAX_BYTES) {
                    val trimmed = AppLogCodec.trim(target.readBytes(), MAX_BYTES, KEEP_BYTES)
                    target.writeBytes(trimmed)
                }
            }
        }
    }

    fun read(minLevel: String, query: String, minutes: Int, limit: Int): AppLogRead {
        val target = logFile ?: return AppLogRead(emptyList(), 0, false, 0)
        val bytes = synchronized(lock) {
            if (!target.isFile) return AppLogRead(emptyList(), 0, false, 0)
            runCatching { target.readBytes() }.getOrDefault(ByteArray(0))
        }
        val minimum = levelRank(minLevel)
        val since = if (minutes > 0) System.currentTimeMillis() - minutes * 60_000L else 0L
        val needle = query.trim()
        val matched = bytes.toString(Charsets.UTF_8).lineSequence()
            .mapNotNull { AppLogCodec.decode(it) }
            .filter { entry ->
                levelRank(entry.level) >= minimum &&
                    (since <= 0L || entry.timeMillis >= since) &&
                    (needle.isEmpty() || entry.message.contains(needle, ignoreCase = true) || entry.tag.contains(needle, ignoreCase = true))
            }
            .toList()
        val selected = matched.takeLast(limit)
        return AppLogRead(selected, matched.size, matched.size > limit, bytes.size.toLong())
    }

    private fun levelRank(level: String): Int = when (level.uppercase()) {
        "D" -> 1
        "I" -> 2
        "W" -> 3
        "E" -> 4
        else -> 0
    }

    private const val LOGCAT_TAG = "myLauncher"
}

package com.github.mytv.core.harness

object LogRedaction {
    private val patterns = listOf(
        Regex("(?i)(bearer\\s+)[A-Za-z0-9._~+/=-]{8,}"),
        Regex("(?i)((?:api[-_]?key|key|x-api-key|x-goog-api-key|authorization|access[-_]?token|refresh[-_]?token|token|secret|password)\\s*[=:]\\s*)([\"']?)[A-Za-z0-9._~+/=-]{6,}"),
    )

    fun redact(text: String): String {
        var out = text
        patterns.forEachIndexed { index, regex ->
            out = regex.replace(out) { match ->
                if (index == 0) match.groupValues[1] + "[redacted]"
                else match.groupValues[1] + match.groupValues[2] + "[redacted]"
            }
        }
        return out
    }
}

data class LogcatLine(
    val timeMillis: Long,
    val pid: Int,
    val tid: Int,
    val level: Char,
    val tag: String,
    val message: String,
)

data class AppLogEntry(
    val timeMillis: Long,
    val level: String,
    val tag: String,
    val message: String,
)

object LogcatFormat {
    private val epochRegex = Regex("^\\s*(\\d{9,})\\.(\\d{1,9})\\s+(\\d+)\\s+(\\d+)\\s+([VDIWEFA])\\s+(.*)$")

    fun levelRank(level: Char): Int = when (level) {
        'V' -> 0
        'D' -> 1
        'I' -> 2
        'W' -> 3
        'E' -> 4
        'F', 'A' -> 5
        else -> 0
    }

    fun normalizeLevel(raw: String, fallback: Char): Char {
        val value = raw.trim().uppercase().firstOrNull() ?: return fallback
        return if (value in "VDIWEFA") value else fallback
    }

    fun parse(raw: String): List<LogcatLine> {
        val lines = mutableListOf<LogcatLine>()
        raw.lineSequence().forEach { line ->
            if (line.isBlank() || line.startsWith("---------")) return@forEach
            val match = epochRegex.find(line)
            if (match != null) {
                val body = match.groupValues[6]
                val separator = body.indexOf(": ")
                val tag = if (separator >= 0) body.substring(0, separator).trim() else body.trim()
                val message = if (separator >= 0) body.substring(separator + 2) else ""
                val seconds = match.groupValues[1].toLongOrNull() ?: 0L
                val millis = match.groupValues[2].padEnd(3, '0').take(3).toLongOrNull() ?: 0L
                lines += LogcatLine(
                    timeMillis = seconds * 1000L + millis,
                    pid = match.groupValues[3].toIntOrNull() ?: 0,
                    tid = match.groupValues[4].toIntOrNull() ?: 0,
                    level = match.groupValues[5][0],
                    tag = tag,
                    message = message,
                )
            } else if (lines.isNotEmpty()) {
                val last = lines.removeAt(lines.size - 1)
                lines += last.copy(message = (last.message + "\n" + line).take(4000))
            }
        }
        return lines
    }

    fun filter(
        lines: List<LogcatLine>,
        minLevel: Char,
        tag: String,
        query: String,
        sinceMillis: Long,
        pid: Int?,
        limit: Int,
    ): Pair<List<LogcatLine>, Boolean> {
        val minimum = levelRank(minLevel)
        val matched = lines.filter { line ->
            (pid == null || line.pid == pid) &&
                levelRank(line.level) >= minimum &&
                (tag.isEmpty() || line.tag.contains(tag, ignoreCase = true)) &&
                (query.isEmpty() || line.message.contains(query, ignoreCase = true)) &&
                (sinceMillis <= 0L || line.timeMillis >= sinceMillis)
        }
        return matched.takeLast(limit) to (matched.size > limit)
    }
}

object AppLogCodec {
    fun encode(entry: AppLogEntry): String = JObject()
        .put("t", entry.timeMillis)
        .put("l", entry.level)
        .put("tag", entry.tag)
        .put("m", entry.message)
        .toString()

    fun decode(line: String): AppLogEntry? {
        val obj = runCatching { Json.parse(line) as? JObject }.getOrNull() ?: return null
        val time = obj.optLong("t", -1L)
        if (time < 0) return null
        return AppLogEntry(time, obj.optString("l", "I").take(1).uppercase(), obj.optString("tag"), obj.optString("m"))
    }

    fun trim(bytes: ByteArray, maxBytes: Int, keepBytes: Int): ByteArray {
        if (bytes.size <= maxBytes) return bytes
        var start = (bytes.size - keepBytes).coerceAtLeast(0)
        while (start < bytes.size && bytes[start] != '\n'.code.toByte()) start++
        if (start < bytes.size) start++
        return bytes.copyOfRange(start.coerceAtMost(bytes.size), bytes.size)
    }
}

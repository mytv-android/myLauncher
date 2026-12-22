package com.github.mytv.core.harness

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CharsetDecoder
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

data class SseEvent(val event: String = "message", val data: String = "", val id: String? = null)

private class IncrementalUtf8Decoder {
    private val decoder: CharsetDecoder = StandardCharsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPLACE)
        .onUnmappableCharacter(CodingErrorAction.REPLACE)
    private var pending = ByteArray(0)

    fun decode(bytes: ByteArray, end: Boolean): String {
        val input = pending + bytes
        var split = input.size
        if (!end) {
            var continuation = 0
            var index = input.size - 1
            while (index >= 0 && continuation < 3 && input[index].toInt() and 0xC0 == 0x80) {
                continuation++
                index--
            }
            if (index >= 0 && continuation > 0) {
                val lead = input[index].toInt() and 0xFF
                val expected = when {
                    lead and 0xE0 == 0xC0 -> 2
                    lead and 0xF0 == 0xE0 -> 3
                    lead and 0xF8 == 0xF0 -> 4
                    else -> 1
                }
                val available = input.size - index
                if (expected > available) split = index
            } else if (index >= 0) {
                val lead = input[index].toInt() and 0xFF
                val expected = when {
                    lead and 0xE0 == 0xC0 -> 2
                    lead and 0xF0 == 0xE0 -> 3
                    lead and 0xF8 == 0xF0 -> 4
                    else -> 1
                }
                if (expected > 1) split = index
            }
        }
        pending = if (split < input.size) input.copyOfRange(split, input.size) else ByteArray(0)
        if (split == 0 && !end) return ""
        val output = CharBuffer.allocate((split * decoder.maxCharsPerByte()).toInt() + pending.size + 4)
        val result = decoder.decode(ByteBuffer.wrap(input, 0, split), output, end)
        if (result.isError) throw CharacterCodingException()
        if (end) {
            val flushed = decoder.flush(output)
            if (flushed.isError) throw CharacterCodingException()
        }
        return String(output.array(), 0, output.position())
    }
}

private abstract class LineDecoder {
    private val utf8 = IncrementalUtf8Decoder()
    private val buffer = StringBuilder()

    fun accept(bytes: ByteArray): List<String> {
        buffer.append(utf8.decode(bytes, false))
        val lines = mutableListOf<String>()
        while (true) {
            val newline = buffer.indexOf("\n")
            if (newline < 0) break
            var line = buffer.substring(0, newline)
            buffer.delete(0, newline + 1)
            if (line.endsWith('\r')) line = line.dropLast(1)
            lines += line
        }
        return lines
    }

    fun finish(): List<String> {
        buffer.append(utf8.decode(ByteArray(0), true))
        if (buffer.isEmpty()) return emptyList()
        var line = buffer.toString()
        buffer.setLength(0)
        if (line.endsWith('\r')) line = line.dropLast(1)
        return listOf(line)
    }
}

class SseDecoder {
    private val lines = object : LineDecoder() {}
    private var eventName = "message"
    private var eventId: String? = null
    private val data = StringBuilder()

    fun accept(bytes: ByteArray): List<SseEvent> = lines.accept(bytes).flatMap { line ->
        if (line.isEmpty()) {
            listOfNotNull(dispatch())
        } else {
            consumeLine(line)
            emptyList()
        }
    }

    fun finish(): List<SseEvent> {
        val remaining = lines.finish().flatMap { line ->
            if (line.isEmpty()) listOfNotNull(dispatch()) else {
                consumeLine(line)
                emptyList()
            }
        }
        return remaining + listOfNotNull(dispatch())
    }

    private fun consumeLine(line: String) {
        if (line.startsWith(':')) return
        val colon = line.indexOf(':')
        val field = if (colon < 0) line else line.substring(0, colon)
        var value = if (colon < 0) "" else line.substring(colon + 1)
        if (value.startsWith(" ")) value = value.substring(1)
        when (field) {
            "event" -> eventName = value.ifEmpty { "message" }
            "data" -> {
                if (data.isNotEmpty()) data.append('\n')
                data.append(value)
            }
            "id" -> if (!value.contains('\u0000')) eventId = value
        }
    }

    private fun dispatch(): SseEvent? {
        if (data.isEmpty()) {
            eventName = "message"
            return null
        }
        val event = SseEvent(eventName, data.toString(), eventId)
        eventName = "message"
        data.setLength(0)
        return event
    }
}

class NdjsonDecoder {
    private val lines = object : LineDecoder() {}
    fun accept(bytes: ByteArray): List<String> = lines.accept(bytes).filter { it.isNotBlank() }
    fun finish(): List<String> = lines.finish().filter { it.isNotBlank() }
}

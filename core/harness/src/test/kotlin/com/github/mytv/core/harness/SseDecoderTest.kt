package com.github.mytv.core.harness

import org.junit.Assert.assertEquals
import org.junit.Test

class SseDecoderTest {
    private val stream = (
        ": heartbeat\r\n\r\n" +
            "id: run-1\nevent: text.delta\ndata: {\"text\":\"你" +
            "\"}\r\n\r\n" +
            "event: text.delta\ndata: {\"text\":\"好" +
            "\"}\n\n" +
            "event: text.delta\ndata: {\"text\":\"🙂" +
            "\"}\n\n" +
            "event: tool_call.delta\ndata: {\"part\":\"a" +
            "\"}\r\n\r\n" +
            "event: message\ndata: [DONE]\n\n"
        )

    @Test
    fun `every byte boundary produces the same events`() {
        val expected = decode(stream.toByteArray())
        for (split in stream.toByteArray().indices) {
            val decoder = SseDecoder()
            val bytes = stream.toByteArray()
            val actual = decoder.accept(bytes.copyOfRange(0, split)) +
                decoder.accept(bytes.copyOfRange(split, bytes.size)) + decoder.finish()
            assertEquals("split=$split", expected, actual)
        }
        val bytewise = SseDecoder()
        val actual = stream.toByteArray().flatMap { bytewise.accept(byteArrayOf(it)) } + bytewise.finish()
        assertEquals(expected, actual)
    }

    @Test
    fun `multiple lines are joined and comments are ignored`() {
        val decoder = SseDecoder()
        val events = decoder.accept(":ignored\n\nevent: custom\ndata: first\ndata: second\n\n".toByteArray())
        assertEquals(listOf(SseEvent("custom", "first\nsecond")), events)
    }

    private fun decode(bytes: ByteArray): List<SseEvent> {
        val decoder = SseDecoder()
        return decoder.accept(bytes) + decoder.finish()
    }
}

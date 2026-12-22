package com.github.mytv.core.harness

import org.junit.Assert.assertEquals
import org.junit.Test

class NdjsonDecoderTest {
    @Test
    fun `ndjson supports utf8 and arbitrary chunk boundaries`() {
        val bytes = "{\"message\":{\"content\":\"你好🙂\"}}\n{\"done\":true}\n".toByteArray()
        val expected = listOf("{\"message\":{\"content\":\"你好🙂\"}}", "{\"done\":true}")
        for (split in bytes.indices) {
            val decoder = NdjsonDecoder()
            val actual = decoder.accept(bytes.copyOfRange(0, split)) +
                decoder.accept(bytes.copyOfRange(split, bytes.size)) + decoder.finish()
            assertEquals("split=$split", expected, actual)
        }
    }
}

package com.github.mytv.core.harness

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogToolsTest {
    @Test
    fun `redacts bearer and key value pairs`() {
        val raw = "Authorization: Bearer abcdefghijk123 key=secretvalue999 password: hunter2api token=\"tok_12345678\" normal text"
        val redacted = LogRedaction.redact(raw)
        assertFalse(redacted.contains("abcdefghijk123"))
        assertFalse(redacted.contains("secretvalue999"))
        assertFalse(redacted.contains("tok_12345678"))
        assertTrue(redacted.contains("normal text"))
    }

    @Test
    fun `parses epoch logcat lines with continuation`() {
        val raw = """
            --------- beginning of main
            1797944894.282  1876  1890 I GnssLocationProvider: WakeLock released
            1797944895.298 3660 3660 E myLauncher: Tool logs.app error
            at stack.trace(File.kt:1)
        """.trimIndent()
        val lines = LogcatFormat.parse(raw)
        assertEquals(2, lines.size)
        assertEquals(1797944894282L, lines[0].timeMillis)
        assertEquals("GnssLocationProvider", lines[0].tag)
        assertEquals("WakeLock released", lines[0].message)
        assertEquals('E', lines[1].level)
        assertEquals(3660, lines[1].pid)
        assertTrue(lines[1].message.contains("at stack.trace"))
    }

    @Test
    fun `filters by level pid tag query time and limit`() {
        val lines = listOf(
            LogcatLine(1000, 1, 1, 'D', "myLauncher", "debug detail"),
            LogcatLine(2000, 1, 1, 'E', "myLauncher", "playback error token=abcdef123"),
            LogcatLine(3000, 2, 2, 'E', "Other", "other error"),
        )
        val (selected, truncated) = LogcatFormat.filter(lines, 'W', "mylauncher", "error", 0, 1, 5)
        assertEquals(1, selected.size)
        assertFalse(truncated)
        val (all, cut) = LogcatFormat.filter(lines, 'V', "", "", 0, null, 2)
        assertEquals(2, all.size)
        assertTrue(cut)
        assertEquals("other error", all.last().message)
        val (recent, _) = LogcatFormat.filter(lines, 'V', "", "", 2500, null, 10)
        assertEquals(1, recent.size)
        assertEquals(3000L, recent[0].timeMillis)
    }

    @Test
    fun `app log codec round trips and trims to line boundary`() {
        val entry = AppLogEntry(1234L, "W", "Harness", "line with \"quote\" and more")
        assertEquals(entry, AppLogCodec.decode(AppLogCodec.encode(entry)))
        val text = (1..20).joinToString("\n") { "line$it" } + "\n"
        val trimmed = AppLogCodec.trim(text.toByteArray(), maxBytes = 30, keepBytes = 20).toString(Charsets.UTF_8)
        assertTrue(trimmed.startsWith("line"))
        assertTrue(trimmed.endsWith("\n"))
        assertTrue(trimmed.length <= 20)
    }
}

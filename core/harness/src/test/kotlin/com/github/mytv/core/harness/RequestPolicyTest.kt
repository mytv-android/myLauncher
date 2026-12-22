package com.github.mytv.core.harness

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RequestPolicyTest {
    @Test
    fun `user agent is exact and strips controls`() {
        assertEquals("myHarness/1.0(myLauncher)", RequestPolicy.userAgent("1.0", "myLauncher"))
        assertEquals("myHarness/1.0(myLauncher)", RequestPolicy.userAgent("1.0\r\n()", "my(Launcher)\n"))
        assertEquals("myHarness/unknown(myLauncher)", RequestPolicy.userAgent(null, null))
    }

    @Test
    fun `cleartext is limited to private endpoints`() {
        assertEquals("http://127.0.0.1:11434", RequestPolicy.normalizeBaseUrl("http://127.0.0.1:11434/"))
        assertEquals("https://api.example.com/v1", RequestPolicy.normalizeBaseUrl("https://api.example.com/v1"))
        assertThrows(IllegalArgumentException::class.java) { RequestPolicy.normalizeBaseUrl("http://api.example.com") }
        assertThrows(IllegalArgumentException::class.java) { RequestPolicy.normalizeBaseUrl("https://user:secret@example.com") }
    }

    @Test
    fun `origin comparison includes scheme host and port`() {
        assertTrue(RequestPolicy.sameOrigin("https://example.com/v1", "https://example.com:443/v2"))
        assertFalse(RequestPolicy.sameOrigin("https://example.com/v1", "https://other.example/v1"))
        assertFalse(RequestPolicy.sameOrigin("http://127.0.0.1:11434", "http://127.0.0.1:11435"))
    }

    @Test
    fun `budget is enforced`() {
        val budget = RunBudget(maxRounds = 1, maxToolCalls = 1, maxHandoffs = 1)
        assertTrue(budget.beginRound())
        assertFalse(budget.beginRound())
        assertTrue(budget.beginToolCall())
        assertFalse(budget.beginToolCall())
        assertTrue(budget.beginHandoff())
        assertFalse(budget.beginHandoff())
    }
}

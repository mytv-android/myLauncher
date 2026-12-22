package com.github.mytv.data.harness

import com.github.mytv.core.harness.EndpointProfile
import com.github.mytv.core.harness.HarnessDialect
import com.github.mytv.core.harness.HarnessCatalog
import com.github.mytv.core.harness.JObject
import com.github.mytv.core.harness.PendingToolCall
import com.github.mytv.core.harness.ReasoningLevel
import com.github.mytv.core.harness.RequestPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderRequestFactoryTest {
    @Test
    fun `openai request carries exact UA auth tools and reasoning`() {
        val profile = profile().copy(reasoning = ReasoningLevel.HIGH, reasoningMapping = "openai-effort")
        val request = ProviderRequestFactory.build(profile, "secret-key", listOf(HarnessTurn.User("hello")),
            HarnessCatalog.agent(com.github.mytv.core.harness.HarnessAgent.GENERAL).toolNames.mapNotNull(HarnessCatalog::tool),
            "system", RequestPolicy.userAgent("1.0", "myLauncher"))
        assertEquals("https://api.example.com/v1/chat/completions", request.url.toString())
        assertEquals("myHarness/1.0(myLauncher)", request.headers["User-Agent"])
        assertEquals("Bearer secret-key", request.headers["Authorization"])
        val body = JObject(request.bodyJson)
        assertEquals("high", body.optString("reasoning_effort"))
        assertTrue(body.optJSONArray("tools")!!.length > 0)
        assertFalse(body.toString().contains("secret-key"))
    }

    @Test
    fun `anthropic tool result is grouped in a user message`() {
        val call = PendingToolCall("call-1", "settings.set", 0, "{}")
        val turns = listOf(
            HarnessTurn.Assistant("", listOf(call)),
            HarnessTurn.ToolResult("call-1", "settings.set", "{\"ok\":true}"),
        )
        val request = ProviderRequestFactory.build(profile(HarnessDialect.ANTHROPIC_MESSAGES), "secret", turns, emptyList(), "system", "ua")
        val messages = JObject(request.bodyJson).optJSONArray("messages")!!
        val result = messages.getJSONObject(1).optJSONArray("content")!!.getJSONObject(0)
        assertEquals("tool_result", result.optString("type"))
        assertEquals("call-1", result.optString("tool_use_id"))
        assertEquals("secret", request.headers["x-api-key"])
    }

    @Test
    fun `unknown reasoning mapping is rejected rather than omitted`() {
        val profile = profile().copy(reasoning = ReasoningLevel.HIGH, reasoningMapping = "auto")
        assertThrows(ProviderConfigurationException::class.java) {
            ProviderRequestFactory.build(profile, null, emptyList(), emptyList(), "system", "ua")
        }
    }

    @Test
    fun `gemini key is a header and never a query parameter`() {
        val profile = profile(HarnessDialect.GEMINI_GENERATE_CONTENT).copy(baseUrl = "https://generativelanguage.googleapis.com", model = "gemini-test")
        val request = ProviderRequestFactory.build(profile, "secret", emptyList(), emptyList(), "system", "ua")
        assertEquals("secret", request.headers["x-goog-api-key"])
        assertEquals("sse", request.url.queryParameter("alt"))
        assertFalse(request.url.toString().contains("secret"))
    }

    private fun profile(dialect: HarnessDialect = HarnessDialect.OPENAI_CHAT) = EndpointProfile(
        id = "one", name = "Test", dialect = dialect, baseUrl = "https://api.example.com/v1", model = "model",
    )
}

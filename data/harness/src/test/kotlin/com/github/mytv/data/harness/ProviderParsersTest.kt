package com.github.mytv.data.harness

import com.github.mytv.core.harness.HarnessDialect
import com.github.mytv.core.harness.NdjsonDecoder
import com.github.mytv.core.harness.ProviderEvent
import com.github.mytv.core.harness.ProviderStopReason
import com.github.mytv.core.harness.SseDecoder
import com.github.mytv.core.harness.ToolCallAggregator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderParsersTest {
    @Test
    fun `openai chat aggregates interleaved arguments and emits terminal state`() {
        val stream = "data: {\"choices\":[{\"delta\":{\"content\":\"你好\"}}]}\n\n" +
            "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call-1\",\"function\":{\"name\":\"settings.set\",\"arguments\":\"{\\\"key\\\":\"}}]}}]}\n\n" +
            "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":{\"arguments\":\"\\\"ambient.quality\\\",\\\"value\\\":\\\"1080p\\\",\\\"expectedVersion\\\":2}\"}}]}}]}\n\n" +
            "data: {\"choices\":[{\"finish_reason\":\"tool_calls\"}],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":3}}\n\n" +
            "data: [DONE]\n\n"
        val events = decodeAll(HarnessDialect.OPENAI_CHAT, stream)
        assertEquals("你好", events.filterIsInstance<ProviderEvent.TextDelta>().single().text)
        assertEquals("{\"key\":\"ambient.quality\",\"value\":\"1080p\",\"expectedVersion\":2}", ready(events).single().argumentsJson)
        assertEquals(ProviderStopReason.TOOL_CALLS, events.filterIsInstance<ProviderEvent.Finished>().single().stopReason)
    }

    @Test
    fun `responses does not duplicate argument deltas`() {
        val stream = event("response.output_item.added", "{\"type\":\"response.output_item.added\",\"item\":{\"id\":\"item-1\",\"type\":\"function_call\",\"call_id\":\"call-1\",\"name\":\"history.query\",\"arguments\":\"\"}}") +
            event("response.function_call_arguments.delta", "{\"type\":\"response.function_call_arguments.delta\",\"item_id\":\"item-1\",\"delta\":\"{\\\"limit\\\":\"}") +
            event("response.function_call_arguments.delta", "{\"type\":\"response.function_call_arguments.delta\",\"item_id\":\"item-1\",\"delta\":\"5}\"}") +
            event("response.function_call_arguments.done", "{\"type\":\"response.function_call_arguments.done\",\"item_id\":\"item-1\"}") +
            event("response.output_item.done", "{\"type\":\"response.output_item.done\",\"item\":{\"id\":\"item-1\",\"type\":\"function_call\",\"call_id\":\"call-1\",\"name\":\"history.query\",\"arguments\":\"{\\\"limit\\\":5}\"}}") +
            event("response.completed", "{\"type\":\"response.completed\",\"response\":{\"status\":\"completed\",\"output\":[]}}")
        val events = decodeAll(HarnessDialect.OPENAI_RESPONSES, stream)
        assertEquals("{\"limit\":5}", ready(events).single().argumentsJson)
        assertTrue(events.any { it is ProviderEvent.NativeEnvelope })
    }

    @Test
    fun `anthropic keeps native thinking but never displays it`() {
        val stream = event("message_start", "{\"type\":\"message_start\",\"message\":{\"usage\":{\"input_tokens\":9}}}") +
            event("content_block_start", "{\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"thinking\",\"thinking\":\"\"}}") +
            event("content_block_delta", "{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"thinking_delta\",\"thinking\":\"private chain\"}}") +
            event("content_block_stop", "{\"type\":\"content_block_stop\",\"index\":0}") +
            event("content_block_start", "{\"type\":\"content_block_start\",\"index\":1,\"content_block\":{\"type\":\"tool_use\",\"id\":\"tool-1\",\"name\":\"playback.list_events\",\"input\":{}}}") +
            event("content_block_delta", "{\"type\":\"content_block_delta\",\"index\":1,\"delta\":{\"type\":\"input_json_delta\",\"partial_json\":\"{\\\"limit\\\":3}\"}}") +
            event("content_block_stop", "{\"type\":\"content_block_stop\",\"index\":1}") +
            event("message_delta", "{\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"tool_use\"},\"usage\":{\"output_tokens\":4}}")
        val events = decodeAll(HarnessDialect.ANTHROPIC_MESSAGES, stream)
        assertFalse(events.filterIsInstance<ProviderEvent.ReasoningDelta>().any { it.text.contains("private chain") })
        assertTrue(events.filterIsInstance<ProviderEvent.NativeEnvelope>().single().envelopeJson.contains("private chain"))
        assertEquals("{\"limit\":3}", ready(events).single().argumentsJson)
    }

    @Test
    fun `gemini and ollama create nonempty call ids`() {
        val gemini = event("message", "{\"candidates\":[{\"content\":{\"role\":\"model\",\"parts\":[{\"functionCall\":{\"name\":\"content.search\",\"args\":{\"query\":\"film\"}}}]},\"finishReason\":\"STOP\"}]}")
        val geminiEvents = decodeAll(HarnessDialect.GEMINI_GENERATE_CONTENT, gemini)
        assertTrue(ready(geminiEvents).single().callId.startsWith("gemini_"))

        val ollama = "{\"message\":{\"content\":\"好\",\"tool_calls\":[{\"function\":{\"name\":\"content.search\",\"arguments\":{\"query\":\"film\"}}}]},\"done\":true,\"done_reason\":\"stop\"}\n"
        val ollamaEvents = decodeAll(HarnessDialect.OLLAMA_CHAT, ollama)
        assertTrue(ready(ollamaEvents).single().callId.startsWith("ollama_"))
        assertEquals("好", ollamaEvents.filterIsInstance<ProviderEvent.TextDelta>().single().text)
    }

    @Test
    fun `http 200 error event is a failure`() {
        val events = decodeAll(HarnessDialect.OPENAI_CHAT, "data: {\"error\":{\"code\":\"rate_limit\",\"message\":\"slow down\"}}\n\n")
        assertEquals("rate_limit", events.filterIsInstance<ProviderEvent.Failed>().single().code)
    }

    private fun event(name: String, data: String) = "event: $name\ndata: $data\n\n"

    private fun decodeAll(dialect: HarnessDialect, raw: String): List<ProviderEvent> {
        val expected = decode(dialect, raw.toByteArray())
        val bytes = raw.toByteArray()
        val decoder = if (dialect == HarnessDialect.OLLAMA_CHAT) null else SseDecoder()
        val lines = if (dialect == HarnessDialect.OLLAMA_CHAT) NdjsonDecoder() else null
        val parser = ProviderParsers.create(dialect) { "stable-id" }
        val bytewise = mutableListOf<ProviderEvent>()
        bytes.forEach { byte ->
            decoder?.accept(byteArrayOf(byte))?.forEach { bytewise += parser.acceptSse(it) }
            lines?.accept(byteArrayOf(byte))?.forEach { bytewise += parser.acceptNdjson(it) }
        }
        decoder?.finish()?.forEach { bytewise += parser.acceptSse(it) }
        lines?.finish()?.forEach { bytewise += parser.acceptNdjson(it) }
        bytewise += parser.finish()
        assertEquals(expected, bytewise)
        return expected
    }

    private fun decode(dialect: HarnessDialect, bytes: ByteArray): List<ProviderEvent> {
        val parser = ProviderParsers.create(dialect) { "stable-id" }
        val events = mutableListOf<ProviderEvent>()
        if (dialect == HarnessDialect.OLLAMA_CHAT) {
            val decoder = NdjsonDecoder()
            (decoder.accept(bytes) + decoder.finish()).forEach { events += parser.acceptNdjson(it) }
        } else {
            val decoder = SseDecoder()
            (decoder.accept(bytes) + decoder.finish()).forEach { events += parser.acceptSse(it) }
        }
        return events + parser.finish()
    }

    private fun ready(events: List<ProviderEvent>) = ToolCallAggregator().apply {
        events.forEach(::apply)
    }.readyCalls(events.filterIsInstance<ProviderEvent.Finished>().single().stopReason)
}

package com.github.mytv.data.harness

import com.github.mytv.core.harness.HarnessDialect
import com.github.mytv.core.harness.ProviderEvent
import com.github.mytv.core.harness.ProviderStopReason
import com.github.mytv.core.harness.ProviderUsage
import com.github.mytv.core.harness.SseEvent
import com.github.mytv.core.harness.JArray
import com.github.mytv.core.harness.JObject
import com.github.mytv.core.harness.JsonException
import java.util.UUID

interface ProviderStreamParser {
    fun acceptSse(event: SseEvent): List<ProviderEvent> = emptyList()
    fun acceptNdjson(line: String): List<ProviderEvent> = emptyList()
    fun finish(): List<ProviderEvent> = emptyList()
}

private fun parseObject(value: String): JObject = try {
    JObject(value)
} catch (error: JsonException) {
    throw ProviderProtocolException("INVALID_JSON", error.message ?: "Invalid provider JSON")
}

class ProviderProtocolException(val code: String, message: String, val retryable: Boolean = false) : Exception(message)

abstract class BaseParser : ProviderStreamParser {
    protected var finished = false
    protected fun stopReason(raw: String?): ProviderStopReason = when (raw?.lowercase()) {
        "stop", "end_turn", "complete", "completed" -> ProviderStopReason.COMPLETE
        "tool_calls", "tool_use", "function_call" -> ProviderStopReason.TOOL_CALLS
        "length", "max_tokens", "max_output_tokens", "incomplete" -> ProviderStopReason.MAX_TOKENS
        "content_filter", "refusal", "safety", "recitation", "blocklist", "prohibited_content" -> ProviderStopReason.REFUSAL
        else -> ProviderStopReason.UNKNOWN
    }

    protected fun errorEvent(error: JObject?): ProviderEvent.Failed {
        val code = error?.optString("code").orEmpty().ifEmpty { error?.optString("type").orEmpty() }.ifEmpty { "PROVIDER_ERROR" }
        val message = error?.optString("message").orEmpty().ifEmpty { "Provider returned an error" }
        return ProviderEvent.Failed(code.take(80), message.take(500), code.contains("rate", true) || code.contains("temporar", true))
    }
}

class OpenAiChatParser : BaseParser() {
    private val calls = linkedMapOf<Int, String>()
    private val started = mutableSetOf<String>()
    private val completed = mutableSetOf<String>()

    override fun acceptSse(event: SseEvent): List<ProviderEvent> {
        if (finished || event.data == "[DONE]" || event.data.isBlank()) {
            if (event.data == "[DONE]" && !finished) finished = true
            return emptyList()
        }
        val json = parseObject(event.data)
        if (json.has("error")) return listOf(errorEvent(json.optJSONObject("error")))
        val output = mutableListOf<ProviderEvent>()
        usage(json.optJSONObject("usage"))?.let { output += ProviderEvent.UsageReported(it) }
        val choice = json.optJSONArray("choices")?.optJSONObject(0)
        val delta = choice?.optJSONObject("delta")
        delta?.optString("content")?.takeIf { it.isNotEmpty() }?.let { output += ProviderEvent.TextDelta(it) }
        val reasoning = delta?.optString("reasoning_content").orEmpty().ifEmpty { delta?.optString("reasoning").orEmpty() }
        if (reasoning.isNotEmpty()) output += ProviderEvent.ReasoningDelta(reasoning)
        delta?.optJSONArray("tool_calls")?.let { callsJson ->
            for (index in 0 until callsJson.length) {
                val item = callsJson.getJSONObject(index)
                val itemIndex = item.optInt("index", index)
                val id = item.optString("id").ifEmpty { calls[itemIndex].orEmpty() }
                if (id.isBlank()) {
                    output += ProviderEvent.Failed("MISSING_TOOL_CALL_ID", "Provider omitted a tool call id")
                    continue
                }
                calls[itemIndex] = id
                val function = item.optJSONObject("function")
                val name = function?.optString("name").orEmpty()
                if (id !in started) {
                    if (name.isBlank()) {
                        output += ProviderEvent.Failed("MISSING_TOOL_NAME", "Provider omitted a tool name")
                        continue
                    }
                    started += id
                    output += ProviderEvent.ToolCallStarted(id, name, itemIndex)
                }
                val arguments = function?.optString("arguments").orEmpty()
                if (arguments.isNotEmpty()) output += ProviderEvent.ToolCallDelta(id, arguments, itemIndex)
            }
        }
        val finish = choice?.optString("finish_reason").orEmpty()
        if (finish.isNotEmpty() && finish != "null") {
            calls.values.filter { it in started }.forEach { id ->
                if (completed.add(id)) output += ProviderEvent.ToolCallCompleted(id)
            }
            finished = true
            output += ProviderEvent.Finished(stopReason(finish), finish)
        }
        return output
    }

    private fun usage(json: JObject?): ProviderUsage? = json?.let {
        ProviderUsage(
            it.optLong("prompt_tokens"),
            it.optLong("completion_tokens"),
            it.optJSONObject("prompt_tokens_details")?.optLong("cached_tokens") ?: 0,
        )
    }
}

class OpenAiResponsesParser : BaseParser() {
    private val items = mutableMapOf<String, String>()
    private val calls = mutableMapOf<String, String>()
    private val started = mutableSetOf<String>()
    private val completed = mutableSetOf<String>()

    override fun acceptSse(event: SseEvent): List<ProviderEvent> {
        if (finished || event.data.isBlank() || event.data == "[DONE]") return emptyList()
        val json = parseObject(event.data)
        val type = json.optString("type", event.event)
        val output = mutableListOf<ProviderEvent>()
        when {
            type == "error" || type == "response.failed" -> {
                finished = true
                output += errorEvent(json.optJSONObject("error") ?: json.optJSONObject("response")?.optJSONObject("error"))
            }
            type == "response.output_text.delta" -> output += ProviderEvent.TextDelta(json.optString("delta"), json.optString("item_id").takeIf { it.isNotEmpty() })
            type == "response.reasoning_summary_text.delta" -> output += ProviderEvent.ReasoningDelta(json.optString("delta"), json.optString("item_id").takeIf { it.isNotEmpty() })
            type == "response.output_item.added" -> {
                val item = json.optJSONObject("item")
                if (item?.optString("type") == "function_call") startCall(item, output)
            }
            type == "response.function_call_arguments.delta" -> {
                val itemId = json.optString("item_id")
                val callId = items[itemId] ?: json.optString("call_id")
                if (callId.isBlank()) output += ProviderEvent.Failed("MISSING_TOOL_CALL_ID", "Provider omitted a Responses call id")
                else {
                    val delta = json.optString("delta")
                    if (delta.isNotEmpty()) {
                        startedWithDelta += callId
                        output += ProviderEvent.ToolCallDelta(callId, delta)
                    }
                }
            }
            type == "response.function_call_arguments.done" -> {
                val itemId = json.optString("item_id")
                val callId = items[itemId] ?: json.optString("call_id")
                if (callId.isBlank()) output += ProviderEvent.Failed("MISSING_TOOL_CALL_ID", "Provider omitted a Responses call id")
                else if (completed.add(callId)) output += ProviderEvent.ToolCallCompleted(callId)
            }
            type == "response.output_item.done" -> {
                val item = json.optJSONObject("item")
                if (item?.optString("type") == "function_call") {
                    val callId = startCall(item, output)
                    if (callId != null && completed.add(callId)) {
                        if (callId !in startedWithDelta) output += ProviderEvent.ToolCallDelta(callId, item.optString("arguments").ifEmpty { "{}" })
                        output += ProviderEvent.ToolCallCompleted(callId)
                    }
                }
            }
            type == "response.completed" || type == "response.incomplete" -> {
                val response = json.optJSONObject("response") ?: json
                usage(response.optJSONObject("usage"))?.let { output += ProviderEvent.UsageReported(it) }
                output += ProviderEvent.NativeEnvelope(JObject().put("provider", "openai-responses").put("response", response).toString())
                calls.values.filter { it in started }.forEach { if (completed.add(it)) output += ProviderEvent.ToolCallCompleted(it) }
                finished = true
                val reason = if (type == "response.incomplete") ProviderStopReason.MAX_TOKENS else if (calls.isNotEmpty()) ProviderStopReason.TOOL_CALLS else ProviderStopReason.COMPLETE
                output += ProviderEvent.Finished(reason, response.optString("status"))
            }
            json.has("error") -> output += errorEvent(json.optJSONObject("error"))
        }
        return output
    }

    private val startedWithDelta = mutableSetOf<String>()

    private fun startCall(item: JObject, output: MutableList<ProviderEvent>): String? {
        val itemId = item.optString("id")
        val callId = item.optString("call_id").ifEmpty { itemId }
        val name = item.optString("name")
        if (callId.isBlank() || name.isBlank()) {
            output += ProviderEvent.Failed("INVALID_TOOL_IDENTITY", "Responses function call lacks id or name")
            return null
        }
        items[itemId] = callId
        calls[itemId] = callId
        if (started.add(callId)) {
            output += ProviderEvent.ToolCallStarted(callId, name, itemId = itemId)
            val arguments = item.optString("arguments")
            if (arguments.isNotEmpty()) {
                startedWithDelta += callId
                output += ProviderEvent.ToolCallDelta(callId, arguments)
            }
        }
        return callId
    }

    private fun usage(json: JObject?): ProviderUsage? = json?.let {
        ProviderUsage(it.optLong("input_tokens"), it.optLong("output_tokens"), it.optJSONObject("input_tokens_details")?.optLong("cached_tokens") ?: 0)
    }
}

class AnthropicMessagesParser : BaseParser() {
    private data class Block(val index: Int, val type: String, val id: String = "", val name: String = "") {
        val text = StringBuilder()
        val arguments = StringBuilder()
        val thinking = StringBuilder()
        val signature = StringBuilder()
        var redactedData: String = ""
        fun json(): JObject = when (type) {
            "text" -> JObject().put("type", type).put("text", text.toString())
            "tool_use" -> JObject().put("type", type).put("id", id).put("name", name)
                .put("input", if (arguments.isBlank()) JObject() else JObject(arguments.toString()))
            "thinking" -> JObject().put("type", type).put("thinking", thinking.toString()).put("signature", signature.toString())
            "redacted_thinking" -> JObject().put("type", type).put("data", redactedData)
            else -> JObject().put("type", type)
        }
    }

    private val blocks = linkedMapOf<Int, Block>()
    private var inputTokens = 0L
    private var cachedTokens = 0L

    override fun acceptSse(event: SseEvent): List<ProviderEvent> {
        if (finished || event.data.isBlank()) return emptyList()
        val json = parseObject(event.data)
        val type = json.optString("type", event.event)
        val output = mutableListOf<ProviderEvent>()
        when (type) {
            "message_start" -> {
                val usage = json.optJSONObject("message")?.optJSONObject("usage")
                inputTokens = usage?.optLong("input_tokens") ?: 0
                cachedTokens = usage?.optLong("cache_read_input_tokens") ?: 0
            }
            "content_block_start" -> {
                val index = json.getInt("index")
                val raw = json.getJSONObject("content_block")
                val block = Block(index, raw.optString("type"), raw.optString("id"), raw.optString("name"))
                blocks[index] = block
                when (block.type) {
                    "text" -> {
                        block.text.append(raw.optString("text"))
                        if (block.text.isNotEmpty()) output += ProviderEvent.TextDelta(block.text.toString())
                    }
                    "tool_use" -> {
                        if (block.id.isBlank() || block.name.isBlank()) output += ProviderEvent.Failed("INVALID_TOOL_IDENTITY", "Anthropic tool_use lacks id or name")
                        else output += ProviderEvent.ToolCallStarted(block.id, block.name, index)
                        val input = raw.optJSONObject("input")
                        if (input != null && input.length > 0) block.arguments.append(input.toString())
                    }
                    "redacted_thinking" -> block.redactedData = raw.optString("data")
                    "thinking" -> block.thinking.append(raw.optString("thinking"))
                }
            }
            "content_block_delta" -> {
                val index = json.getInt("index")
                val block = blocks[index] ?: throw ProviderProtocolException("UNKNOWN_CONTENT_BLOCK", "Anthropic delta references an unknown block")
                val delta = json.getJSONObject("delta")
                when (delta.optString("type")) {
                    "text_delta" -> {
                        val text = delta.optString("text")
                        block.text.append(text)
                        output += ProviderEvent.TextDelta(text)
                    }
                    "input_json_delta" -> {
                        val partial = delta.optString("partial_json")
                        block.arguments.append(partial)
                        output += ProviderEvent.ToolCallDelta(block.id, partial, index)
                    }
                    "thinking_delta" -> block.thinking.append(delta.optString("thinking"))
                    "signature_delta" -> block.signature.append(delta.optString("signature"))
                    "summary_delta" -> output += ProviderEvent.ReasoningDelta(delta.optString("text"))
                }
            }
            "content_block_stop" -> {
                val index = json.getInt("index")
                val block = blocks[index]
                if (block?.type == "tool_use" && block.id.isNotBlank()) output += ProviderEvent.ToolCallCompleted(block.id, index)
            }
            "message_delta" -> {
                val reason = json.optJSONObject("delta")?.optString("stop_reason")
                val usage = json.optJSONObject("usage")
                output += ProviderEvent.UsageReported(ProviderUsage(inputTokens, usage?.optLong("output_tokens") ?: 0, cachedTokens))
                finishWithReason(stopReason(reason), reason, output)
            }
            "message_stop" -> if (!finished) finishWithReason(ProviderStopReason.COMPLETE, null, output)
            "error" -> {
                finished = true
                output += errorEvent(json.optJSONObject("error"))
            }
        }
        return output
    }

    private fun finishWithReason(reason: ProviderStopReason, raw: String?, output: MutableList<ProviderEvent>) {
        val content = JArray()
        blocks.values.forEach { content.put(it.json()) }
        output += ProviderEvent.NativeEnvelope(JObject().put("provider", "anthropic").put("role", "assistant").put("content", content).toString())
        finished = true
        output += ProviderEvent.Finished(reason, raw)
    }

    private fun parseArguments(raw: String): JObject = if (raw.isBlank()) JObject() else try { JObject(raw) } catch (_: JsonException) { JObject() }
}

class GeminiParser(private val idSupplier: () -> String = { UUID.randomUUID().toString() }) : BaseParser() {
    private val nativeParts = JArray()
    private var hasCalls = false

    override fun acceptSse(event: SseEvent): List<ProviderEvent> {
        if (finished || event.data.isBlank()) return emptyList()
        val json = parseObject(event.data)
        json.optJSONObject("error")?.let {
            finished = true
            return listOf(errorEvent(it))
        }
        val output = mutableListOf<ProviderEvent>()
        json.optJSONObject("promptFeedback")?.optString("blockReason")?.takeIf { it.isNotEmpty() }?.let {
            finished = true
            output += ProviderEvent.Failed("PROMPT_BLOCKED", "Gemini blocked the prompt: $it")
        }
        val usage = json.optJSONObject("usageMetadata")
        if (usage != null) output += ProviderEvent.UsageReported(ProviderUsage(usage.optLong("promptTokenCount"), usage.optLong("candidatesTokenCount"), usage.optLong("cachedContentTokenCount")))
        val candidate = json.optJSONArray("candidates")?.optJSONObject(0)
        val content = candidate?.optJSONObject("content")
        content?.optJSONArray("parts")?.let { parts ->
            for (index in 0 until parts.length) {
                val part = parts.getJSONObject(index)
                nativeParts.put(part)
                val function = part.optJSONObject("functionCall")
                if (function != null) {
                    val name = function.optString("name")
                    val id = function.optString("id").ifEmpty { "gemini_${idSupplier()}" }
                    if (name.isBlank()) output += ProviderEvent.Failed("MISSING_TOOL_NAME", "Gemini functionCall omitted a name")
                    else {
                        hasCalls = true
                        output += ProviderEvent.ToolCallStarted(id, name)
                        output += ProviderEvent.ToolCallDelta(id, function.optJSONObject("args")?.toString() ?: "{}")
                        output += ProviderEvent.ToolCallCompleted(id)
                        function.put("id", id)
                    }
                } else if (part.has("text")) {
                    val text = part.optString("text")
                    if (part.optBoolean("thought")) output += ProviderEvent.ReasoningDelta(text) else output += ProviderEvent.TextDelta(text)
                }
            }
        }
        val finish = candidate?.optString("finishReason").orEmpty()
        if (finish.isNotEmpty()) {
            output += ProviderEvent.NativeEnvelope(JObject().put("provider", "gemini").put("role", "model").put("parts", nativeParts).toString())
            finished = true
            val reason = if (hasCalls && finish == "STOP") ProviderStopReason.TOOL_CALLS else stopReason(finish)
            output += ProviderEvent.Finished(reason, finish)
        }
        return output
    }
}

class OllamaChatParser(private val idSupplier: () -> String = { UUID.randomUUID().toString() }) : BaseParser() {
    private val message = JObject()
    private val text = StringBuilder()
    private val thinking = StringBuilder()
    private val nativeCalls = JArray()

    override fun acceptNdjson(line: String): List<ProviderEvent> {
        if (finished || line.isBlank()) return emptyList()
        val json = parseObject(line)
        json.optJSONObject("error")?.let { return listOf(errorEvent(it)) }
        if (json.has("error") && json.opt("error") is String) return listOf(ProviderEvent.Failed("OLLAMA_ERROR", json.optString("error").take(500)))
        val output = mutableListOf<ProviderEvent>()
        val messageJson = json.optJSONObject("message") ?: JObject()
        val content = messageJson.optString("content")
        if (content.isNotEmpty()) {
            text.append(content)
            output += ProviderEvent.TextDelta(content)
        }
        thinking.append(messageJson.optString("thinking"))
        messageJson.optJSONArray("tool_calls")?.let { calls ->
            for (index in 0 until calls.length) {
                val call = calls.getJSONObject(index)
                val function = call.optJSONObject("function") ?: continue
                val name = function.optString("name")
                val id = call.optString("id").ifEmpty { function.optString("id") }.ifEmpty { "ollama_${idSupplier()}" }
                if (name.isBlank()) {
                    output += ProviderEvent.Failed("MISSING_TOOL_NAME", "Ollama tool call omitted a name")
                    continue
                }
                call.put("id", id)
                nativeCalls.put(call)
                val arguments = function.opt("arguments")
                val argumentJson = when (arguments) {
                    is JObject -> arguments.toString()
                    is JArray -> arguments.toString()
                    else -> arguments?.toString() ?: "{}"
                }
                output += ProviderEvent.ToolCallStarted(id, name)
                output += ProviderEvent.ToolCallDelta(id, argumentJson)
                output += ProviderEvent.ToolCallCompleted(id)
            }
        }
        val input = json.optLong("prompt_eval_count")
        val outputTokens = json.optLong("eval_count")
        if (input > 0 || outputTokens > 0) output += ProviderEvent.UsageReported(ProviderUsage(input, outputTokens))
        if (json.optBoolean("done")) {
            message.put("role", "assistant").put("content", text.toString())
            if (thinking.isNotEmpty()) message.put("thinking", thinking.toString())
            if (nativeCalls.length > 0) message.put("tool_calls", nativeCalls)
            output += ProviderEvent.NativeEnvelope(JObject().put("provider", "ollama").put("message", message).toString())
            finished = true
            val raw = json.optString("done_reason", "stop")
            output += ProviderEvent.Finished(if (nativeCalls.length > 0) ProviderStopReason.TOOL_CALLS else stopReason(raw), raw)
        }
        return output
    }
}

object ProviderParsers {
    fun create(dialect: HarnessDialect, idSupplier: () -> String = { UUID.randomUUID().toString() }): ProviderStreamParser = when (dialect) {
        HarnessDialect.OPENAI_CHAT, HarnessDialect.AZURE_OPENAI -> OpenAiChatParser()
        HarnessDialect.OPENAI_RESPONSES -> OpenAiResponsesParser()
        HarnessDialect.ANTHROPIC_MESSAGES -> AnthropicMessagesParser()
        HarnessDialect.GEMINI_GENERATE_CONTENT -> GeminiParser(idSupplier)
        HarnessDialect.OLLAMA_CHAT -> OllamaChatParser(idSupplier)
    }
}

package com.github.mytv.data.harness

import com.github.mytv.core.harness.EndpointProfile
import com.github.mytv.core.harness.HarnessDialect
import com.github.mytv.core.harness.JArray
import com.github.mytv.core.harness.JObject
import com.github.mytv.core.harness.Json
import com.github.mytv.core.harness.PendingToolCall
import com.github.mytv.core.harness.ReasoningLevel
import com.github.mytv.core.harness.RequestPolicy
import com.github.mytv.core.harness.ToolDefinition
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

sealed interface HarnessTurn {
    data class User(val text: String) : HarnessTurn
    data class Assistant(
        val text: String,
        val calls: List<PendingToolCall> = emptyList(),
        val nativeJson: String? = null,
    ) : HarnessTurn
    data class ToolResult(val callId: String, val name: String, val resultJson: String) : HarnessTurn
}

data class ProviderRequest(val url: HttpUrl, val headers: Map<String, String>, val bodyJson: String)
class ProviderConfigurationException(message: String) : IllegalArgumentException(message)

object ProviderRequestFactory {
    fun build(
        profile: EndpointProfile,
        secret: String?,
        turns: List<HarnessTurn>,
        tools: List<ToolDefinition>,
        systemInstruction: String,
        userAgent: String,
    ): ProviderRequest {
        val base = RequestPolicy.normalizeBaseUrl(profile.baseUrl).toHttpUrl()
        val body = when (profile.dialect) {
            HarnessDialect.OPENAI_CHAT -> openAiChat(profile, turns, tools, systemInstruction)
            HarnessDialect.OPENAI_RESPONSES -> responses(profile, turns, tools, systemInstruction)
            HarnessDialect.AZURE_OPENAI -> openAiChat(profile, turns, tools, systemInstruction)
            HarnessDialect.ANTHROPIC_MESSAGES -> anthropic(profile, turns, tools, systemInstruction)
            HarnessDialect.GEMINI_GENERATE_CONTENT -> gemini(profile, turns, tools, systemInstruction)
            HarnessDialect.OLLAMA_CHAT -> ollama(profile, turns, tools, systemInstruction)
        }
        val url = url(profile, base)
        val headers = linkedMapOf(
            "User-Agent" to userAgent,
            "Content-Type" to "application/json",
            "Accept" to if (profile.dialect == HarnessDialect.OLLAMA_CHAT) "application/x-ndjson" else "text/event-stream",
        )
        if (profile.dialect == HarnessDialect.ANTHROPIC_MESSAGES) headers["anthropic-version"] = "2023-06-01"
        headers += profile.extraHeaders
        if (!secret.isNullOrBlank()) {
            val defaultHeader = when (profile.dialect) {
                HarnessDialect.AZURE_OPENAI -> "api-key"
                HarnessDialect.ANTHROPIC_MESSAGES -> "x-api-key"
                HarnessDialect.GEMINI_GENERATE_CONTENT -> "x-goog-api-key"
                else -> "Authorization"
            }
            val header = profile.secretHeaderName.ifBlank { defaultHeader }
            require(HEADER_NAME.matches(header)) { "INVALID_SECRET_HEADER" }
            val defaultPrefix = if (header.equals("Authorization", true)) "Bearer " else ""
            headers[header] = profile.secretPrefix.ifEmpty { defaultPrefix } + secret
        }
        return ProviderRequest(url, headers, body.toString())
    }

    fun okHttpRequest(request: ProviderRequest): Request = Request.Builder().url(request.url).apply {
        request.headers.forEach { (name, value) -> header(name, value) }
        post(request.bodyJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
    }.build()

    private fun url(profile: EndpointProfile, base: HttpUrl): HttpUrl {
        val builder = base.newBuilder()
        when (profile.dialect) {
            HarnessDialect.OPENAI_CHAT -> builder.addPathSegments("chat/completions")
            HarnessDialect.OPENAI_RESPONSES -> builder.addPathSegments("responses")
            HarnessDialect.AZURE_OPENAI -> builder.addPathSegments("openai/deployments")
                .addPathSegment(profile.azureDeployment)
                .addPathSegments("chat/completions")
                .addQueryParameter("api-version", profile.azureApiVersion)
            HarnessDialect.ANTHROPIC_MESSAGES -> builder.addPathSegments("messages")
            HarnessDialect.GEMINI_GENERATE_CONTENT -> builder.addPathSegments("v1beta/models")
                .addPathSegment("${profile.model}:streamGenerateContent")
                .addQueryParameter("alt", "sse")
            HarnessDialect.OLLAMA_CHAT -> builder.addPathSegments("api/chat")
        }
        return builder.build()
    }

    private fun openAiChat(profile: EndpointProfile, turns: List<HarnessTurn>, tools: List<ToolDefinition>, system: String): JObject {
        val messages = JArray().put(JObject().put("role", "system").put("content", system))
        turns.forEach { turn ->
            when (turn) {
                is HarnessTurn.User -> messages.put(message("user", turn.text))
                is HarnessTurn.Assistant -> {
                    val item = message("assistant", turn.text)
                    if (turn.calls.isNotEmpty()) item.put("tool_calls", JArray().apply {
                        turn.calls.forEach { call -> put(JObject().put("id", call.callId).put("type", "function").put("function",
                            JObject().put("name", call.name).put("arguments", call.argumentsJson))) }
                    })
                    messages.put(item)
                }
                is HarnessTurn.ToolResult -> messages.put(JObject().put("role", "tool").put("tool_call_id", turn.callId).put("content", turn.resultJson))
            }
        }
        return JObject().put("model", profile.model).put("stream", true).put("messages", messages)
            .put("stream_options", JObject().put("include_usage", true))
            .apply { if (tools.isNotEmpty()) put("tools", openAiTools(tools, responses = false)) }
            .apply { applyOpenAiReasoning(profile, this, responses = false) }
    }

    private fun responses(profile: EndpointProfile, turns: List<HarnessTurn>, tools: List<ToolDefinition>, system: String): JObject {
        val input = JArray()
        turns.forEach { turn ->
            when (turn) {
                is HarnessTurn.User -> input.put(message("user", turn.text))
                is HarnessTurn.Assistant -> {
                    val native = turn.nativeJson?.let { JObject(it).optJSONObject("response")?.optJSONArray("output") }
                    if (native != null && native.length > 0) {
                        for (index in 0 until native.length) input.put(native.opt(index))
                    } else {
                        if (turn.text.isNotEmpty()) input.put(message("assistant", turn.text))
                        turn.calls.forEach { call -> input.put(JObject().put("type", "function_call")
                            .put("id", call.providerItemJson ?: "fc_${call.callId}")
                            .put("call_id", call.callId).put("name", call.name).put("arguments", call.argumentsJson)) }
                    }
                }
                is HarnessTurn.ToolResult -> input.put(JObject().put("type", "function_call_output").put("call_id", turn.callId).put("output", turn.resultJson))
            }
        }
        return JObject().put("model", profile.model).put("stream", true).put("instructions", system).put("input", input)
            .apply { if (tools.isNotEmpty()) put("tools", openAiTools(tools, responses = true)) }
            .apply { applyOpenAiReasoning(profile, this, responses = true) }
    }

    private fun anthropic(profile: EndpointProfile, turns: List<HarnessTurn>, tools: List<ToolDefinition>, system: String): JObject {
        val messages = JArray()
        var index = 0
        while (index < turns.size) {
            when (val turn = turns[index]) {
                is HarnessTurn.User -> messages.put(message("user", turn.text))
                is HarnessTurn.Assistant -> {
                    val native = turn.nativeJson?.let { JObject(it).optJSONArray("content") }
                    val content = native ?: JArray().apply {
                        if (turn.text.isNotEmpty()) put(JObject().put("type", "text").put("text", turn.text))
                        turn.calls.forEach { call -> put(JObject().put("type", "tool_use").put("id", call.callId)
                            .put("name", call.name).put("input", Json.parse(call.argumentsJson))) }
                    }
                    messages.put(JObject().put("role", "assistant").put("content", content))
                }
                is HarnessTurn.ToolResult -> {
                    val content = JArray()
                    while (index < turns.size && turns[index] is HarnessTurn.ToolResult) {
                        val result = turns[index] as HarnessTurn.ToolResult
                        content.put(JObject().put("type", "tool_result").put("tool_use_id", result.callId).put("content", result.resultJson))
                        index++
                    }
                    messages.put(JObject().put("role", "user").put("content", content))
                    continue
                }
            }
            index++
        }
        val body = JObject().put("model", profile.model).put("stream", true).put("max_tokens", 32768)
            .put("system", system).put("messages", messages)
        if (tools.isNotEmpty()) body.put("tools", JArray().apply {
            tools.forEach { tool -> put(JObject().put("name", tool.name).put("description", tool.description).put("input_schema", JObject(tool.inputSchema))) }
        })
        applyAnthropicReasoning(profile, body)
        return body
    }

    private fun gemini(profile: EndpointProfile, turns: List<HarnessTurn>, tools: List<ToolDefinition>, system: String): JObject {
        val contents = JArray()
        turns.forEach { turn ->
            when (turn) {
                is HarnessTurn.User -> contents.put(JObject().put("role", "user").put("parts", JArray().put(JObject().put("text", turn.text))))
                is HarnessTurn.Assistant -> {
                    val native = turn.nativeJson?.let { JObject(it).optJSONArray("parts") }
                    val parts = native ?: JArray().apply {
                        if (turn.text.isNotEmpty()) put(JObject().put("text", turn.text))
                        turn.calls.forEach { call -> put(JObject().put("functionCall", JObject().put("id", call.callId)
                            .put("name", call.name).put("args", Json.parse(call.argumentsJson)))) }
                    }
                    contents.put(JObject().put("role", "model").put("parts", parts))
                }
                is HarnessTurn.ToolResult -> {
                    val result = Json.parse(turn.resultJson) as? JObject ?: JObject().put("value", turn.resultJson)
                    contents.put(JObject().put("role", "user").put("parts", JArray().put(JObject().put("functionResponse",
                        JObject().put("id", turn.callId).put("name", turn.name).put("response", result)))))
                }
            }
        }
        val body = JObject().put("contents", contents)
            .put("systemInstruction", JObject().put("parts", JArray().put(JObject().put("text", system))))
        if (tools.isNotEmpty()) body.put("tools", JArray().put(JObject().put("functionDeclarations", JArray().apply {
            tools.forEach { tool -> put(JObject().put("name", tool.name).put("description", tool.description).put("parameters", JObject(tool.inputSchema))) }
        })))
        applyGeminiReasoning(profile, body)
        return body
    }

    private fun ollama(profile: EndpointProfile, turns: List<HarnessTurn>, tools: List<ToolDefinition>, system: String): JObject {
        val messages = JArray().put(message("system", system))
        turns.forEach { turn ->
            when (turn) {
                is HarnessTurn.User -> messages.put(message("user", turn.text))
                is HarnessTurn.Assistant -> {
                    val native = turn.nativeJson?.let { JObject(it).optJSONObject("message") }
                    val item = native ?: message("assistant", turn.text).apply {
                        if (turn.calls.isNotEmpty()) put("tool_calls", JArray().apply {
                            turn.calls.forEach { call -> put(JObject().put("id", call.callId).put("type", "function").put("function",
                                JObject().put("name", call.name).put("arguments", Json.parse(call.argumentsJson)))) }
                        })
                    }
                    messages.put(item)
                }
                is HarnessTurn.ToolResult -> messages.put(JObject().put("role", "tool").put("name", turn.name)
                    .put("tool_call_id", turn.callId).put("content", turn.resultJson))
            }
        }
        val body = JObject().put("model", profile.model).put("stream", true).put("messages", messages)
        if (tools.isNotEmpty()) body.put("tools", openAiTools(tools, responses = false))
        when (profile.reasoning) {
            ReasoningLevel.DEFAULT -> Unit
            else -> when (profile.reasoningMapping) {
                "ollama-boolean" -> body.put("think", profile.reasoning != ReasoningLevel.NONE)
                "ollama-level" -> body.put("think", when (profile.reasoning) {
                    ReasoningLevel.NONE -> false
                    ReasoningLevel.LOW, ReasoningLevel.MEDIUM, ReasoningLevel.HIGH -> profile.reasoning.id
                    else -> throw ProviderConfigurationException("UNSUPPORTED_REASONING_LEVEL")
                })
                else -> throw ProviderConfigurationException("REASONING_MAPPING_REQUIRED")
            }
        }
        return body
    }

    private fun applyOpenAiReasoning(profile: EndpointProfile, body: JObject, responses: Boolean) {
        if (profile.reasoning == ReasoningLevel.DEFAULT) return
        val value = when (profile.reasoning) {
            ReasoningLevel.NONE -> "none"
            ReasoningLevel.MAX -> if (profile.reasoningMapping == "openai-effort-max") "max" else throw ProviderConfigurationException("UNSUPPORTED_REASONING_LEVEL")
            else -> profile.reasoning.id
        }
        if (profile.reasoningMapping !in setOf("openai-effort", "openai-effort-max")) throw ProviderConfigurationException("REASONING_MAPPING_REQUIRED")
        if (responses) body.put("reasoning", JObject().put("effort", value)) else body.put("reasoning_effort", value)
    }

    private fun applyAnthropicReasoning(profile: EndpointProfile, body: JObject) {
        if (profile.reasoning == ReasoningLevel.DEFAULT) return
        when (profile.reasoningMapping) {
            "anthropic-adaptive" -> {
                if (profile.reasoning == ReasoningLevel.NONE) body.put("thinking", JObject().put("type", "disabled"))
                else {
                    body.put("thinking", JObject().put("type", "adaptive"))
                    body.put("output_config", JObject().put("effort", profile.reasoning.id))
                }
            }
            "anthropic-budget" -> {
                val budget = when (profile.reasoning) {
                    ReasoningLevel.NONE -> 0
                    ReasoningLevel.LOW -> 2048
                    ReasoningLevel.MEDIUM -> 4096
                    ReasoningLevel.HIGH -> 8192
                    ReasoningLevel.XHIGH -> 16384
                    ReasoningLevel.MAX -> 32768
                    ReasoningLevel.DEFAULT -> 0
                }
                if (budget == 0) body.put("thinking", JObject().put("type", "disabled"))
                else {
                    body.put("thinking", JObject().put("type", "enabled").put("budget_tokens", budget))
                    body.put("max_tokens", budget + 4096)
                }
            }
            else -> throw ProviderConfigurationException("REASONING_MAPPING_REQUIRED")
        }
    }

    private fun applyGeminiReasoning(profile: EndpointProfile, body: JObject) {
        if (profile.reasoning == ReasoningLevel.DEFAULT) return
        val config = JObject()
        when (profile.reasoningMapping) {
            "gemini-level" -> config.put("thinkingConfig", JObject().put("thinkingLevel", when (profile.reasoning) {
                ReasoningLevel.NONE -> "OFF"
                ReasoningLevel.LOW -> "LOW"
                ReasoningLevel.MEDIUM -> "MEDIUM"
                ReasoningLevel.HIGH -> "HIGH"
                else -> throw ProviderConfigurationException("UNSUPPORTED_REASONING_LEVEL")
            }))
            "gemini-budget" -> config.put("thinkingConfig", JObject().put("thinkingBudget", when (profile.reasoning) {
                ReasoningLevel.NONE -> 0
                ReasoningLevel.LOW -> 1024
                ReasoningLevel.MEDIUM -> 4096
                ReasoningLevel.HIGH, ReasoningLevel.XHIGH, ReasoningLevel.MAX -> 8192
                ReasoningLevel.DEFAULT -> 0
            }))
            else -> throw ProviderConfigurationException("REASONING_MAPPING_REQUIRED")
        }
        body.put("generationConfig", config)
    }

    private fun openAiTools(tools: List<ToolDefinition>, responses: Boolean): JArray = JArray().apply {
        tools.forEach { tool ->
            if (responses) put(JObject().put("type", "function").put("name", tool.name).put("description", tool.description).put("parameters", JObject(tool.inputSchema)))
            else put(JObject().put("type", "function").put("function", JObject().put("name", tool.name).put("description", tool.description).put("parameters", JObject(tool.inputSchema))))
        }
    }

    private fun message(role: String, text: String) = JObject().put("role", role).put("content", text)

    private val HEADER_NAME = Regex("^[!#$%&'*+.^_`|~0-9A-Za-z-]+$")
}

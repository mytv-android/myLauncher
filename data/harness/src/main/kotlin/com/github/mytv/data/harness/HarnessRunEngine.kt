package com.github.mytv.data.harness

import com.github.mytv.core.harness.EndpointProfile
import com.github.mytv.core.harness.HarnessAgent
import com.github.mytv.core.harness.HarnessCatalog
import com.github.mytv.core.harness.HarnessEvent
import com.github.mytv.core.harness.HarnessEventType
import com.github.mytv.core.harness.HarnessDialect
import com.github.mytv.core.harness.JArray
import com.github.mytv.core.harness.JObject
import com.github.mytv.core.harness.Json
import com.github.mytv.core.harness.PendingToolCall
import com.github.mytv.core.harness.ProviderEvent
import com.github.mytv.core.harness.ProviderStopReason
import com.github.mytv.core.harness.ProviderUsage
import com.github.mytv.core.harness.ReasoningLevel
import com.github.mytv.core.harness.RunBudget
import com.github.mytv.core.harness.RunPhase
import com.github.mytv.core.harness.ToolCallAggregator
import com.github.mytv.core.harness.ToolPermission
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

data class ToolPreview(
    val callId: String,
    val toolName: String,
    val permission: ToolPermission,
    val action: String,
    val target: String,
    val beforeJson: String? = null,
    val afterJson: String? = null,
    val dataCategory: String? = null,
)

interface HarnessToolFacade {
    fun readGranted(category: String): Boolean
    fun grantRead(category: String, granted: Boolean)
    suspend fun preview(call: PendingToolCall, arguments: JObject): ToolPreview
    suspend fun execute(call: PendingToolCall, arguments: JObject): JObject
}

data class HarnessUiMessage(val id: String, val role: String, val text: String = "", val reasoning: String = "")
data class HarnessToolUi(
    val callId: String,
    val name: String,
    val state: String,
    val arguments: String = "",
    val result: String? = null,
)
data class HarnessRunSnapshot(
    val runId: String,
    val conversationId: String,
    val phase: RunPhase = RunPhase.IDLE,
    val agent: HarnessAgent = HarnessAgent.GENERAL,
    val messages: List<HarnessUiMessage> = emptyList(),
    val tools: List<HarnessToolUi> = emptyList(),
    val pending: ToolPreview? = null,
    val usage: ProviderUsage = ProviderUsage(),
    val errorCode: String? = null,
    val errorMessage: String? = null,
)

interface HarnessRunStore {
    fun secret(endpointId: String): String?
    suspend fun appendMessage(conversationId: String, role: String, text: String, nativeJson: String?): Long
    suspend fun appendEvent(conversationId: String, event: HarnessEvent)
}

class HarnessRun(
    parent: CoroutineScope,
    private val repository: HarnessRunStore,
    private val transport: ProviderTransport,
    private val facade: HarnessToolFacade,
    private val userAgent: String,
    private val endpoint: EndpointProfile,
    private val conversationId: String,
    private val userText: String,
    private val selectedAgent: HarnessAgent?,
    private val history: List<HarnessTurn>,
) {
    val runId: String = UUID.randomUUID().toString()
    private val job = SupervisorJob(parent.coroutineContext.job)
    private val scope = CoroutineScope(job + Dispatchers.IO)
    private val lock = Any()
    private val eventChannel = Channel<HarnessEvent>(Channel.UNLIMITED)
    private val decisions = ConcurrentHashMap<String, CompletableDeferred<ToolDecision>>()
    private val budget = RunBudget()
    private var sequence = 0L
    private var currentAgent = selectedAgent ?: HarnessAgent.GENERAL
    private var currentMessageId = ""
    private var nativeEnvelope: String? = null
    private var currentStop = ProviderStopReason.UNKNOWN
    private var currentUsage = ProviderUsage()

    private val _snapshot = MutableStateFlow(HarnessRunSnapshot(runId, conversationId, agent = currentAgent))
    val snapshot: StateFlow<HarnessRunSnapshot> = _snapshot.asStateFlow()
    private val _events = MutableStateFlow<List<HarnessEvent>>(emptyList())
    val events: StateFlow<List<HarnessEvent>> = _events.asStateFlow()



    init {
        scope.launch {
            for (event in eventChannel) {
                try { repository.appendEvent(conversationId, event) } catch (_: Exception) { }
            }
        }
    }

    fun start() {
        scope.launch {
            try {
                update { it.copy(phase = if (selectedAgent == null) RunPhase.ROUTING else RunPhase.STREAMING) }
                emit(HarnessEventType.RUN_STARTED, JObject().put("endpointId", endpoint.id).put("model", endpoint.model)
                    .put("agent", currentAgent.id).put("reasoning", endpoint.reasoning.id))
                addMessage(HarnessUiMessage("user-$runId", "user", userText))
                repository.appendMessage(conversationId, "user", userText, null)
                if (selectedAgent == null) routeAgent()
                emit(HarnessEventType.AGENT_SELECTED, JObject().put("agent", currentAgent.id).put("reason", if (selectedAgent == null) "model-or-fallback" else "user"))
                executeTurns()
            } catch (cancelled: CancellationException) {
                update { it.copy(phase = RunPhase.CANCELLED) }
                emit(HarnessEventType.RUN_CANCELLED, JObject().put("http", "closed").put("pendingWrites", 0))
            } catch (error: Throwable) {
                val code = (error as? ProviderProtocolException)?.code ?: (error as? ProviderConfigurationException)?.message
                    ?: (error as? ProviderHttpException)?.let { "HTTP_${it.status}" } ?: "RUN_FAILED"
                val secret = repository.secret(endpoint.id)
                val message = error.message.orEmpty().let { raw ->
                    if (!secret.isNullOrBlank() && secret.length >= 4) raw.replace(secret, "[redacted]") else raw
                }.take(500)
                update { it.copy(phase = RunPhase.FAILED, errorCode = code, errorMessage = message) }
                emit(HarnessEventType.RUN_FAILED, JObject().put("code", code).put("message", message))
            } finally {
                eventChannel.close()
            }
        }
    }

    fun cancel() {
        decisions.values.forEach { it.complete(ToolDecision(false, false)) }
        scope.cancel()
        update { it.copy(phase = RunPhase.CANCELLED) }
        emit(HarnessEventType.RUN_CANCELLED, JObject().put("http", "closed"))
    }

    fun decide(callId: String, allow: Boolean, session: Boolean = false) {
        decisions[callId]?.complete(ToolDecision(allow, session))
    }

    private suspend fun routeAgent() {
        val routeTools = listOf(HarnessCatalog.tool("agent.select")!!)
        val routeEndpoint = endpoint.copy(reasoning = if (endpoint.reasoningMapping == "auto") ReasoningLevel.DEFAULT else ReasoningLevel.LOW)
        val instruction = "Select exactly one agent for the user goal: general, diagnostics, settings, history, discovery. Use agent.select. Do not call business tools."
        val result = try {
            performRound(routeEndpoint, listOf(HarnessTurn.User(userText)), routeTools, instruction, display = false)
        } catch (_: Exception) {
            null
        }
        val call = result?.calls?.firstOrNull { it.name == "agent.select" }
        if (call != null) {
            try {
                val args = ToolSchemaValidator.validate("agent.select", call.argumentsJson)
                currentAgent = HarnessAgent.fromId(args.optString("agent"))
                update { it.copy(agent = currentAgent) }
                return
            } catch (_: Exception) { }
        }
        currentAgent = HarnessAgent.GENERAL
        update { it.copy(agent = currentAgent) }
    }

    private suspend fun executeTurns() {
        val turns = (history + HarnessTurn.User(userText)).toMutableList()
        while (scope.isActive) {
            if (!budget.beginRound()) {
                update { it.copy(phase = RunPhase.BUDGET_EXHAUSTED, errorCode = "BUDGET_EXHAUSTED") }
                emit(HarnessEventType.RUN_FAILED, JObject().put("code", "BUDGET_EXHAUSTED"))
                return
            }
            val definition = HarnessCatalog.agent(currentAgent)
            val skills = definition.skillIds.mapNotNull(HarnessCatalog::skill).joinToString("\n") {
                "Skill ${it.id} v${it.version}: ${it.runbook.joinToString(" ")}"
            }
            val tools = definition.toolNames.filter { it != "agent.select" }.mapNotNull(HarnessCatalog::tool)
            val result = performRound(endpoint, turns, tools, definition.systemInstruction + "\n" + skills)
            val assistant = HarnessTurn.Assistant(result.text, result.calls, result.native)
            turns += assistant
            repository.appendMessage(conversationId, "assistant", result.text, nativeForStorage(result))
            if (result.calls.isEmpty()) {
                update { it.copy(phase = RunPhase.COMPLETED) }
                emit(HarnessEventType.RUN_COMPLETED, JObject().put("stopReason", result.stop.name).put("rounds", budget.rounds))
                return
            }
            val results = executeCalls(result.calls)
            result.calls.zip(results).forEach { (call, resultJson) ->
                turns += HarnessTurn.ToolResult(call.callId, call.name, resultJson)
                repository.appendMessage(conversationId, "tool", resultJson, JObject().put("callId", call.callId).put("name", call.name).toString())
            }
        }
    }

    private data class RoundResult(
        val text: String,
        val calls: List<PendingToolCall>,
        val native: String?,
        val stop: ProviderStopReason,
    )

    private suspend fun performRound(
        profile: EndpointProfile,
        turns: List<HarnessTurn>,
        tools: List<com.github.mytv.core.harness.ToolDefinition>,
        system: String,
        display: Boolean = true,
    ): RoundResult {
        var messageId = ""
        if (display) {
            update { it.copy(phase = RunPhase.STREAMING, pending = null) }
            messageId = "assistant-${UUID.randomUUID()}"
            addMessage(HarnessUiMessage(messageId, "assistant"))
        }
        val text = StringBuilder()
        val aggregator = ToolCallAggregator()
        nativeEnvelope = null
        currentStop = ProviderStopReason.UNKNOWN
        var semanticOutput = false
        var attempt = 0
        while (true) {
            try {
                val secret = repository.secret(profile.id)
                val request = ProviderRequestFactory.build(profile, secret, turns, tools, system, userAgent)
                transport.stream(request, profile.dialect, setOfNotNull(secret)) { event ->
                    when (event) {
                        is ProviderEvent.TextDelta -> {
                            semanticOutput = true
                            text.append(event.text)
                            if (display) {
                                appendToMessage(messageId, event.text, reasoning = false)
                                emit(HarnessEventType.TEXT_DELTA, JObject().put("text", event.text).put("itemId", event.itemId))
                            }
                        }
                        is ProviderEvent.ReasoningDelta -> {
                            semanticOutput = true
                            if (display) {
                                appendToMessage(messageId, event.text, reasoning = true)
                                emit(HarnessEventType.REASONING_DELTA, JObject().put("text", event.text))
                            }
                        }
                        is ProviderEvent.ToolCallStarted -> {
                            semanticOutput = true
                            aggregator.apply(event)
                            if (display) {
                                updateTool(HarnessToolUi(event.callId, event.name, "preparing"))
                                emit(HarnessEventType.TOOL_CALL_STARTED, JObject().put("callId", event.callId).put("name", event.name))
                            }
                        }
                        is ProviderEvent.ToolCallDelta -> {
                            aggregator.apply(event)
                            if (display) {
                                updateTool(event.callId) { it.copy(arguments = it.arguments + event.argumentsDelta) }
                                emit(HarnessEventType.TOOL_CALL_DELTA, JObject().put("callId", event.callId).put("delta", event.argumentsDelta))
                            }
                        }
                        is ProviderEvent.ToolCallCompleted -> aggregator.apply(event)
                        is ProviderEvent.NativeEnvelope -> {
                            semanticOutput = true
                            nativeEnvelope = event.envelopeJson
                        }
                        is ProviderEvent.UsageReported -> {
                            currentUsage = event.usage
                            update { it.copy(usage = it.usage + event.usage) }
                            emit(HarnessEventType.USAGE, JObject().put("input", event.usage.inputTokens)
                                .put("output", event.usage.outputTokens).put("cached", event.usage.cachedTokens))
                        }
                        is ProviderEvent.Finished -> currentStop = event.stopReason
                        is ProviderEvent.Failed -> throw ProviderProtocolException(event.code, event.message, event.retryable)
                    }
                }
                val calls = aggregator.readyCalls(currentStop)
                return RoundResult(text.toString(), calls, nativeEnvelope, currentStop)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                val retryable = (error as? ProviderHttpException)?.retryable == true || (error as? ProviderProtocolException)?.retryable == true
                if (!semanticOutput && retryable && attempt < 2) {
                    val retryAfter = (error as? ProviderHttpException)?.retryAfterMillis
                    delay(retryAfter ?: (500L * (1 shl attempt) + (0..250).random()))
                    attempt++
                } else throw error
            }
        }
        @Suppress("UNREACHABLE_CODE")
        error("unreachable")
    }

    private suspend fun executeCalls(calls: List<PendingToolCall>): List<String> = coroutineScope {
        val results = arrayOfNulls<String>(calls.size)
        val semaphore = Semaphore(3)
        var index = 0
        while (index < calls.size) {
            val call = calls[index]
            val definition = HarnessCatalog.tool(call.name)
            val granted = definition?.permission == ToolPermission.R0 ||
                definition?.permission == ToolPermission.R1 && facade.readGranted(category(call.name))
            if (definition?.parallelSafe == true && granted) {
                val group = mutableListOf<Int>()
                while (index < calls.size) {
                    val candidate = calls[index]
                    val candidateDefinition = HarnessCatalog.tool(candidate.name)
                    val canParallel = candidateDefinition?.parallelSafe == true &&
                        (candidateDefinition.permission == ToolPermission.R0 || facade.readGranted(category(candidate.name)))
                    if (!canParallel) break
                    group += index
                    index++
                }
                group.map { callIndex -> async {
                    semaphore.withPermit { results[callIndex] = executeOne(calls[callIndex]) }
                } }.forEach { it.await() }
            } else {
                results[index] = executeOne(call)
                index++
            }
        }
        results.map { it ?: "{\"error\":{\"code\":\"NO_RESULT\"}}" }
    }

    private suspend fun executeOne(call: PendingToolCall): String {
        if (!budget.beginToolCall()) return errorJson("BUDGET_EXHAUSTED", "Tool budget exhausted")
        val definition = HarnessCatalog.tool(call.name) ?: return errorJson("UNKNOWN_TOOL", call.name)
        if (currentAgent !in definition.agents) return errorJson("AGENT_SCOPE_DENIED", call.name)
        emit(HarnessEventType.TOOL_CALL_READY, JObject().put("callId", call.callId).put("name", call.name).put("arguments", call.argumentsJson))
        val arguments = try { ToolSchemaValidator.validate(call.name, call.argumentsJson) } catch (error: Exception) {
            val result = errorJson("INVALID_ARGUMENTS", error.message.orEmpty())
            updateTool(call.callId) { it.copy(state = "failed", result = result) }
            emit(HarnessEventType.TOOL_RESULT, JObject().put("callId", call.callId).put("result", result))
            return result
        }
        val category = category(call.name)
        val needsApproval = definition.permission == ToolPermission.W2 || definition.permission == ToolPermission.A2 ||
            definition.permission == ToolPermission.R1 && !facade.readGranted(category)
        if (needsApproval) {
            val preview = facade.preview(call, arguments)
            decisions[call.callId] = CompletableDeferred<ToolDecision>()
            update { it.copy(phase = RunPhase.AWAITING_TOOL_APPROVAL, pending = preview) }
            emit(HarnessEventType.TOOL_APPROVAL_REQUIRED, JObject().put("callId", call.callId).put("tool", call.name)
                .put("action", preview.action).put("target", preview.target).put("before", preview.beforeJson).put("after", preview.afterJson))
            val decision = awaitDecision(call.callId)
            update { it.copy(pending = null) }
            if (!decision.allow) {
                val result = errorJson("USER_DENIED", "User denied this tool call")
                updateTool(call.callId) { it.copy(state = "denied", result = result) }
                emit(HarnessEventType.TOOL_RESULT, JObject().put("callId", call.callId).put("result", result))
                return result
            }
            if (decision.session && definition.permission == ToolPermission.R1) facade.grantRead(category, true)
        }
        update { it.copy(phase = RunPhase.EXECUTING_TOOLS) }
        updateTool(call.callId) { it.copy(state = "running") }
        emit(HarnessEventType.TOOL_STARTED, JObject().put("callId", call.callId).put("tool", call.name))
        val result = try {
            capResult(facade.execute(call, arguments).toString())
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            errorJson("TOOL_FAILED", error.message.orEmpty().take(300))
        }
        updateTool(call.callId) { it.copy(state = if (result.contains("\"error\"")) "failed" else "completed", result = result) }
        emit(HarnessEventType.TOOL_RESULT, JObject().put("callId", call.callId).put("result", result))
        return result
    }

    private suspend fun awaitDecision(callId: String): ToolDecision {
        val deferred = decisions.getOrPut(callId) { CompletableDeferred<ToolDecision>() }
        return try {
            deferred.await()
        } finally {
            decisions.remove(callId)
        }
    }

    private fun category(tool: String): String = when {
        tool.startsWith("history.") -> "history"
        tool.startsWith("playback.") -> "playback"
        tool.startsWith("apps.") -> "apps"
        tool.startsWith("media.") || tool == "content.search" -> "media"
        tool.startsWith("logs.") -> "logs"
        else -> "general"
    }

    private fun capResult(raw: String): String {
        if (raw.toByteArray(Charsets.UTF_8).size <= 16 * 1024) return raw
        return JObject().put("truncated", true).put("resultPrefix", raw.take(12 * 1024)).toString()
    }

    private fun errorJson(code: String, message: String) = JObject().put("error", JObject().put("code", code).put("message", message)).toString()

    private fun nativeForStorage(result: RoundResult): String = result.native ?: JObject().put("provider", "neutral")
        .put("calls", JArray().apply {
            result.calls.forEach { call -> put(JObject().put("callId", call.callId).put("name", call.name)
                .put("index", call.index).put("arguments", call.argumentsJson).put("itemId", call.providerItemJson)) }
        }).toString()

    private fun addMessage(message: HarnessUiMessage) = update { it.copy(messages = it.messages + message) }

    private fun appendToMessage(id: String, delta: String, reasoning: Boolean) = update { state ->
        state.copy(messages = state.messages.map { message ->
            if (message.id != id) message else if (reasoning) message.copy(reasoning = message.reasoning + delta)
            else message.copy(text = message.text + delta)
        })
    }

    private fun updateTool(callId: String, transform: (HarnessToolUi) -> HarnessToolUi) = update { state ->
        state.copy(tools = state.tools.map { if (it.callId == callId) transform(it) else it })
    }

    private fun updateTool(tool: HarnessToolUi) = update { state -> state.copy(tools = state.tools.filterNot { it.callId == tool.callId } + tool) }

    private fun update(transform: (HarnessRunSnapshot) -> HarnessRunSnapshot) {
        synchronized(lock) { _snapshot.value = transform(_snapshot.value) }
    }

    private fun emit(type: HarnessEventType, payload: JObject) {
        val event = synchronized(lock) { HarnessEvent(runId, ++sequence, type, payload.toString()) }
        _events.value = (_events.value + event).takeLast(2000)
        eventChannel.trySend(event)
    }

    private data class ToolDecision(val allow: Boolean, val session: Boolean)

    private operator fun ProviderUsage.plus(other: ProviderUsage) = ProviderUsage(
        inputTokens + other.inputTokens, outputTokens + other.outputTokens, cachedTokens + other.cachedTokens,
    )
}

class HarnessRunEngine(
    private val scope: CoroutineScope,
    private val repository: HarnessRunStore,
    private val transport: ProviderTransport,
    private val facade: HarnessToolFacade,
    private val userAgent: String,
) {
    val runs = ConcurrentHashMap<String, HarnessRun>()

    fun start(
        endpoint: EndpointProfile,
        conversationId: String,
        userText: String,
        selectedAgent: HarnessAgent?,
        history: List<HarnessTurn>,
    ): HarnessRun {
        require(userText.isNotBlank()) { "EMPTY_PROMPT" }
        require(userText.length <= 32 * 1024) { "PROMPT_TOO_LARGE" }
        val run = HarnessRun(scope, repository, transport, facade, userAgent, endpoint, conversationId, userText, selectedAgent, history)
        runs[run.runId] = run
        run.start()
        return run
    }

    fun cancel(runId: String) = runs[runId]?.cancel()
    fun decide(runId: String, callId: String, allow: Boolean, session: Boolean) = runs[runId]?.decide(callId, allow, session)
}

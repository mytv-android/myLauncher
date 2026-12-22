package com.github.mytv.core.harness

enum class HarnessAgent(val id: String) {
    GENERAL("general"),
    DIAGNOSTICS("diagnostics"),
    SETTINGS("settings"),
    HISTORY("history"),
    DISCOVERY("discovery");

    companion object {
        fun fromId(id: String?): HarnessAgent = entries.firstOrNull { it.id == id } ?: GENERAL
    }
}

enum class HarnessDialect(val id: String) {
    OPENAI_CHAT("openai-chat"),
    OPENAI_RESPONSES("openai-responses"),
    AZURE_OPENAI("azure-openai"),
    ANTHROPIC_MESSAGES("anthropic-messages"),
    GEMINI_GENERATE_CONTENT("gemini-generate-content"),
    OLLAMA_CHAT("ollama-chat");

    companion object {
        fun fromId(id: String?): HarnessDialect = entries.firstOrNull { it.id == id } ?: OPENAI_CHAT
    }
}

enum class ReasoningLevel(val id: String) {
    DEFAULT("default"),
    NONE("none"),
    LOW("low"),
    MEDIUM("medium"),
    HIGH("high"),
    XHIGH("xhigh"),
    MAX("max");

    companion object {
        fun fromId(id: String?): ReasoningLevel = entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

enum class ToolPermission { R0, R1, A1, W2, A2 }

enum class RunPhase {
    IDLE,
    ROUTING,
    STREAMING,
    AWAITING_TOOL_APPROVAL,
    EXECUTING_TOOLS,
    COMPLETED,
    FAILED,
    CANCELLED,
    BUDGET_EXHAUSTED,
    RECOVERABLE,
}

enum class HarnessEventType(val wire: String) {
    RUN_STARTED("run.started"),
    AGENT_SELECTED("agent.selected"),
    TEXT_DELTA("text.delta"),
    REASONING_DELTA("reasoning.delta"),
    TOOL_CALL_STARTED("tool_call.started"),
    TOOL_CALL_DELTA("tool_call.delta"),
    TOOL_CALL_READY("tool_call.ready"),
    TOOL_APPROVAL_REQUIRED("tool.approval_required"),
    TOOL_STARTED("tool.started"),
    TOOL_RESULT("tool.result"),
    USAGE("usage"),
    RUN_COMPLETED("run.completed"),
    RUN_FAILED("run.failed"),
    RUN_CANCELLED("run.cancelled");

    companion object {
        fun fromWire(value: String?): HarnessEventType? = entries.firstOrNull { it.wire == value }
    }
}

data class HarnessEvent(
    val runId: String,
    val seq: Long,
    val type: HarnessEventType,
    val payload: String = "{}",
    val createdAtMillis: Long = System.currentTimeMillis(),
)

data class ProviderUsage(
    val inputTokens: Long = 0,
    val outputTokens: Long = 0,
    val cachedTokens: Long = 0,
)

enum class ProviderStopReason { COMPLETE, MAX_TOKENS, REFUSAL, TOOL_CALLS, UNKNOWN }

sealed interface ProviderEvent {
    data class TextDelta(val text: String, val itemId: String? = null) : ProviderEvent
    data class ReasoningDelta(val text: String, val itemId: String? = null) : ProviderEvent
    data class ToolCallStarted(
        val callId: String,
        val name: String,
        val index: Int = 0,
        val itemId: String? = null,
    ) : ProviderEvent
    data class ToolCallDelta(val callId: String, val argumentsDelta: String, val index: Int = 0) : ProviderEvent
    data class ToolCallCompleted(val callId: String, val index: Int = 0) : ProviderEvent
    data class NativeEnvelope(val envelopeJson: String) : ProviderEvent
    data class UsageReported(val usage: ProviderUsage) : ProviderEvent
    data class Finished(val stopReason: ProviderStopReason, val rawReason: String? = null) : ProviderEvent
    data class Failed(val code: String, val message: String, val retryable: Boolean = false) : ProviderEvent
}

data class SkillDefinition(
    val id: String,
    val version: Int,
    val agent: HarnessAgent,
    val triggers: List<String>,
    val requiredTools: List<String>,
    val optionalTools: List<String> = emptyList(),
    val maxRounds: Int = 8,
    val maxToolCalls: Int = 16,
    val runbook: List<String>,
)

data class AgentDefinition(
    val agent: HarnessAgent,
    val skillIds: List<String>,
    val toolNames: List<String>,
    val systemInstruction: String,
)

data class ToolDefinition(
    val name: String,
    val description: String,
    val permission: ToolPermission,
    val inputSchema: String,
    val agents: Set<HarnessAgent>,
    val parallelSafe: Boolean = permission == ToolPermission.R0 || permission == ToolPermission.R1,
)

data class EndpointProfile(
    val id: String,
    val name: String,
    val dialect: HarnessDialect,
    val baseUrl: String,
    val model: String,
    val reasoning: ReasoningLevel = ReasoningLevel.DEFAULT,
    val azureDeployment: String = "",
    val azureApiVersion: String = "",
    val reasoningMapping: String = "auto",
    val secretHeaderName: String = "",
    val secretPrefix: String = "",
    val extraHeaders: Map<String, String> = emptyMap(),
    val hasSecret: Boolean = false,
)

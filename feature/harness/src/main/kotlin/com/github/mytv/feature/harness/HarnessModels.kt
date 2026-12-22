package com.github.mytv.feature.harness

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.github.mytv.core.harness.EndpointProfile
import com.github.mytv.core.harness.HarnessAgent
import com.github.mytv.core.harness.HarnessDialect
import com.github.mytv.core.harness.ReasoningLevel
import com.github.mytv.core.harness.RunPhase
import com.github.mytv.data.harness.ConversationEntity
import com.github.mytv.data.harness.HarnessRunSnapshot

object HarnessPages {
    const val MINE = "mine"
    const val CHAT = "harness"
    const val SESSIONS = "harness_sessions"
    const val ENDPOINTS = "harness_endpoints"
    const val PRIVACY = "harness_privacy"
}

data class HarnessViewState(
    val endpoints: List<EndpointProfile> = emptyList(),
    val draft: EndpointProfile? = null,
    val conversations: List<ConversationEntity> = emptyList(),
    val run: HarnessRunSnapshot? = null,
    val selectedAgent: HarnessAgent? = null,
    val prompt: String = "",
    val endpointStatus: String = "",
    val secretEdited: Boolean = false,
    val historyCollection: Boolean = false,
    val readGrants: Map<String, Boolean> = emptyMap(),
) {
    val running: Boolean get() = run?.phase in setOf(
        RunPhase.ROUTING, RunPhase.STREAMING, RunPhase.AWAITING_TOOL_APPROVAL, RunPhase.EXECUTING_TOOLS,
    )
}

@Composable
fun harnessAgentLabel(agent: HarnessAgent?): String = stringResource(
    when (agent) {
        null -> R.string.harness_auto
        HarnessAgent.GENERAL -> R.string.harness_agent_general
        HarnessAgent.DIAGNOSTICS -> R.string.harness_agent_diagnostics
        HarnessAgent.SETTINGS -> R.string.harness_agent_settings
        HarnessAgent.HISTORY -> R.string.harness_agent_history
        HarnessAgent.DISCOVERY -> R.string.harness_agent_discovery
    },
)

@Composable
fun harnessDialectLabel(dialect: HarnessDialect): String = stringResource(
    when (dialect) {
        HarnessDialect.OPENAI_CHAT -> R.string.harness_dialect_openai
        HarnessDialect.OPENAI_RESPONSES -> R.string.harness_dialect_responses
        HarnessDialect.AZURE_OPENAI -> R.string.harness_dialect_azure
        HarnessDialect.ANTHROPIC_MESSAGES -> R.string.harness_dialect_anthropic
        HarnessDialect.GEMINI_GENERATE_CONTENT -> R.string.harness_dialect_gemini
        HarnessDialect.OLLAMA_CHAT -> R.string.harness_dialect_ollama
    },
)

@Composable
fun harnessReasoningLabel(level: ReasoningLevel): String = stringResource(
    when (level) {
        ReasoningLevel.DEFAULT -> R.string.harness_reasoning_default
        ReasoningLevel.NONE -> R.string.harness_reasoning_none
        ReasoningLevel.LOW -> R.string.harness_reasoning_low
        ReasoningLevel.MEDIUM -> R.string.harness_reasoning_medium
        ReasoningLevel.HIGH -> R.string.harness_reasoning_high
        ReasoningLevel.XHIGH -> R.string.harness_reasoning_xhigh
        ReasoningLevel.MAX -> R.string.harness_reasoning_max
    },
)

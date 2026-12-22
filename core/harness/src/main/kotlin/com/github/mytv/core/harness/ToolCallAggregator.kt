package com.github.mytv.core.harness

data class PendingToolCall(
    val callId: String,
    val name: String,
    val index: Int,
    val argumentsJson: String,
    val providerItemJson: String? = null,
)

class ToolCallAggregationException(val reason: String) : IllegalStateException(reason)

class ToolCallAggregator {
    private val calls = linkedMapOf<String, MutableCall>()
    private val completed = mutableSetOf<String>()

    fun apply(event: ProviderEvent) {
        when (event) {
            is ProviderEvent.ToolCallStarted -> {
                require(event.callId.isNotBlank() && event.name.isNotBlank()) { "INVALID_TOOL_IDENTITY" }
                val existing = calls[event.callId]
                if (existing == null) {
                    calls[event.callId] = MutableCall(event.callId, event.name, event.index, StringBuilder(), event.itemId)
                } else {
                    require(existing.name == event.name) { "TOOL_NAME_CHANGED" }
                }
            }
            is ProviderEvent.ToolCallDelta -> {
                val call = calls[event.callId] ?: throw ToolCallAggregationException("UNKNOWN_TOOL_CALL")
                require(event.callId !in completed) { "TOOL_CALL_ALREADY_COMPLETE" }
                call.arguments.append(event.argumentsDelta)
                if (call.arguments.length > 64 * 1024) throw ToolCallAggregationException("ARGUMENTS_TOO_LARGE")
            }
            is ProviderEvent.ToolCallCompleted -> {
                require(calls.containsKey(event.callId)) { "UNKNOWN_TOOL_CALL" }
                completed += event.callId
            }
            else -> Unit
        }
    }

    fun readyCalls(stopReason: ProviderStopReason): List<PendingToolCall> {
        if (stopReason == ProviderStopReason.MAX_TOKENS || stopReason == ProviderStopReason.REFUSAL) {
            throw ToolCallAggregationException("TRUNCATED_${stopReason.name}")
        }
        return calls.values.map { call ->
            if (call.index !in completedIndexes(call.id)) {
                throw ToolCallAggregationException("INCOMPLETE_TOOL_CALL")
            }
            PendingToolCall(call.id, call.name, call.index, call.arguments.toString().ifEmpty { "{}" }, call.itemId)
        }
    }

    private fun completedIndexes(id: String): Set<Int> = if (id in completed) setOf(calls.getValue(id).index) else emptySet()

    private data class MutableCall(
        val id: String,
        val name: String,
        val index: Int,
        val arguments: StringBuilder,
        val itemId: String?,
    )
}

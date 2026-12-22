package com.github.mytv.core.harness

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ToolCallAggregatorTest {
    @Test
    fun `interleaved calls are aggregated by id`() {
        val aggregator = ToolCallAggregator()
        aggregator.apply(ProviderEvent.ToolCallStarted("a", "history.query", 0))
        aggregator.apply(ProviderEvent.ToolCallStarted("b", "device.get_capabilities", 1))
        aggregator.apply(ProviderEvent.ToolCallDelta("a", "{\"limit\":"))
        aggregator.apply(ProviderEvent.ToolCallDelta("b", "{}"))
        aggregator.apply(ProviderEvent.ToolCallCompleted("b", 1))
        aggregator.apply(ProviderEvent.ToolCallDelta("a", "5}"))
        aggregator.apply(ProviderEvent.ToolCallCompleted("a", 0))
        val ready = aggregator.readyCalls(ProviderStopReason.TOOL_CALLS)
        assertEquals(listOf("a", "b"), ready.map { it.callId })
        assertEquals("{\"limit\":5}", ready.first().argumentsJson)
    }

    @Test
    fun `truncated or incomplete calls never execute`() {
        val truncated = ToolCallAggregator()
        truncated.apply(ProviderEvent.ToolCallStarted("a", "settings.set", 0))
        truncated.apply(ProviderEvent.ToolCallDelta("a", "{\"key\":"))
        truncated.apply(ProviderEvent.ToolCallCompleted("a", 0))
        assertThrows(ToolCallAggregationException::class.java) { truncated.readyCalls(ProviderStopReason.MAX_TOKENS) }

        val incomplete = ToolCallAggregator()
        incomplete.apply(ProviderEvent.ToolCallStarted("b", "settings.set", 0))
        incomplete.apply(ProviderEvent.ToolCallDelta("b", "{}"))
        assertThrows(ToolCallAggregationException::class.java) { incomplete.readyCalls(ProviderStopReason.TOOL_CALLS) }
    }
}

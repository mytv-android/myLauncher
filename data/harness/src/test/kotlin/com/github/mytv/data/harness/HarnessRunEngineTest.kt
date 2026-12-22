package com.github.mytv.data.harness

import com.github.mytv.core.harness.EndpointProfile
import com.github.mytv.core.harness.HarnessAgent
import com.github.mytv.core.harness.HarnessDialect
import com.github.mytv.core.harness.HarnessEvent
import com.github.mytv.core.harness.JObject
import com.github.mytv.core.harness.PendingToolCall
import com.github.mytv.core.harness.ProviderEvent
import com.github.mytv.core.harness.ProviderStopReason
import com.github.mytv.core.harness.RunPhase
import com.github.mytv.core.harness.ToolPermission
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HarnessRunEngineTest {
    @Test
    fun `write has zero side effects before approval`() = runBlocking {
        val transport = FakeTransport(
            toolRound("call-1", "settings.set", "{\"key\":\"ambient.quality\",\"value\":\"1080p\",\"expectedVersion\":1}"),
            listOf(ProviderEvent.TextDelta("done"), ProviderEvent.Finished(ProviderStopReason.COMPLETE)),
        )
        val facade = FakeFacade()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val engine = HarnessRunEngine(scope, FakeStore(), transport, facade, "myHarness/1.0(myLauncher)")
            val run = engine.start(endpoint(), "conversation", "change quality", HarnessAgent.SETTINGS, emptyList())
            val pending = withTimeout(5000) { run.snapshot.first { it.pending != null } }.pending!!
            assertEquals("settings.set", pending.toolName)
            assertEquals(0, facade.executions.get())
            engine.decide(run.runId, "call-1", true, false)
            withTimeout(5000) { run.snapshot.first { it.phase == RunPhase.COMPLETED } }
            assertEquals(1, facade.executions.get())
        } finally { scope.cancel() }
    }

    @Test
    fun `truncated tool arguments never execute`() = runBlocking {
        val transport = FakeTransport(listOf(
            ProviderEvent.ToolCallStarted("call-1", "settings.set"),
            ProviderEvent.ToolCallDelta("call-1", "{\"key\":"),
            ProviderEvent.ToolCallCompleted("call-1"),
            ProviderEvent.Finished(ProviderStopReason.MAX_TOKENS),
        ))
        val facade = FakeFacade()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val engine = HarnessRunEngine(scope, FakeStore(), transport, facade, "ua")
            val run = engine.start(endpoint(), "conversation", "change", HarnessAgent.SETTINGS, emptyList())
            withTimeout(5000) { run.snapshot.first { it.phase == RunPhase.FAILED } }
            assertEquals(0, facade.executions.get())
        } finally { scope.cancel() }
    }

    @Test
    fun `automatic route selects diagnostics before business tools`() = runBlocking {
        val transport = FakeTransport(
            toolRound("route-1", "agent.select", "{\"agent\":\"diagnostics\",\"confidence\":0.95,\"reason\":\"playback\"}"),
            listOf(ProviderEvent.TextDelta("ok"), ProviderEvent.Finished(ProviderStopReason.COMPLETE)),
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val engine = HarnessRunEngine(scope, FakeStore(), transport, FakeFacade(), "ua")
            val run = engine.start(endpoint(), "conversation", "why did playback fail", null, emptyList())
            val result = withTimeout(5000) { run.snapshot.first { it.phase == RunPhase.COMPLETED } }
            assertEquals(HarnessAgent.DIAGNOSTICS, result.agent)
            assertEquals(2, transport.requests.size)
            assertTrue(transport.requests[0].bodyJson.contains("agent.select"))
            assertTrue(transport.requests[1].bodyJson.contains("playback.list_events"))
        } finally { scope.cancel() }
    }

    @Test
    fun `three readonly tools run concurrently with bounded parallelism`() = runBlocking {
        val calls = (0 until 3).flatMap { index -> listOf(
            ProviderEvent.ToolCallStarted("call-$index", "device.get_capabilities", index),
            ProviderEvent.ToolCallDelta("call-$index", "{}", index),
            ProviderEvent.ToolCallCompleted("call-$index", index),
        ) } + ProviderEvent.Finished(ProviderStopReason.TOOL_CALLS)
        val transport = FakeTransport(calls, listOf(ProviderEvent.TextDelta("done"), ProviderEvent.Finished(ProviderStopReason.COMPLETE)))
        val facade = FakeFacade(delayMillis = 100)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val engine = HarnessRunEngine(scope, FakeStore(), transport, facade, "ua")
            val run = engine.start(endpoint(), "conversation", "diagnose", HarnessAgent.DIAGNOSTICS, emptyList())
            withTimeout(5000) { run.snapshot.first { it.phase == RunPhase.COMPLETED } }
            assertEquals(3, facade.executions.get())
            assertTrue("max=${facade.maxActive.get()}", facade.maxActive.get() in 2..3)
        } finally { scope.cancel() }
    }

    @Test
    fun `log reading requires approval until session granted`() = runBlocking {
        val transport = FakeTransport(
            toolRound("call-1", "logs.app", "{\"level\":\"W\",\"lines\":10}"),
            listOf(ProviderEvent.TextDelta("done"), ProviderEvent.Finished(ProviderStopReason.COMPLETE)),
        )
        val granted = mutableSetOf<String>()
        val facade = FakeFacade(granted = granted)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val engine = HarnessRunEngine(scope, FakeStore(), transport, facade, "ua")
            val run = engine.start(endpoint(), "conversation", "read error logs", HarnessAgent.DIAGNOSTICS, emptyList())
            val pending = withTimeout(5000) { run.snapshot.first { it.pending != null } }.pending!!
            assertEquals("logs.app", pending.toolName)
            assertEquals(0, facade.executions.get())
            engine.decide(run.runId, "call-1", true, true)
            withTimeout(5000) { run.snapshot.first { it.phase == RunPhase.COMPLETED } }
            assertEquals(1, facade.executions.get())
            assertTrue("logs" in granted)
        } finally { scope.cancel() }
    }

    private fun toolRound(id: String, name: String, arguments: String): List<ProviderEvent> = listOf(
        ProviderEvent.ToolCallStarted(id, name),
        ProviderEvent.ToolCallDelta(id, arguments),
        ProviderEvent.ToolCallCompleted(id),
        ProviderEvent.Finished(ProviderStopReason.TOOL_CALLS),
    )

    private fun endpoint() = EndpointProfile("endpoint", "Test", HarnessDialect.OPENAI_CHAT, "https://api.example.com/v1", "model")

    private class FakeStore : HarnessRunStore {
        override fun secret(endpointId: String): String? = null
        override suspend fun appendMessage(conversationId: String, role: String, text: String, nativeJson: String?): Long = 0
        override suspend fun appendEvent(conversationId: String, event: HarnessEvent) = Unit
    }

    private class FakeTransport(vararg rounds: List<ProviderEvent>) : ProviderTransport {
        private val scripts = rounds.toMutableList()
        val requests = mutableListOf<ProviderRequest>()
        override suspend fun stream(request: ProviderRequest, dialect: HarnessDialect, secrets: Set<String>, onEvent: (ProviderEvent) -> Unit) {
            requests += request
            val events = synchronized(scripts) { scripts.removeFirst() }
            events.forEach(onEvent)
        }
    }

    private class FakeFacade(
        private val delayMillis: Long = 0,
        private val granted: MutableSet<String>? = null,
    ) : HarnessToolFacade {
        val executions = AtomicInteger()
        val maxActive = AtomicInteger()
        private val active = AtomicInteger()
        override fun readGranted(category: String): Boolean = granted?.let { category in it } ?: true
        override fun grantRead(category: String, granted: Boolean) {
            this.granted?.let { if (granted) it += category else it -= category }
        }
        override suspend fun preview(call: PendingToolCall, arguments: JObject): ToolPreview = ToolPreview(
            call.callId, call.name, ToolPermission.W2, call.name, arguments.optString("key"),
        )
        override suspend fun execute(call: PendingToolCall, arguments: JObject): JObject {
            val current = active.incrementAndGet()
            maxActive.updateAndGet { maxOf(it, current) }
            executions.incrementAndGet()
            if (delayMillis > 0) delay(delayMillis)
            active.decrementAndGet()
            return JObject().put("ok", true).put("callId", call.callId)
        }
    }
}

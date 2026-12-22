package com.github.mytv.launcher

import com.github.mytv.core.harness.EndpointProfile
import com.github.mytv.core.harness.HarnessAgent
import com.github.mytv.core.harness.HarnessDialect
import com.github.mytv.core.harness.HarnessEvent
import com.github.mytv.core.harness.HarnessEventType
import com.github.mytv.core.harness.ReasoningLevel
import com.github.mytv.core.harness.RunPhase
import com.github.mytv.data.harness.ConversationEntity
import com.github.mytv.data.harness.HarnessRunSnapshot
import com.github.mytv.data.harness.ToolPreview
import fi.iki.elonen.NanoHTTPD
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

class HarnessRemoteApi(
    private val controller: LauncherHarnessController,
) {
    private val streamScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun handle(
        session: NanoHTTPD.IHTTPSession,
        uri: String,
        method: NanoHTTPD.Method,
    ): NanoHTTPD.Response = try {
        if (method == NanoHTTPD.Method.GET && uri == "/api/harness/events") {
            val runId = session.parameters["runId"]?.firstOrNull().orEmpty()
            val after = session.parameters["after"]?.firstOrNull()?.toLongOrNull() ?: 0
            events(runId, after)
        } else {
            runBlocking(Dispatchers.IO) { route(session, uri, method) }
        }
    } catch (error: RemoteError) {
        json(error.status, JSONObject().put("error", error.message))
    } catch (error: IllegalArgumentException) {
        json(400, JSONObject().put("error", error.message ?: "bad request"))
    } catch (error: IllegalStateException) {
        json(409, JSONObject().put("error", error.message ?: "conflict"))
    } catch (error: Exception) {
        json(500, JSONObject().put("error", "internal error"))
    }

    private suspend fun route(
        session: NanoHTTPD.IHTTPSession,
        uri: String,
        method: NanoHTTPD.Method,
    ): NanoHTTPD.Response {
        if (method == NanoHTTPD.Method.GET && uri == "/api/harness/state") {
            val requested = session.parameters["conversationId"]?.firstOrNull()
            return json(200, state(requested))
        }
        val body = if (method == NanoHTTPD.Method.POST) readJson(session) else JSONObject()
        return when {
            method == NanoHTTPD.Method.POST && uri == "/api/harness/conversations" -> {
                val endpoint = controller.currentEndpoint() ?: throw RemoteError(400, "ENDPOINT_REQUIRED")
                val agent = HarnessAgent.fromId(body.optString("agentId").takeIf { it.isNotBlank() && it != "auto" })
                val conversation = controller.repository.createConversation(endpoint, agent, body.optString("title", "myHarness"))
                controller.selectConversation(conversation.id)
                controller.refreshConversations()
                json(200, conversationJson(conversation))
            }
            method == NanoHTTPD.Method.POST && uri == "/api/harness/conversations/open" -> {
                val snapshot = controller.selectConversation(body.optString("id")) ?: throw RemoteError(404, "CONVERSATION_NOT_FOUND")
                json(200, snapshotJson(snapshot))
            }
            method == NanoHTTPD.Method.POST && uri == "/api/harness/conversations/delete" -> {
                val id = body.optString("id")
                require(controller.repository.conversation(id) != null) { "CONVERSATION_NOT_FOUND" }
                controller.deleteConversation(id)
                json(200, JSONObject().put("ok", true))
            }
            method == NanoHTTPD.Method.POST && uri == "/api/harness/runs" -> {
                val run = controller.startRun(
                    text = body.optString("text"),
                    conversationId = body.optString("conversationId").takeIf { it.isNotBlank() },
                    agent = body.optString("agentId").takeIf { it.isNotBlank() && it != "auto" }?.let(HarnessAgent::fromId),
                    endpointId = body.optString("endpointId").takeIf { it.isNotBlank() },
                )
                json(200, JSONObject().put("runId", run.runId).put("conversationId", run.snapshot.value.conversationId))
            }
            method == NanoHTTPD.Method.POST && uri == "/api/harness/runs/stop" -> {
                controller.stop(body.optString("runId"))
                json(200, JSONObject().put("ok", true))
            }
            method == NanoHTTPD.Method.POST && uri == "/api/harness/tools/decision" -> {
                val callId = body.optString("callId")
                val run = controller.engine.runs.values.firstOrNull { it.snapshot.value.pending?.callId == callId }
                    ?: throw RemoteError(404, "PENDING_TOOL_NOT_FOUND")
                controller.decide(callId, body.optBoolean("allow"), body.optBoolean("remember"), run.runId)
                json(200, JSONObject().put("ok", true))
            }
            method == NanoHTTPD.Method.POST && uri == "/api/harness/permissions" -> {
                val category = body.optString("category")
                val granted = body.optBoolean("granted")
                if (category == "history_collection") {
                    if (controller.history.collectionEnabled != granted) controller.toggleHistoryCollection()
                } else {
                    require(category in LauncherHarnessController.READ_CATEGORIES) { "UNKNOWN_PERMISSION" }
                    controller.setReadGrant(category, granted)
                }
                json(200, permissionsJson())
            }
            method == NanoHTTPD.Method.POST && uri == "/api/harness/privacy/clear_history" -> {
                controller.history.clear()
                json(200, JSONObject().put("ok", true))
            }
            method == NanoHTTPD.Method.POST && uri == "/api/harness/endpoints/save" -> {
                val profile = endpointProfile(body)
                val saved = controller.saveRemoteEndpoint(profile, body.optString("apiKey").takeIf { it.isNotBlank() })
                json(200, endpointJson(saved))
            }
            method == NanoHTTPD.Method.POST && uri == "/api/harness/endpoints/delete" -> {
                controller.deleteRemoteEndpoint(body.optString("id"))
                json(200, JSONObject().put("ok", true))
            }
            method == NanoHTTPD.Method.POST && uri == "/api/harness/endpoints/test" -> {
                val id = body.optString("id")
                val result = controller.testEndpoint(id)
                json(200, JSONObject().put("ok", result == controller.appContext.getString(com.github.mytv.feature.harness.R.string.harness_connected))
                    .put("error", if (result == controller.appContext.getString(com.github.mytv.feature.harness.R.string.harness_connected)) JSONObject.NULL else result))
            }
            else -> throw RemoteError(404, "not found")
        }
    }

    private suspend fun state(requestedConversation: String?): JSONObject {
        val conversationId = requestedConversation?.takeIf { it.isNotBlank() } ?: controller.activeConversationId()
        val snapshot = conversationId?.let { controller.conversationSnapshot(it) }
        val runId = controller.activeRunId()
        val live = runId?.let(controller::liveRun)
        return JSONObject()
            .put("agents", JSONArray().apply {
                HarnessAgent.entries.forEach { agent -> put(JSONObject().put("id", agent.id).put("name", agentName(agent))) }
            })
            .put("dialects", JSONArray().apply {
                HarnessDialect.entries.forEach { dialect -> put(JSONObject().put("id", dialect.id).put("name", dialect.id)) }
            })
            .put("endpoints", JSONArray().apply { controller.repository.endpoints.value.forEach { put(endpointJson(it)) } })
            .put("conversations", JSONArray().apply { controller.repository.conversations().forEach { put(conversationJson(it)) } })
            .put("activeConversationId", conversationId ?: JSONObject.NULL)
            .put("activeRunId", runId ?: JSONObject.NULL)
            .put("messages", snapshot?.let { messagesJson(it) } ?: JSONArray())
            .put("run", snapshot?.let { snapshotJson(it) } ?: JSONObject.NULL)
            .put("events", JSONArray().apply {
                live?.events?.value?.takeLast(200)?.forEach { put(eventJson(it)) }
            })
            .put("permissions", permissionsJson())
            .put("canChat", controller.repository.endpoints.value.isNotEmpty())
    }

    private fun endpointJson(profile: EndpointProfile): JSONObject = JSONObject()
        .put("id", profile.id).put("name", profile.name).put("dialect", profile.dialect.id)
        .put("baseUrl", profile.baseUrl).put("model", profile.model).put("reasoning", profile.reasoning.id)
        .put("azureDeployment", profile.azureDeployment).put("azureApiVersion", profile.azureApiVersion)
        .put("reasoningMapping", profile.reasoningMapping).put("secretHeaderName", profile.secretHeaderName)
        .put("secretPrefix", profile.secretPrefix).put("extraHeaders", JSONObject(profile.extraHeaders))
        .put("hasSecret", profile.hasSecret)

    private fun endpointProfile(body: JSONObject): EndpointProfile {
        val headers = mutableMapOf<String, String>()
        body.optJSONObject("extraHeaders")?.let { json ->
            json.keys().forEach { key -> headers[key] = json.optString(key) }
        }
        return EndpointProfile(
            id = body.optString("id"),
            name = body.optString("name"),
            dialect = HarnessDialect.fromId(body.optString("dialect")),
            baseUrl = body.optString("baseUrl"),
            model = body.optString("model"),
            reasoning = ReasoningLevel.fromId(body.optString("reasoning")),
            azureDeployment = body.optString("azureDeployment"),
            azureApiVersion = body.optString("azureApiVersion"),
            reasoningMapping = body.optString("reasoningMapping", "auto"),
            secretHeaderName = body.optString("secretHeaderName"),
            secretPrefix = body.optString("secretPrefix"),
            extraHeaders = headers,
        )
    }

    private fun conversationJson(conversation: ConversationEntity): JSONObject = JSONObject()
        .put("id", conversation.id).put("endpointId", conversation.endpointId).put("model", conversation.model)
        .put("agent", conversation.agent).put("title", conversation.title).put("createdAt", conversation.createdAt)
        .put("updatedAt", conversation.updatedAt)

    private fun snapshotJson(snapshot: HarnessRunSnapshot): JSONObject = JSONObject()
        .put("runId", snapshot.runId).put("conversationId", snapshot.conversationId).put("phase", snapshot.phase.name)
        .put("agent", snapshot.agent.id).put("messages", messagesJson(snapshot))
        .put("tools", JSONArray().apply {
            snapshot.tools.forEach { tool -> put(JSONObject().put("callId", tool.callId).put("name", tool.name)
                .put("state", tool.state).put("arguments", tool.arguments).put("result", tool.result)) }
        })
        .put("pending", snapshot.pending?.let { pendingJson(it) } ?: JSONObject.NULL)
        .put("errorCode", snapshot.errorCode).put("errorMessage", snapshot.errorMessage)
        .put("usage", JSONObject().put("input", snapshot.usage.inputTokens).put("output", snapshot.usage.outputTokens)
            .put("cached", snapshot.usage.cachedTokens))

    private fun messagesJson(snapshot: HarnessRunSnapshot): JSONArray = JSONArray().apply {
        snapshot.messages.forEach { message -> put(JSONObject().put("id", message.id).put("role", message.role)
            .put("text", message.text).put("reasoning", message.reasoning)) }
    }

    private fun pendingJson(pending: ToolPreview): JSONObject = JSONObject()
        .put("callId", pending.callId).put("toolName", pending.toolName).put("permission", pending.permission.name)
        .put("action", pending.action).put("target", pending.target).put("beforeJson", pending.beforeJson)
        .put("afterJson", pending.afterJson).put("dataCategory", pending.dataCategory)

    private fun permissionsJson(): JSONObject = JSONObject()
        .put("readGrants", JSONObject(controller.state.readGrants))
        .put("historyCollection", controller.history.collectionEnabled)

    private fun events(runId: String, after: Long): NanoHTTPD.Response {
        require(runId.isNotBlank() && runId.length <= 80 && after >= 0) { "INVALID_RUN" }
        val live = controller.liveRun(runId)
        val persisted = runBlocking(Dispatchers.IO) { controller.repository.events(runId, after) }
        if (live == null && persisted.isEmpty()) throw RemoteError(404, "RUN_NOT_FOUND")
        val output = PipedOutputStream()
        val input = PipedInputStream(output, 64 * 1024)
        streamScope.launch {
            var last = after
            try {
                output.write(": connected\n\n".toByteArray(StandardCharsets.UTF_8))
                output.flush()
                persisted.forEach { event ->
                    if (event.seq > last) {
                        writeEvent(output, event)
                        last = event.seq
                    }
                }
                if (live == null) return@launch
                while (isActive) {
                    var batch = emptyList<HarnessEvent>()
                    val terminal = live.snapshot.value.phase in TERMINAL_PHASES
                    val received = withTimeoutOrNull(15_000L) {
                        live.events.first { events ->
                            batch = events.filter { it.seq > last }
                            batch.isNotEmpty() || terminal && last >= (events.lastOrNull()?.seq ?: 0L)
                        }
                    }
                    batch.forEach { event ->
                        writeEvent(output, event)
                        last = event.seq
                    }
                    if (live.snapshot.value.phase in TERMINAL_PHASES && last >= (live.events.value.lastOrNull()?.seq ?: 0L)) {
                        return@launch
                    }
                    if (received == null) {
                        output.write(": keepalive\n\n".toByteArray(StandardCharsets.UTF_8))
                        output.flush()
                    }
                }
            } catch (_: IOException) {
            } finally {
                runCatching { output.close() }
                runCatching { input.close() }
            }
        }
        return NanoHTTPD.newChunkedResponse(NanoHTTPD.Response.Status.OK, "text/event-stream; charset=utf-8", input).apply {
            addHeader("Cache-Control", "no-store")
            addHeader("X-Accel-Buffering", "no")
        }
    }

    private fun writeEvent(output: PipedOutputStream, event: HarnessEvent) {
        val bytes = ("id: ${event.seq}\nevent: harness\ndata: ${eventJson(event)}\n\n").toByteArray(StandardCharsets.UTF_8)
        output.write(bytes)
        output.flush()
    }

    private fun eventJson(event: HarnessEvent): JSONObject = JSONObject()
        .put("runId", event.runId).put("seq", event.seq).put("type", event.type.wire)
        .put("payload", runCatching { JSONObject(event.payload) }.getOrElse { JSONObject().put("value", event.payload) })
        .put("payloadJson", event.payload).put("createdAtMillis", event.createdAtMillis)

    private fun agentName(agent: HarnessAgent): String = controller.appContext.getString(
        when (agent) {
            HarnessAgent.GENERAL -> com.github.mytv.feature.harness.R.string.harness_agent_general
            HarnessAgent.DIAGNOSTICS -> com.github.mytv.feature.harness.R.string.harness_agent_diagnostics
            HarnessAgent.SETTINGS -> com.github.mytv.feature.harness.R.string.harness_agent_settings
            HarnessAgent.HISTORY -> com.github.mytv.feature.harness.R.string.harness_agent_history
            HarnessAgent.DISCOVERY -> com.github.mytv.feature.harness.R.string.harness_agent_discovery
        },
    )

    private fun readJson(session: NanoHTTPD.IHTTPSession): JSONObject {
        val declared = session.headers["content-length"]?.toLongOrNull()
        if (declared != null && declared > MAX_BODY) throw RemoteError(413, "body too large")
        val limit = ((declared ?: MAX_BODY).coerceAtMost(MAX_BODY) + 1).toInt()
        val buffer = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(4096)
        while (buffer.size() < limit) {
            val count = session.inputStream.read(chunk, 0, minOf(chunk.size, limit - buffer.size()))
            if (count < 0) break
            if (count > 0) buffer.write(chunk, 0, count)
        }
        val bytes = buffer.toByteArray()
        if (bytes.size > MAX_BODY) throw RemoteError(413, "body too large")
        if (bytes.isEmpty()) return JSONObject()
        return runCatching { JSONObject(String(bytes, StandardCharsets.UTF_8)) }.getOrElse { throw RemoteError(400, "bad json") }
    }

    private fun json(code: Int, value: JSONObject): NanoHTTPD.Response {
        val bytes = value.toString().toByteArray(StandardCharsets.UTF_8)
        return NanoHTTPD.newFixedLengthResponse(status(code), "application/json; charset=utf-8", ByteArrayInputStream(bytes), bytes.size.toLong())
            .apply { addHeader("Cache-Control", "no-store") }
    }

    private fun status(code: Int): NanoHTTPD.Response.IStatus = object : NanoHTTPD.Response.IStatus {
        override fun getRequestStatus(): Int = code
        override fun getDescription(): String = "$code Status"
    }

    private class RemoteError(val status: Int, message: String) : IllegalArgumentException(message)

    companion object {
        private const val MAX_BODY = 64 * 1024L
        private val TERMINAL_PHASES = setOf(RunPhase.COMPLETED, RunPhase.FAILED, RunPhase.CANCELLED, RunPhase.BUDGET_EXHAUSTED)
    }
}

package com.github.mytv.data.harness

import com.github.mytv.core.harness.EndpointProfile
import com.github.mytv.core.harness.HarnessAgent
import com.github.mytv.core.harness.HarnessDialect
import com.github.mytv.core.harness.HarnessEvent
import com.github.mytv.core.harness.HarnessEventType
import com.github.mytv.core.harness.JObject
import com.github.mytv.core.harness.ReasoningLevel
import com.github.mytv.core.harness.RequestPolicy
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class HarnessRepository(
    private val database: HarnessDatabase,
    private val secrets: SecretStore,
) : HarnessRunStore {
    private val dao get() = database.dao()
    private val _endpoints = MutableStateFlow<List<EndpointProfile>>(emptyList())
    val endpoints: StateFlow<List<EndpointProfile>> = _endpoints.asStateFlow()

    suspend fun refreshEndpoints() {
        _endpoints.value = dao.endpoints().map { it.profile() }
    }

    suspend fun endpoint(id: String): EndpointProfile? = dao.endpoints().firstOrNull { it.id == id }?.profile()

    suspend fun saveEndpoint(profile: EndpointProfile, newSecret: String?): EndpointProfile {
        val normalized = profile.copy(
            id = profile.id.ifBlank { UUID.randomUUID().toString() },
            name = profile.name.trim(),
            baseUrl = RequestPolicy.normalizeBaseUrl(profile.baseUrl),
            model = profile.model.trim(),
            azureDeployment = profile.azureDeployment.trim(),
            azureApiVersion = profile.azureApiVersion.trim(),
            extraHeaders = validatedHeaders(profile.extraHeaders),
        )
        require(normalized.name.isNotEmpty()) { "NAME_REQUIRED" }
        require(normalized.model.isNotEmpty()) { "MODEL_REQUIRED" }
        if (normalized.dialect == HarnessDialect.AZURE_OPENAI) {
            require(normalized.azureDeployment.isNotEmpty() && normalized.azureApiVersion.isNotEmpty()) { "AZURE_DEPLOYMENT_REQUIRED" }
        }
        if (!newSecret.isNullOrBlank()) secrets.save(normalized.id, newSecret)
        val saved = normalized.copy(hasSecret = secrets.exists(normalized.id))
        dao.putEndpoint(saved.entity())
        refreshEndpoints()
        return saved
    }

    suspend fun deleteEndpoint(id: String) {
        secrets.delete(id)
        dao.deleteEndpoint(id)
        refreshEndpoints()
    }

    override fun secret(endpointId: String): String? = secrets.read(endpointId)

    suspend fun createConversation(endpoint: EndpointProfile, agent: HarnessAgent, title: String): ConversationEntity {
        val now = System.currentTimeMillis()
        val conversation = ConversationEntity(UUID.randomUUID().toString(), endpoint.id, endpoint.model, agent.id, title.take(120), now, now)
        dao.putConversation(conversation)
        return conversation
    }

    suspend fun conversations(): List<ConversationEntity> = dao.conversations()

    suspend fun conversation(id: String): ConversationEntity? = dao.conversation(id)

    override suspend fun appendMessage(conversationId: String, role: String, text: String, nativeJson: String?): Long {
        val position = dao.lastMessagePosition(conversationId) + 1
        val now = System.currentTimeMillis()
        dao.putMessage(MessageEntity(conversationId, position, role, text, nativeJson, now))
        dao.conversation(conversationId)?.let { dao.putConversation(it.copy(updatedAt = now)) }
        return position
    }

    suspend fun messages(conversationId: String): List<MessageEntity> = dao.messages(conversationId)

    override suspend fun appendEvent(conversationId: String, event: HarnessEvent) {
        dao.putEvent(RunEventEntity(event.runId, event.seq, conversationId, event.type.wire, event.payload, event.createdAtMillis))
    }

    suspend fun events(runId: String, afterSeq: Long): List<HarnessEvent> = dao.events(runId, afterSeq).map {
        HarnessEvent(it.runId, it.seq, HarnessEventType.fromWire(it.type) ?: HarnessEventType.RUN_FAILED, it.payload, it.createdAt)
    }

    suspend fun deleteConversation(id: String) {
        dao.deleteMessages(id)
        dao.deleteConversation(id)
    }

    suspend fun prune(retentionMillis: Long = 30L * 24 * 60 * 60 * 1000) {
        dao.pruneEvents(System.currentTimeMillis() - retentionMillis)
    }

    private fun validatedHeaders(headers: Map<String, String>): Map<String, String> {
        require(headers.size <= 20) { "TOO_MANY_HEADERS" }
        val forbidden = setOf("authorization", "proxy-authorization", "x-api-key", "api-key", "x-goog-api-key", "cookie")
        headers.forEach { (name, value) ->
            require(HEADER_NAME.matches(name)) { "INVALID_HEADER_NAME" }
            require(name.lowercase() !in forbidden) { "SECRET_HEADER_MUST_USE_SECRET_STORE" }
            require(value.length <= 2048 && !value.contains('\r') && !value.contains('\n')) { "INVALID_HEADER_VALUE" }
        }
        return headers.toMap()
    }

    private fun EndpointEntity.profile(): EndpointProfile {
        val headers = JObject(extraHeaders).values.mapValues { it.value?.toString().orEmpty() }
        return EndpointProfile(
            id, name, HarnessDialect.fromId(dialect), baseUrl, model, ReasoningLevel.fromId(reasoning),
            azureDeployment, azureApiVersion, reasoningMapping, secretHeader, secretPrefix, headers, hasSecret,
        )
    }

    private fun EndpointProfile.entity(): EndpointEntity = EndpointEntity(
        id, name, dialect.id, baseUrl, model, reasoning.id, azureDeployment, azureApiVersion,
        reasoningMapping, secretHeaderName, secretPrefix,
        JObject().apply { extraHeaders.forEach { (key, value) -> put(key, value) } }.toString(), hasSecret,
    )

    companion object {
        private val HEADER_NAME = Regex("^[!#$%&'*+.^_`|~0-9A-Za-z-]+$")
    }
}

package com.github.mytv.launcher

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.github.mytv.core.harness.EndpointProfile
import com.github.mytv.core.harness.HarnessAgent
import com.github.mytv.core.harness.HarnessDialect
import com.github.mytv.core.harness.JArray
import com.github.mytv.core.harness.JObject
import com.github.mytv.core.harness.PendingToolCall
import com.github.mytv.core.harness.ReasoningLevel
import com.github.mytv.core.harness.RequestPolicy
import com.github.mytv.core.harness.RunPhase
import com.github.mytv.data.harness.ConversationEntity
import com.github.mytv.data.harness.HarnessDatabase
import com.github.mytv.data.harness.HarnessRepository
import com.github.mytv.data.harness.HarnessRun
import com.github.mytv.data.harness.HarnessRunEngine
import com.github.mytv.data.harness.HarnessRunSnapshot
import com.github.mytv.data.harness.HarnessTurn
import com.github.mytv.data.harness.HarnessUiMessage
import com.github.mytv.data.harness.HistoryRepository
import com.github.mytv.data.harness.OkHttpProviderTransport
import com.github.mytv.data.harness.PlaybackEventRecorder
import com.github.mytv.data.harness.SecretStore
import com.github.mytv.feature.harness.HarnessPages
import com.github.mytv.feature.harness.HarnessViewState
import com.github.mytv.feature.harness.R
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

class LauncherHarnessController(
    context: Context,
    internal val model: LauncherModel,
    private val scope: CoroutineScope,
) {
    internal val appContext = context.applicationContext
    internal val database = HarnessDatabase.get(appContext)
    internal val repository = HarnessRepository(database, SecretStore(appContext))
    val history = HistoryRepository(appContext, database)
    val playback = PlaybackEventRecorder(database)
    private val preferences = appContext.getSharedPreferences("harness_privacy", Context.MODE_PRIVATE)
    private val transport = OkHttpProviderTransport()
    internal val tools = LauncherHarnessTools(this)
    internal val engine = HarnessRunEngine(scope, repository, transport, tools, userAgent())
    private var runObservation: Job? = null
    private var secretDraft = ""
    private var endpointTestJob: Job? = null

    var state by mutableStateOf(HarnessViewState())
        private set
    var editor by mutableStateOf<HarnessEditorState?>(null)
        private set

    init {
        LauncherAppLog.init(appContext)
        state = state.copy(
            readGrants = readGrants(),
            historyCollection = history.collectionEnabled,
            draft = defaultEndpoint(HarnessDialect.OPENAI_CHAT),
        )
        scope.launch {
            repository.refreshEndpoints()
            repository.prune()
            val endpoints = repository.endpoints.value
            val selected = preferences.getString("endpoint_id", null)
                ?.let { id -> endpoints.firstOrNull { it.id == id } }
                ?: endpoints.firstOrNull()
            state = state.copy(endpoints = endpoints, draft = selected ?: state.draft)
            LauncherAppLog.i("Harness", "ready endpoints=${endpoints.size} logGrants=${readGrants().filterValues { it }.keys.joinToString(",")}")
            refreshConversations()
            preferences.getString("conversation_id", null)?.let { openConversation(it, navigate = false) }
        }
        scope.launch {
            repository.endpoints.collect { endpoints ->
                val current = state.draft
                val selected = current?.id?.let { id -> endpoints.firstOrNull { it.id == id } }
                state = state.copy(endpoints = endpoints, draft = selected ?: current ?: endpoints.firstOrNull())
            }
        }
    }

    fun userAgent(): String {
        val info = appContext.packageManager.getPackageInfo(appContext.packageName, 0)
        val label = appContext.packageManager.getApplicationLabel(info.applicationInfo ?: appContext.applicationInfo).toString()
        return RequestPolicy.userAgent(info.versionName, label)
    }

    fun enterMine(focusTag: String? = "mine:harness") {
        if (model.restrictedMode == "kids") return
        editor = null
        model.switchPage(HarnessPages.MINE)
        model.localNetworkRequester?.invoke()
        model.startOrganizerService()
        model.focusLater(focusTag)
    }

    fun openChat(agent: HarnessAgent? = state.selectedAgent, prompt: String = "") {
        if (model.restrictedMode == "kids") return
        editor = null
        state = state.copy(selectedAgent = agent, prompt = prompt)
        model.switchPage(HarnessPages.CHAT)
        model.startOrganizerService()
        model.focusLater(if (state.endpoints.isEmpty()) "harness:add_endpoint" else "harness:input")
    }

    fun openSessions() = openSubpage(HarnessPages.SESSIONS, "sessions:back")
    fun openEndpoints() = openSubpage(HarnessPages.ENDPOINTS, "endpoint:dialect")
    fun openPrivacy() = openSubpage(HarnessPages.PRIVACY, "privacy:history_collection")

    private fun openSubpage(page: String, focus: String) {
        editor = null
        model.switchPage(page)
        model.startOrganizerService()
        if (page == HarnessPages.SESSIONS) scope.launch { refreshConversations() }
        model.focusLater(focus)
    }

    fun backFromEndpoints() = enterMine("mine:endpoints")
    fun backFromSessions() = enterMine("mine:sessions")
    fun backFromPrivacy() = enterMine("mine:privacy")

    fun handleBack(): Boolean {
        editor?.let {
            editor = null
            restoreFocus()
            return true
        }
        return when (model.page) {
            HarnessPages.ENDPOINTS -> { backFromEndpoints(); true }
            HarnessPages.SESSIONS -> { backFromSessions(); true }
            HarnessPages.PRIVACY -> { backFromPrivacy(); true }
            HarnessPages.CHAT -> { enterMine("mine:harness"); true }
            HarnessPages.MINE -> {
                model.switchPage("home")
                model.focus.request("nav:mine")
                true
            }
            else -> false
        }
    }

    fun selectAgent(agent: HarnessAgent?) {
        state = state.copy(selectedAgent = agent)
    }

    fun newConversation(agent: HarnessAgent? = state.selectedAgent) {
        runObservation?.cancel()
        state = state.copy(run = null, selectedAgent = agent, prompt = "")
        preferences.edit().remove("conversation_id").remove("run_id").apply()
        openChat(agent)
    }

    suspend fun selectConversation(id: String): HarnessRunSnapshot? {
        val conversation = repository.conversation(id) ?: return null
        preferences.edit().putString("conversation_id", id).apply()
        val live = engine.runs.values.filter { it.snapshot.value.conversationId == id }
            .maxByOrNull { it.events.value.firstOrNull()?.createdAtMillis ?: 0L }
        val snapshot = if (live != null) {
            observeRun(live)
            live.snapshot.value
        } else {
            conversationSnapshot(id) ?: return null
        }
        state = state.copy(run = snapshot, selectedAgent = HarnessAgent.fromId(conversation.agent))
        return snapshot
    }

    fun openConversation(id: String, navigate: Boolean = true) {
        scope.launch {
            val conversation = repository.conversation(id) ?: return@launch
            runObservation?.cancel()
            preferences.edit().putString("conversation_id", id).apply()
            val run = engine.runs.values.filter { it.snapshot.value.conversationId == id }
                .maxByOrNull { it.snapshot.value.runId }
            if (run != null) observeRun(run) else {
                val messages = repository.messages(id).map {
                    HarnessUiMessage("stored-${it.conversationId}-${it.position}", it.role, it.text)
                }
                state = state.copy(
                    selectedAgent = HarnessAgent.fromId(conversation.agent),
                    run = HarnessRunSnapshot("stored-$id", id, RunPhase.IDLE,
                        HarnessAgent.fromId(conversation.agent), messages),
                )
            }
            if (navigate) openChat(HarnessAgent.fromId(conversation.agent))
        }
    }

    suspend fun refreshConversations() {
        val conversations = repository.conversations()
        state = state.copy(conversations = conversations)
    }

    fun deleteConversation(id: String) {
        scope.launch {
            engine.runs.values.filter { it.snapshot.value.conversationId == id }.forEach { it.cancel() }
            repository.deleteConversation(id)
            if (preferences.getString("conversation_id", null) == id) {
                preferences.edit().remove("conversation_id").remove("run_id").apply()
                state = state.copy(run = null)
            }
            refreshConversations()
        }
    }

    fun editPrompt() {
        showEditor(
            title = appContext.getString(R.string.harness_input),
            initialValue = state.prompt,
            submitLabel = appContext.getString(R.string.harness_send),
        ) { text ->
            state = state.copy(prompt = text)
            if (text.isNotBlank()) send(text)
        }
    }

    fun sendCurrent() {
        if (state.running) stopCurrent() else send(state.prompt)
    }

    fun send(text: String, conversationId: String? = null, agent: HarnessAgent? = state.selectedAgent) {
        if (text.isBlank() || text.length > 32 * 1024) return
        if (currentEndpoint() == null) {
            openEndpoints()
            return
        }
        endpointTestJob?.cancel()
        scope.launch {
            try {
                startRun(text, conversationId, agent)
            } catch (error: Exception) {
                val message = error.message ?: "RUN_FAILED"
                state = state.copy(run = state.run?.copy(phase = RunPhase.FAILED, errorCode = "RUN_FAILED", errorMessage = message))
            }
        }
    }

    suspend fun startRun(
        text: String,
        conversationId: String? = null,
        agent: HarnessAgent? = state.selectedAgent,
        endpointId: String? = null,
    ): HarnessRun {
        require(text.isNotBlank()) { "EMPTY_PROMPT" }
        require(text.length <= 32 * 1024) { "PROMPT_TOO_LARGE" }
        val existing = conversationId?.let { repository.conversation(it) }
            ?: state.run?.conversationId?.let { repository.conversation(it) }
        val endpoint = endpointId?.let { repository.endpoint(it) }
            ?: existing?.let { conversation -> repository.endpoint(conversation.endpointId) }
            ?: currentEndpoint()
            ?: throw IllegalArgumentException("ENDPOINT_REQUIRED")
        val conversation = existing ?: repository.createConversation(endpoint, agent ?: HarnessAgent.GENERAL, title(text))
        val active = engine.runs.values.firstOrNull {
            it.snapshot.value.conversationId == conversation.id && it.snapshot.value.phase in ACTIVE_PHASES
        }
        if (active != null) throw IllegalStateException("RUN_ALREADY_ACTIVE")
        preferences.edit().putString("conversation_id", conversation.id).apply()
        LauncherAppLog.i("Harness", "run.start agent=${agent?.id ?: "auto"} model=${endpoint.model} dialect=${endpoint.dialect.id} conversation=${conversation.id.take(8)}")
        val run = engine.start(endpoint, conversation.id, text, agent, turns(conversation.id))
        preferences.edit().putString("run_id", run.runId).apply()
        state = state.copy(prompt = "", selectedAgent = agent)
        observeRun(run)
        refreshConversations()
        return run
    }

    fun stopCurrent() {
        state.run?.runId?.let(engine::cancel)
    }

    fun stop(runId: String) = engine.cancel(runId)

    fun decide(callId: String, allow: Boolean, remember: Boolean, runId: String? = null) {
        val id = runId ?: state.run?.runId ?: return
        LauncherAppLog.i("Harness", "tool.decision allow=$allow remember=$remember call=${callId.take(24)}")
        engine.decide(id, callId, allow, remember)
        state = state.copy(readGrants = readGrants())
    }

    private fun observeRun(run: HarnessRun) {
        runObservation?.cancel()
        state = state.copy(run = run.snapshot.value)
        runObservation = scope.launch {
            var lastPhase: RunPhase? = null
            var lastTools = 0
            run.snapshot.collect { snapshot ->
                state = state.copy(run = snapshot, readGrants = readGrants())
                if (snapshot.phase != lastPhase) {
                    lastPhase = snapshot.phase
                    if (snapshot.phase in TERMINAL_PHASES) {
                        LauncherAppLog.i("Harness", "run.${snapshot.phase.name.lowercase()} agent=${snapshot.agent.id} code=${snapshot.errorCode.orEmpty()} message=${snapshot.errorMessage.orEmpty().take(160)}")
                    } else if (snapshot.phase == RunPhase.AWAITING_TOOL_APPROVAL) {
                        LauncherAppLog.i("Harness", "tool.approval tool=${snapshot.pending?.toolName ?: ""} target=${snapshot.pending?.target.orEmpty().take(80)}")
                    }
                }
                if (snapshot.tools.size != lastTools) {
                    val latest = snapshot.tools.lastOrNull()
                    lastTools = snapshot.tools.size
                    if (latest != null && latest.state in setOf("completed", "failed", "denied")) {
                        LauncherAppLog.i("Harness", "tool.${latest.state} name=${latest.name}")
                    }
                }
                if (snapshot.phase in TERMINAL_PHASES) refreshConversations()
            }
        }
    }

    fun runSnapshot(runId: String): HarnessRunSnapshot? = engine.runs[runId]?.snapshot?.value

    suspend fun conversationSnapshot(id: String): HarnessRunSnapshot? {
        val conversation = repository.conversation(id) ?: return null
        val active = engine.runs.values.filter { it.snapshot.value.conversationId == id }
            .maxByOrNull { it.events.value.firstOrNull()?.createdAtMillis ?: 0L }
        if (active != null) return active.snapshot.value
        return HarnessRunSnapshot(
            runId = "stored-$id",
            conversationId = id,
            phase = RunPhase.IDLE,
            agent = HarnessAgent.fromId(conversation.agent),
            messages = repository.messages(id).map {
                HarnessUiMessage("stored-${it.conversationId}-${it.position}", it.role, it.text)
            },
        )
    }

    fun activeConversationId(): String? = preferences.getString("conversation_id", null)
    fun activeRunId(): String? = preferences.getString("run_id", null)
    fun liveRun(runId: String): HarnessRun? = engine.runs[runId]

    fun currentEndpoint(): EndpointProfile? {
        val id = state.run?.conversationId?.let { conversationId ->
            state.conversations.firstOrNull { it.id == conversationId }?.endpointId
        }
        return state.endpoints.firstOrNull { it.id == id }
            ?: state.endpoints.firstOrNull { it.id == state.draft?.id }
            ?: state.endpoints.firstOrNull()
    }

    private suspend fun turns(conversationId: String): List<HarnessTurn> = repository.messages(conversationId).mapNotNull { message ->
        when (message.role) {
            "user" -> HarnessTurn.User(message.text)
            "assistant" -> HarnessTurn.Assistant(message.text, neutralCalls(message.nativeJson), message.nativeJson)
            "tool" -> {
                val native = message.nativeJson?.let { runCatching { JObject(it) }.getOrNull() } ?: JObject()
                HarnessTurn.ToolResult(native.optString("callId"), native.optString("name"), message.text)
            }
            else -> null
        }
    }

    private fun neutralCalls(native: String?): List<PendingToolCall> {
        val calls = native?.let { runCatching { JObject(it).optJSONArray("calls") }.getOrNull() } ?: return emptyList()
        return buildList {
            for (index in 0 until calls.length) {
                val call = calls.optJSONObject(index) ?: continue
                add(PendingToolCall(call.optString("callId"), call.optString("name"), call.optInt("index", index),
                    call.optString("arguments", "{}"), call.opt("itemId")?.toString()))
            }
        }
    }

    fun selectEndpoint(id: String) {
        val endpoint = state.endpoints.firstOrNull { it.id == id } ?: return
        secretDraft = ""
        preferences.edit().putString("endpoint_id", id).apply()
        state = state.copy(draft = endpoint, secretEdited = false, endpointStatus = "")
    }

    fun addEndpoint() {
        secretDraft = ""
        state = state.copy(draft = defaultEndpoint(state.draft?.dialect ?: HarnessDialect.OPENAI_CHAT),
            secretEdited = false, endpointStatus = "")
        model.focus.request("endpoint:dialect")
    }

    fun cycleDialect() {
        val current = state.draft ?: return
        val values = HarnessDialect.entries
        val dialect = values[(values.indexOf(current.dialect) + 1) % values.size]
        secretDraft = ""
        state = state.copy(draft = defaultEndpoint(dialect).copy(
            id = current.id,
            name = current.name,
            model = current.model,
            hasSecret = current.hasSecret,
        ), secretEdited = false, endpointStatus = "")
    }

    fun cycleReasoning() {
        val current = state.draft ?: return
        val values = ReasoningLevel.entries
        state = state.copy(draft = current.copy(reasoning = values[(values.indexOf(current.reasoning) + 1) % values.size]))
    }

    fun cycleMapping() {
        val current = state.draft ?: return
        val values = mappings(current.dialect)
        val next = values[(values.indexOf(current.reasoningMapping).takeIf { it >= 0 }?.plus(1) ?: 0) % values.size]
        state = state.copy(draft = current.copy(reasoningMapping = next))
    }

    fun editEndpointField(field: String, value: String) {
        val current = state.draft ?: return
        if (field == "secret") {
            showEditor(appContext.getString(R.string.harness_api_key), "", secret = true,
                appContext.getString(R.string.harness_save_endpoint)) { secret ->
                secretDraft = secret
                state = state.copy(secretEdited = secret.isNotEmpty())
                restoreFocus("endpoint:key")
            }
            return
        }
        val labels = mapOf(
            "name" to R.string.harness_name_field,
            "model" to R.string.harness_model,
            "baseUrl" to R.string.harness_base_url,
            "azureDeployment" to R.string.harness_deployment,
            "azureApiVersion" to R.string.harness_api_version,
            "secretHeaderName" to R.string.harness_secret_header,
            "reasoningMapping" to R.string.harness_reasoning_mapping,
        )
        val label = labels[field] ?: return
        showEditor(appContext.getString(label), value, secret = false,
            appContext.getString(R.string.harness_save_endpoint)) { edited ->
            val draft = state.draft ?: return@showEditor
            state = state.copy(draft = when (field) {
                "name" -> draft.copy(name = edited)
                "model" -> draft.copy(model = edited)
                "baseUrl" -> draft.copy(baseUrl = edited)
                "azureDeployment" -> draft.copy(azureDeployment = edited)
                "azureApiVersion" -> draft.copy(azureApiVersion = edited)
                "secretHeaderName" -> draft.copy(secretHeaderName = edited)
                "reasoningMapping" -> draft.copy(reasoningMapping = edited)
                else -> draft
            })
            restoreFocus("endpoint:${if (field == "baseUrl") "url" else field}")
        }
    }

    fun saveEndpoint() {
        val draft = state.draft ?: return
        scope.launch {
            try {
                val saved = withContext(Dispatchers.IO) { repository.saveEndpoint(draft, secretDraft.takeIf { state.secretEdited }) }
                secretDraft = ""
                preferences.edit().putString("endpoint_id", saved.id).apply()
                LauncherAppLog.i("Harness", "endpoint.save model=${saved.model} dialect=${saved.dialect.id} hasSecret=${saved.hasSecret}")
                state = state.copy(draft = saved, secretEdited = false, endpointStatus = "")
                restoreFocus("endpoint:save")
            } catch (error: Exception) {
                state = state.copy(endpointStatus = error.message ?: "SAVE_FAILED")
            }
        }
    }

    suspend fun saveRemoteEndpoint(draft: EndpointProfile, secret: String?): EndpointProfile {
        val saved = repository.saveEndpoint(draft, secret?.takeIf { it.isNotBlank() })
        state = state.copy(draft = saved)
        preferences.edit().putString("endpoint_id", saved.id).apply()
        return saved
    }

    fun deleteEndpoint() {
        val id = state.draft?.id ?: return
        scope.launch {
            withContext(Dispatchers.IO) { repository.deleteEndpoint(id) }
            engine.runs.values.filter { it.snapshot.value.conversationId == id }.forEach { it.cancel() }
            secretDraft = ""
            val next = repository.endpoints.value.firstOrNull()
            state = state.copy(draft = next ?: defaultEndpoint(HarnessDialect.OPENAI_CHAT), secretEdited = false, endpointStatus = "")
            model.focus.request(if (next == null) "endpoint:dialect" else "endpoint:select_${next.id}")
        }
    }

    suspend fun deleteRemoteEndpoint(id: String) {
        repository.deleteEndpoint(id)
        if (state.draft?.id == id) state = state.copy(draft = repository.endpoints.value.firstOrNull())
    }

    fun testEndpoint() {
        val draft = state.draft ?: return
        if (endpointTestJob?.isActive == true) return
        val secret = secretDraft.takeIf { state.secretEdited }
            ?: draft.id.takeIf { it.isNotBlank() }?.let { runCatching { repository.secret(it) }.getOrNull() }
        state = state.copy(endpointStatus = appContext.getString(R.string.harness_testing))
        endpointTestJob = scope.launch {
            state = state.copy(endpointStatus = requestTest(draft.copy(reasoning = ReasoningLevel.DEFAULT, hasSecret = secret != null), secret))
        }
    }

    suspend fun testEndpoint(id: String): String = withContext(Dispatchers.IO) {
        val endpoint = repository.endpoint(id) ?: return@withContext "ENDPOINT_NOT_SAVED"
        requestTest(endpoint.copy(reasoning = ReasoningLevel.DEFAULT), repository.secret(id))
    }

    private suspend fun requestTest(endpoint: EndpointProfile, secret: String?): String = withContext(Dispatchers.IO) {
        try {
            val request = com.github.mytv.data.harness.ProviderRequestFactory.build(
                endpoint.copy(reasoning = ReasoningLevel.DEFAULT), secret,
                listOf(HarnessTurn.User("Reply with exactly OK.")), emptyList(), "Connection test", userAgent(),
            )
            withTimeout(45_000L) {
                transport.stream(request, endpoint.dialect, setOfNotNull(secret)) { }
            }
            LauncherAppLog.i("Harness", "endpoint.test ok model=${endpoint.model} dialect=${endpoint.dialect.id}")
            appContext.getString(R.string.harness_connected)
        } catch (error: Exception) {
            val message = error.message ?: error.javaClass.simpleName
            val clean = if (!secret.isNullOrBlank()) message.replace(secret, "[redacted]") else message
            LauncherAppLog.w("Harness", "endpoint.test failed model=${endpoint.model} dialect=${endpoint.dialect.id} error=${clean.take(200)}")
            clean
        }.take(500)
    }

    fun toggleHistoryCollection() {
        history.setCollectionEnabled(!history.collectionEnabled)
        state = state.copy(historyCollection = history.collectionEnabled)
    }

    fun toggleReadGrant(category: String) {
        if (category !in READ_CATEGORIES) return
        tools.grantRead(category, !tools.readGranted(category))
        state = state.copy(readGrants = readGrants())
    }

    fun setReadGrant(category: String, granted: Boolean) {
        if (category !in READ_CATEGORIES) return
        tools.grantRead(category, granted)
        state = state.copy(readGrants = readGrants())
    }

    fun clearHistory() {
        scope.launch { history.clear() }
    }

    internal fun readGrants(): Map<String, Boolean> = READ_CATEGORIES.associateWith { tools.readGranted(it) }

    internal fun preferenceBoolean(key: String): Boolean = preferences.getBoolean(key, false)
    internal fun setPreferenceBoolean(key: String, value: Boolean) = preferences.edit().putBoolean(key, value).apply()

    fun showEditor(title: String, initialValue: String, secret: Boolean = false, submitLabel: String = "", onSubmit: (String) -> Unit) {
        editor = HarnessEditorState(title, initialValue, secret, submitLabel, onSubmit)
    }

    fun submitEditor(target: HarnessEditorState, value: String) {
        if (editor === target) editor = null
        target.onSubmit(value)
    }

    fun dismissEditor() {
        editor = null
        restoreFocus()
    }

    private fun restoreFocus(tag: String? = null) {
        model.focusLater(tag ?: when (model.page) {
            HarnessPages.CHAT -> "harness:input"
            HarnessPages.ENDPOINTS -> "endpoint:save"
            else -> "mine:harness"
        })
    }

    private fun defaultEndpoint(dialect: HarnessDialect): EndpointProfile = EndpointProfile(
        id = "",
        name = when (dialect) {
            HarnessDialect.OPENAI_CHAT, HarnessDialect.OPENAI_RESPONSES -> "OpenAI"
            HarnessDialect.AZURE_OPENAI -> "Azure OpenAI"
            HarnessDialect.ANTHROPIC_MESSAGES -> "Anthropic"
            HarnessDialect.GEMINI_GENERATE_CONTENT -> "Gemini"
            HarnessDialect.OLLAMA_CHAT -> "Ollama"
        },
        dialect = dialect,
        baseUrl = when (dialect) {
            HarnessDialect.OPENAI_CHAT, HarnessDialect.OPENAI_RESPONSES -> "https://api.openai.com/v1"
            HarnessDialect.AZURE_OPENAI -> "https://"
            HarnessDialect.ANTHROPIC_MESSAGES -> "https://api.anthropic.com/v1"
            HarnessDialect.GEMINI_GENERATE_CONTENT -> "https://generativelanguage.googleapis.com"
            HarnessDialect.OLLAMA_CHAT -> "http://127.0.0.1:11434"
        },
        model = "",
        reasoningMapping = mappings(dialect).first(),
    )

    private fun mappings(dialect: HarnessDialect): List<String> = when (dialect) {
        HarnessDialect.OPENAI_CHAT, HarnessDialect.OPENAI_RESPONSES, HarnessDialect.AZURE_OPENAI ->
            listOf("auto", "openai-effort", "openai-effort-max")
        HarnessDialect.ANTHROPIC_MESSAGES -> listOf("auto", "anthropic-adaptive", "anthropic-budget")
        HarnessDialect.GEMINI_GENERATE_CONTENT -> listOf("auto", "gemini-level", "gemini-budget")
        HarnessDialect.OLLAMA_CHAT -> listOf("auto", "ollama-boolean", "ollama-level")
    }

    private fun title(text: String): String = text.lineSequence().firstOrNull().orEmpty().take(60)

    companion object {
        val READ_CATEGORIES = setOf("history", "playback", "apps", "media", "logs")
        private val ACTIVE_PHASES = setOf(RunPhase.ROUTING, RunPhase.STREAMING, RunPhase.AWAITING_TOOL_APPROVAL, RunPhase.EXECUTING_TOOLS)
        private val TERMINAL_PHASES = setOf(RunPhase.COMPLETED, RunPhase.FAILED, RunPhase.CANCELLED, RunPhase.BUDGET_EXHAUSTED)
    }
}

class HarnessEditorState(
    val title: String,
    val initialValue: String,
    val secret: Boolean,
    val submitLabel: String,
    val onSubmit: (String) -> Unit,
)

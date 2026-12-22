package com.github.mytv.feature.harness

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.mytv.core.harness.EndpointProfile
import com.github.mytv.core.harness.HarnessDialect

@Composable
fun HarnessEndpointScreen(
    state: HarnessViewState,
    onSelect: (String) -> Unit,
    onAdd: () -> Unit,
    onEditField: (String, String) -> Unit,
    onCycleDialect: () -> Unit,
    onCycleReasoning: () -> Unit,
    onCycleMapping: () -> Unit,
    onSave: () -> Unit,
    onTest: () -> Unit,
    onDelete: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier.fillMaxSize().background(HarnessBackground).padding(24.dp)) {
        Column(modifier = Modifier.width(270.dp).fillMaxHeight().padding(end = 18.dp)) {
            HarnessButton("endpoint:back", stringResource(R.string.harness_back), onBack, primary = false)
            Text(stringResource(R.string.harness_endpoints), color = HarnessInk, fontSize = 22.sp,
                modifier = Modifier.padding(top = 18.dp, bottom = 12.dp))
            state.endpoints.forEach { endpoint ->
                HarnessValueRow("endpoint:select_${endpoint.id}", endpoint.name, endpoint.model, { onSelect(endpoint.id) },
                    modifier = Modifier.padding(bottom = 7.dp))
            }
            HarnessButton("endpoint:add", stringResource(R.string.harness_add_endpoint), onAdd, primary = false)
        }
        val draft = state.draft
        if (draft != null) {
            Column(modifier = Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp)) {
                HarnessValueRow("endpoint:dialect", stringResource(R.string.harness_dialect), harnessDialectLabel(draft.dialect), onCycleDialect)
                HarnessValueRow("endpoint:name", stringResource(R.string.harness_name_field), draft.name, { onEditField("name", draft.name) })
                HarnessValueRow("endpoint:model", stringResource(R.string.harness_model), draft.model, { onEditField("model", draft.model) })
                HarnessValueRow("endpoint:url", stringResource(R.string.harness_base_url), draft.baseUrl, { onEditField("baseUrl", draft.baseUrl) })
                HarnessValueRow("endpoint:key", stringResource(R.string.harness_api_key),
                    if (draft.hasSecret || state.secretEdited) stringResource(R.string.harness_secret_value) else "", { onEditField("secret", "") })
                if (draft.dialect == HarnessDialect.AZURE_OPENAI) {
                    HarnessValueRow("endpoint:deployment", stringResource(R.string.harness_deployment), draft.azureDeployment,
                        { onEditField("azureDeployment", draft.azureDeployment) })
                    HarnessValueRow("endpoint:api_version", stringResource(R.string.harness_api_version), draft.azureApiVersion,
                        { onEditField("azureApiVersion", draft.azureApiVersion) })
                }
                HarnessValueRow("endpoint:reasoning", stringResource(R.string.harness_reasoning), harnessReasoningLabel(draft.reasoning), onCycleReasoning)
                HarnessValueRow("endpoint:mapping", stringResource(R.string.harness_reasoning_mapping), draft.reasoningMapping, onCycleMapping)
                HarnessValueRow("endpoint:secret_header", stringResource(R.string.harness_secret_header), draft.secretHeaderName,
                    { onEditField("secretHeaderName", draft.secretHeaderName) })
                Row(modifier = Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 13.dp)) {
                    Text(stringResource(R.string.harness_streaming), color = HarnessMuted, fontSize = 12.sp)
                    Spacer(Modifier.weight(1f))
                    Text(stringResource(R.string.harness_enabled), color = HarnessInk, fontSize = 13.sp)
                }
                if (state.endpointStatus.isNotEmpty()) Text(state.endpointStatus, color = HarnessMuted, fontSize = 12.sp)
                Row(modifier = Modifier.padding(top = 8.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HarnessButton("endpoint:test", stringResource(R.string.harness_test_connection), onTest)
                    HarnessButton("endpoint:save", stringResource(R.string.harness_save_endpoint), onSave, primary = false)
                    if (state.endpoints.any { it.id == draft.id }) {
                        HarnessButton("endpoint:delete", stringResource(R.string.harness_delete_endpoint), onDelete, primary = false)
                    }
                }
            }
        }
    }
}

@Composable
fun HarnessSessionsScreen(
    state: HarnessViewState,
    onOpen: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxSize().background(HarnessBackground).padding(28.dp)) {
        HarnessButton("sessions:back", stringResource(R.string.harness_back), onBack, primary = false)
        Text(stringResource(R.string.harness_sessions), color = HarnessInk, fontSize = 26.sp, modifier = Modifier.padding(top = 16.dp, bottom = 14.dp))
        if (state.conversations.isEmpty()) {
            Text(stringResource(R.string.harness_empty_sessions), color = HarnessMuted, fontSize = 15.sp)
        } else {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                state.conversations.forEach { conversation ->
                    HarnessValueRow("session:${conversation.id}", conversation.title, conversation.model, { onOpen(conversation.id) })
                }
            }
        }
    }
}

@Composable
fun HarnessPrivacyScreen(
    state: HarnessViewState,
    onHistoryCollection: () -> Unit,
    onReadGrant: (String) -> Unit,
    onClearHistory: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxSize().background(HarnessBackground).verticalScroll(rememberScrollState()).padding(30.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        HarnessButton("privacy:back", stringResource(R.string.harness_back), onBack, primary = false)
        Text(stringResource(R.string.harness_privacy), color = HarnessInk, fontSize = 26.sp, modifier = Modifier.padding(bottom = 10.dp))
        PrivacyRow("privacy:history_collection", stringResource(R.string.harness_history_collection), state.historyCollection, onHistoryCollection)
        PrivacyRow("privacy:history", stringResource(R.string.harness_history_read), state.readGrants["history"] == true) { onReadGrant("history") }
        PrivacyRow("privacy:playback", stringResource(R.string.harness_playback_read), state.readGrants["playback"] == true) { onReadGrant("playback") }
        PrivacyRow("privacy:apps", stringResource(R.string.harness_apps_read), state.readGrants["apps"] == true) { onReadGrant("apps") }
        PrivacyRow("privacy:media", stringResource(R.string.harness_media_read), state.readGrants["media"] == true) { onReadGrant("media") }
        PrivacyRow("privacy:logs", stringResource(R.string.harness_logs_read), state.readGrants["logs"] == true) { onReadGrant("logs") }
        HarnessButton("privacy:clear_history", stringResource(R.string.harness_clear_history), onClearHistory, primary = false)
    }
}

@Composable
private fun PrivacyRow(tag: String, label: String, enabled: Boolean, onClick: () -> Unit) {
    HarnessValueRow(tag, label, stringResource(if (enabled) com.github.mytv.core.designsystem.R.string.settings_on else com.github.mytv.core.designsystem.R.string.settings_off), onClick)
}

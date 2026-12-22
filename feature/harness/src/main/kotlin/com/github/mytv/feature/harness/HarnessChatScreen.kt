package com.github.mytv.feature.harness

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.mytv.core.designsystem.launcherFocusRing
import com.github.mytv.core.harness.HarnessAgent
import com.github.mytv.core.harness.RunPhase
import com.github.mytv.core.harness.ToolPermission
import com.github.mytv.core.tvfocus.TvFocusable
import com.github.mytv.data.harness.HarnessToolUi
import com.github.mytv.data.harness.HarnessUiMessage
import com.github.mytv.data.harness.ToolPreview
import com.github.mytv.core.designsystem.R as DsR

@Composable
fun HarnessChatScreen(
    state: HarnessViewState,
    onAgent: (HarnessAgent?) -> Unit,
    onNew: () -> Unit,
    onInput: () -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onDecision: (String, Boolean, Boolean) -> Unit,
    onEndpoints: () -> Unit,
    onSessions: () -> Unit,
    onPrivacy: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier.fillMaxSize().background(HarnessBackground)) {
        Column(modifier = Modifier.width(238.dp).fillMaxHeight().background(HarnessPanel).verticalScroll(rememberScrollState()).padding(14.dp)) {
            Text(stringResource(R.string.harness_name), color = HarnessInk, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 8.dp, top = 4.dp, bottom = 18.dp))
            HarnessButton("harness:new", stringResource(R.string.harness_new_chat), onNew, modifier = Modifier.fillMaxWidth())
            Text(stringResource(R.string.harness_agents), color = HarnessMuted, fontSize = 11.sp, modifier = Modifier.padding(start = 10.dp, top = 18.dp, bottom = 5.dp))
            AgentButton("harness:agent_auto", harnessAgentLabel(null), state.selectedAgent == null) { onAgent(null) }
            HarnessAgent.entries.forEach { agent ->
                AgentButton("harness:agent_${agent.id}", harnessAgentLabel(agent), state.selectedAgent == agent) { onAgent(agent) }
            }
            Spacer(Modifier.height(18.dp))
            AgentButton("harness:sessions", stringResource(R.string.harness_sessions), false, onSessions)
            AgentButton("harness:endpoints", stringResource(R.string.harness_endpoints), false, onEndpoints)
            AgentButton("harness:privacy", stringResource(R.string.harness_privacy), false, onPrivacy)
        }
        Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
            Row(
                modifier = Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 26.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(harnessAgentLabel(state.selectedAgent ?: state.run?.agent ?: HarnessAgent.GENERAL), color = HarnessInk,
                    fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(12.dp))
                Text(harnessAgentLabel(state.selectedAgent), color = HarnessMuted, fontSize = 11.sp)
                Spacer(Modifier.weight(1f))
                Text(state.endpoints.firstOrNull { it.id == state.draft?.id }?.model ?: state.draft?.model.orEmpty(),
                    color = HarnessMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (state.endpoints.isEmpty()) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    HarnessButton("harness:add_endpoint", stringResource(R.string.harness_add_endpoint), onEndpoints)
                }
            } else {
                val chatListState = rememberLazyListState()
                val messages = state.run?.messages?.filter { it.role == "user" || it.text.isNotEmpty() || it.reasoning.isNotEmpty() }.orEmpty()
                val tools = state.run?.tools.orEmpty()
                val pending = state.run?.pending
                val errorMessage = state.run?.errorMessage
                val itemCount = messages.size + tools.size + (if (pending != null) 1 else 0) + (if (errorMessage != null) 1 else 0)
                LaunchedEffect(itemCount, messages.lastOrNull()?.let { it.text.length to it.reasoning.length }) {
                    if (itemCount > 0) chatListState.scrollToItem(itemCount - 1)
                }
                LazyColumn(
                    state = chatListState,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 26.dp, top = 8.dp, end = 26.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(messages, key = { it.id }) { message -> MessageBubble(message) }
                    items(tools, key = { it.callId }) { tool -> ToolCard(tool) }
                    pending?.let { approval ->
                        item(key = "approval-${approval.callId}") { ApprovalCard(approval, onDecision) }
                    }
                    errorMessage?.let { error ->
                        item(key = "error") { Text(error, color = androidx.compose.ui.graphics.Color(0xFFF2B8B5), fontSize = 13.sp) }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().height(70.dp).padding(start = 24.dp, end = 24.dp, bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TvFocusable(tag = "harness:input", scaleOnFocus = 1.01f, shape = RoundedCornerShape(22.dp), onClick = onInput, modifier = Modifier.weight(1f)) { focused ->
                        Box(
                            modifier = Modifier.fillMaxWidth().height(46.dp).launcherFocusRing(focused, RoundedCornerShape(22.dp))
                                .clip(RoundedCornerShape(22.dp)).background(if (focused) HarnessLight else HarnessField).padding(horizontal = 16.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            Text(
                                state.prompt.ifEmpty { stringResource(R.string.harness_input) },
                                color = if (focused) HarnessLightInk else if (state.prompt.isEmpty()) HarnessMuted else HarnessInk,
                                fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    HarnessButton(
                        "harness:send_stop",
                        stringResource(if (state.running) R.string.harness_stop else R.string.harness_send),
                        if (state.running) onStop else onSend,
                        primary = !state.running,
                    )
                }
            }
        }
    }
}

@Composable
private fun AgentButton(tag: String, label: String, selected: Boolean, onClick: () -> Unit) {
    TvFocusable(tag = tag, scaleOnFocus = 1.01f, shape = RoundedCornerShape(12.dp), onClick = onClick) { focused ->
        Box(
            modifier = Modifier.fillMaxWidth().height(40.dp).launcherFocusRing(focused, RoundedCornerShape(12.dp))
                .clip(RoundedCornerShape(12.dp))
                .background(if (focused) HarnessLight else if (selected) HarnessField else androidx.compose.ui.graphics.Color.Transparent)
                .padding(horizontal = 11.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(label, color = if (focused) HarnessLightInk else HarnessInk, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun MessageBubble(message: HarnessUiMessage) {
    val user = message.role == "user"
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = if (user) Arrangement.End else Arrangement.Start) {
        Column(
            modifier = Modifier.fillMaxWidth(0.84f).clip(RoundedCornerShape(18.dp))
                .background(if (user) androidx.compose.ui.graphics.Color(0xFF314260) else HarnessField).padding(12.dp),
        ) {
            if (message.text.isNotEmpty()) {
                if (user) {
                    Text(message.text, color = HarnessInk, fontSize = 14.sp, lineHeight = 21.sp)
                } else {
                    HarnessMarkdownView(message.text)
                }
            }
            if (message.reasoning.isNotEmpty()) {
                Text(stringResource(R.string.harness_reasoning_summary), color = HarnessMuted, fontSize = 11.sp,
                    modifier = Modifier.padding(top = if (message.text.isEmpty()) 0.dp else 8.dp))
                Text(message.reasoning, color = HarnessMuted, fontSize = 12.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun ToolCard(tool: HarnessToolUi) {
    val status = stringResource(
        when (tool.state) {
            "completed" -> R.string.harness_tool_completed
            "running" -> R.string.harness_tool_running
            "denied" -> R.string.harness_tool_denied
            "failed" -> R.string.harness_tool_failed
            else -> R.string.harness_tool_preparing
        },
    )
    Column(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(HarnessField).padding(11.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tool.name, color = HarnessInk, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.weight(1f))
            Text(status, color = HarnessMuted, fontSize = 11.sp)
        }
        tool.result?.let { result ->
            Text("${stringResource(R.string.harness_tool_result)}  $result", color = HarnessMuted, fontSize = 11.sp,
                maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 5.dp))
        }
    }
}

@Composable
private fun ApprovalCard(pending: ToolPreview, onDecision: (String, Boolean, Boolean) -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(HarnessField).padding(16.dp)) {
        Text(pending.toolName, color = HarnessInk, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Text("${stringResource(R.string.harness_action)}  ${pending.action}", color = HarnessMuted, fontSize = 12.sp,
            modifier = Modifier.padding(top = 8.dp))
        Text("${stringResource(R.string.harness_target)}  ${pending.target}", color = HarnessMuted, fontSize = 12.sp)
        pending.beforeJson?.let { Text("${stringResource(R.string.harness_current)}  $it", color = HarnessMuted, fontSize = 12.sp) }
        pending.afterJson?.let { Text("${stringResource(R.string.harness_after)}  $it", color = HarnessLight, fontSize = 12.sp) }
        Row(modifier = Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HarnessButton("harness:approve_once", stringResource(R.string.harness_allow_once), { onDecision(pending.callId, true, false) })
            if (pending.permission == ToolPermission.R1) {
                HarnessButton("harness:approve_session", stringResource(R.string.harness_allow_session), { onDecision(pending.callId, true, true) }, primary = false)
            }
            HarnessButton("harness:approve_cancel", stringResource(DsR.string.cancel), { onDecision(pending.callId, false, false) }, primary = false)
        }
    }
}

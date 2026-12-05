package com.github.mytv.feature.widgets

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.mytv.core.designsystem.Glyphs
import com.github.mytv.core.designsystem.LauncherGlyph
import com.github.mytv.core.designsystem.launcherFocusRing
import com.github.mytv.core.tvfocus.LocalTvFocus
import com.github.mytv.core.tvfocus.TvFocusable
import com.github.mytv.core.designsystem.R as DsR

private val PageInk = Color(0xFF0E0E10)
private val PanelColor = Color(0xFF1C1B20)
private val RowColor = Color(0xFF2A2830)
private val Muted = Color(0xFFB9B7BE)
private val Light = Color(0xFFE6F2FF)
private val Ink = Color(0xFF000005)
private val OkGreen = Color(0xFF7BD88F)

/**
 * 本机授权页（v4 §05，页面 `local_auth`）：左栏是标题、本次授予的项目与密钥指纹，
 * 右侧面板是三个步骤，每步只有状态和一个动作按钮；步骤随系统设置的变化自动前进。
 */
@Composable
fun LocalAuthPage(
    controller: LocalAuthController,
    onOther: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ui by controller.ui.collectAsState()
    val focus = LocalTvFocus.current
    val primary = when (ui.state) {
        "dev" -> "local_auth:dev"
        "adb" -> "local_auth:adb"
        "failed" -> if (ui.connectError) "local_auth:retry" else "local_auth:allow"
        "done" -> "local_auth:done"
        else -> null
    }
    LaunchedEffect(primary) {
        val target = primary ?: if (focus.current?.tag?.startsWith("local_auth:") == true) null else "local_auth:other"
        if (target != null) focus.request(target)
    }
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(PageInk)
            .pointerInput(Unit) { detectTapGestures { } }
            .testTag("local_auth"),
    ) {
        // 左栏：标题、授予项目、密钥指纹
        Column(
            modifier = Modifier
                .padding(start = 48.dp, top = 64.dp)
                .width(360.dp),
        ) {
            Text(
                text = stringResource(DsR.string.widget_authorize),
                color = Color.White,
                fontSize = 30.sp,
                fontWeight = FontWeight.Normal,
            )
            Column(
                modifier = Modifier.padding(top = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                GrantItem(stringResource(R.string.local_auth_grant_widgets), ui.state == "done")
                if (ui.grantTvListings) {
                    GrantItem(stringResource(R.string.local_auth_grant_tv), ui.state == "done")
                }
            }
            val fingerprint = ui.fingerprint
            if (fingerprint != null && ui.state != "done") {
                Text(
                    text = stringResource(R.string.local_auth_fingerprint, fingerprint),
                    color = Muted,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(top = 28.dp),
                )
            }
        }
        // 右侧面板：步骤、开关、动作
        Column(
            modifier = Modifier
                .padding(start = 440.dp, top = 56.dp)
                .width(472.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(PanelColor)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            StepRow(
                number = 1,
                title = stringResource(R.string.local_auth_step_dev),
                status = stringResource(if (ui.devEnabled) DsR.string.settings_on else DsR.string.settings_off),
                done = ui.devEnabled,
                subtitle = if (!ui.devEnabled) stringResource(R.string.local_auth_dev_hint) else null,
                action = if (!ui.devEnabled) {
                    StepAction("local_auth:dev", stringResource(R.string.local_auth_go), controller::openDeviceInfo)
                } else {
                    null
                },
            )
            StepRow(
                number = 2,
                title = stringResource(R.string.local_auth_step_adb),
                status = stringResource(if (ui.adbEnabled) DsR.string.settings_on else DsR.string.settings_off),
                done = ui.adbEnabled,
                action = if (ui.devEnabled && !ui.adbEnabled) {
                    StepAction("local_auth:adb", stringResource(R.string.local_auth_go), controller::openDevelopmentSettings)
                } else {
                    null
                },
            )
            val allowStatus = when (ui.state) {
                "waiting", "connecting" -> stringResource(R.string.local_auth_waiting)
                "granting", "done" -> stringResource(R.string.local_auth_granted)
                else -> null
            }
            StepRow(
                number = 3,
                title = stringResource(R.string.local_auth_step_allow),
                status = allowStatus,
                done = ui.state == "granting" || ui.state == "done",
                action = if (ui.state == "failed" && !ui.connectError) {
                    StepAction("local_auth:allow", stringResource(R.string.local_auth_retry), controller::retry)
                } else {
                    null
                },
            )
            if (ui.state == "failed" && ui.connectError) {
                ErrorRow(
                    text = stringResource(R.string.local_auth_port_error),
                    action = StepAction("local_auth:retry", stringResource(R.string.local_auth_retry), controller::retry),
                )
            }
            if (ui.adbWasEnabled == false) {
                SwitchRow(
                    tag = "local_auth:restore",
                    label = stringResource(R.string.local_auth_restore),
                    on = ui.restoreAdb,
                    enabled = ui.state != "done" && ui.state != "granting",
                    onClick = controller::toggleRestore,
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                if (ui.state == "done") {
                    PillButton("local_auth:done", stringResource(R.string.local_auth_done), onDone)
                } else {
                    PillButton("local_auth:other", stringResource(R.string.widget_auth_other), onOther)
                }
            }
        }
    }
}

private data class StepAction(val tag: String, val label: String, val onClick: () -> Unit)

@Composable
private fun GrantItem(label: String, granted: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(if (granted) OkGreen else Color.White.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            if (granted) LauncherGlyph(path = Glyphs.CHECK, color = Ink, size = 14.dp)
        }
        Spacer(Modifier.width(12.dp))
        Text(text = label, color = Color.White, fontSize = 16.sp)
    }
}

@Composable
private fun StepRow(
    number: Int,
    title: String,
    status: String?,
    done: Boolean,
    subtitle: String? = null,
    action: StepAction?,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(RowColor)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(if (done) OkGreen else Color.White.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            if (done) {
                LauncherGlyph(path = Glyphs.CHECK, color = Ink, size = 16.dp)
            } else {
                Text(text = number.toString(), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text = title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                if (status != null) {
                    Text(
                        text = status,
                        color = Muted,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(start = 10.dp),
                    )
                }
            }
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    color = Muted,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        if (action != null) {
            PillButton(action.tag, action.label, action.onClick)
        }
    }
}

@Composable
private fun ErrorRow(text: String, action: StepAction) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0xD95C2A22))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            color = Color.White,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        PillButton(action.tag, action.label, action.onClick)
    }
}

@Composable
private fun SwitchRow(tag: String, label: String, on: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    TvFocusable(
        tag = tag,
        enabled = enabled,
        scaleOnFocus = 1.02f,
        shape = shape,
        onClick = onClick,
    ) { focused ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .launcherFocusRing(focused, shape)
                .clip(shape)
                .background(if (focused) Color(0xFF3A3741) else RowColor)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text = label, color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .width(44.dp)
                    .height(24.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (on) Light else Color.White.copy(alpha = 0.2f))
                    .padding(3.dp),
                contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
                Box(
                    modifier = Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(if (on) Ink else Color.White),
                )
            }
        }
    }
}

@Composable
private fun PillButton(tag: String, label: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    TvFocusable(
        tag = tag,
        scaleOnFocus = 1.05f,
        shape = shape,
        onClick = onClick,
    ) { focused ->
        Box(
            modifier = Modifier
                .height(36.dp)
                .launcherFocusRing(focused, shape)
                .clip(shape)
                .background(if (focused) Light else Color.White.copy(alpha = 0.16f))
                .padding(horizontal = 18.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                color = if (focused) Ink else Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

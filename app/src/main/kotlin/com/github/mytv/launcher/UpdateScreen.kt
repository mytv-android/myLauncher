package com.github.mytv.launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.mytv.core.designsystem.LauncherCard
import com.github.mytv.core.designsystem.LauncherCardFocused
import com.github.mytv.core.designsystem.RowLeft
import com.github.mytv.core.designsystem.launcherFocusRing
import com.github.mytv.core.tvfocus.LocalTvFocus
import com.github.mytv.core.tvfocus.TvFocusable
import com.github.mytv.core.update.UpdateError
import com.github.mytv.core.update.UpdateInstallFailure
import com.github.mytv.core.update.UpdateInstallStage
import com.github.mytv.core.update.UpdateMirrorOption
import com.github.mytv.core.update.UpdateMirrors
import com.github.mytv.core.update.UpdateState

@Composable
fun UpdatePage(
    state: UpdateState,
    onInstall: () -> Unit,
    onSettings: () -> Unit,
    onPickMirror: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var mirrorsExpanded by rememberSaveable { mutableStateOf(false) }
    val focus = LocalTvFocus.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .testTag("settings"),
    ) {
        Column(modifier = Modifier.padding(start = RowLeft, top = 92.dp)) {
            Text(
                text = stringResource(R.string.update_title),
                color = Color.White,
                fontSize = 30.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Column(
                modifier = Modifier.padding(top = 26.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = updateStatusText(state),
                    color = Color(0xFFCAC4D0),
                    fontSize = 17.sp,
                )
                state.available?.let { manifest ->
                    Text(
                        text = stringResource(R.string.update_version, manifest.versionName),
                        color = Color.White,
                        fontSize = 20.sp,
                    )
                }
                if (state.available != null) {
                    UpdateButton(
                        tag = "update:install",
                        label = stringResource(
                            when {
                                state.installStage == UpdateInstallStage.INSTALLING -> R.string.update_installing
                                state.installStage == UpdateInstallStage.WAITING_FOR_CONFIRMATION ||
                                    state.installStage == UpdateInstallStage.WAITING_INSTALLER -> R.string.update_install
                                else -> R.string.update_download_install
                            },
                        ),
                        // 等待系统安装时仍可再次拉起安装器
                        enabled = !state.busy ||
                            state.installStage == UpdateInstallStage.WAITING_FOR_CONFIRMATION ||
                            state.installStage == UpdateInstallStage.WAITING_INSTALLER,
                        onClick = onInstall,
                    )
                }
                if (state.permissionRequired || state.installFailure == UpdateInstallFailure.UNKNOWN_SOURCES) {
                    UpdateButton(
                        tag = "update:settings",
                        label = stringResource(R.string.update_go_settings),
                        enabled = true,
                        onClick = onSettings,
                    )
                }
                UpdateButton(
                    tag = "update:mirror",
                    label = stringResource(R.string.update_mirror),
                    value = mirrorLabel(state),
                    enabled = !state.busy,
                    onClick = { mirrorsExpanded = !mirrorsExpanded },
                )
                if (mirrorsExpanded) {
                    for (option in state.mirrors) {
                        UpdateButton(
                            tag = "update:mirror:${option.id}",
                            label = mirrorOptionLabel(option),
                            enabled = true,
                            onClick = {
                                onPickMirror(option.id)
                                mirrorsExpanded = false
                                focus.request("update:mirror")
                            },
                        )
                    }
                }
                UpdateButton(
                    tag = "update:back",
                    label = stringResource(R.string.update_back),
                    enabled = true,
                    onClick = onBack,
                )
            }
        }
    }
}

@Composable
private fun UpdateButton(
    tag: String,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    value: String = "",
) {
    TvFocusable(
        tag = tag,
        enabled = enabled,
        scaleOnFocus = 1.02f,
        shape = RoundedCornerShape(14.dp),
        onClick = onClick,
    ) { focused ->
        Box(
            modifier = Modifier
                .width(520.dp)
                .height(56.dp)
                .launcherFocusRing(focused, RoundedCornerShape(14.dp))
                .clip(RoundedCornerShape(14.dp))
                .background(if (focused) LauncherCardFocused else LauncherCard)
                .padding(horizontal = 18.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(text = label, color = Color.White, fontSize = 17.sp)
                if (value.isNotEmpty()) {
                    Text(text = value, color = Color(0xFFCAC4D0), fontSize = 15.sp)
                }
            }
        }
    }
}

@Composable
private fun updateStatusText(state: UpdateState): String {
    val failure = state.installFailure
    val error = state.lastError
    val available = state.available
    return when {
        state.state == "checking" -> stringResource(R.string.update_title)
        state.state == "downloading" -> stringResource(
            R.string.update_downloading,
            state.progressPercent ?: 0,
        )
        failure != null -> stringResource(installFailureText(failure))
        error != null -> stringResource(updateErrorText(error))
        state.permissionRequired -> stringResource(R.string.update_unknown_sources)
        state.installStage == UpdateInstallStage.INSTALLING -> stringResource(R.string.update_installing)
        state.installStage == UpdateInstallStage.WAITING_FOR_CONFIRMATION ||
            state.installStage == UpdateInstallStage.WAITING_INSTALLER -> stringResource(R.string.update_waiting_install)
        state.upToDate -> stringResource(R.string.update_latest)
        available != null -> stringResource(
            R.string.update_new_version,
            available.versionName,
        )
        else -> stringResource(R.string.update_title)
    }
}

@Composable
private fun mirrorLabel(state: UpdateState): String {
    if (state.mirrorId == UpdateMirrors.AUTO) return stringResource(R.string.update_mirror_auto)
    val option = state.mirrors.firstOrNull { it.id == state.mirrorId }
    return option?.label?.takeIf { it.isNotBlank() } ?: state.mirrorId
}

@Composable
private fun mirrorOptionLabel(option: UpdateMirrorOption): String =
    if (option.id == UpdateMirrors.AUTO) {
        stringResource(R.string.update_mirror_auto)
    } else {
        option.label.ifBlank { option.id }
    }

private fun updateErrorText(error: UpdateError): Int = when (error) {
    UpdateError.PACKAGE -> R.string.update_unreadable
    UpdateError.SIGNATURE -> R.string.update_signature_diff
    UpdateError.VERSION -> R.string.update_version_low
    UpdateError.SHA256 -> R.string.update_unreadable
    UpdateError.SIZE -> R.string.update_unreadable
    UpdateError.NETWORK -> R.string.update_cannot_install
}

private fun installFailureText(failure: UpdateInstallFailure): Int = when (failure) {
    UpdateInstallFailure.UNKNOWN_SOURCES -> R.string.update_unknown_sources
    UpdateInstallFailure.CANCELLED -> R.string.update_cancelled
    UpdateInstallFailure.INVALID -> R.string.update_unreadable
    UpdateInstallFailure.CONFLICT -> R.string.update_signature_diff
    UpdateInstallFailure.STORAGE -> R.string.update_storage
    UpdateInstallFailure.INCOMPATIBLE -> R.string.update_abi
    UpdateInstallFailure.BLOCKED -> R.string.update_cannot_install
    UpdateInstallFailure.OTHER -> R.string.update_cannot_install
}

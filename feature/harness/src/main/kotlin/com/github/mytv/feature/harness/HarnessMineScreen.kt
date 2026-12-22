package com.github.mytv.feature.harness

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.mytv.core.designsystem.launcherFocusRing
import com.github.mytv.core.tvfocus.TvFocusable

@Composable
fun HarnessMineScreen(
    state: HarnessViewState,
    onOpenChat: () -> Unit,
    onDiagnostics: () -> Unit,
    onFindVideos: () -> Unit,
    onEndpoints: () -> Unit,
    onSessions: () -> Unit,
    onPrivacy: () -> Unit,
    onOrganizer: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxSize().padding(start = 58.dp, top = 100.dp)) {
        HarnessTitle(stringResource(R.string.harness_mine))
        Row(modifier = Modifier.padding(top = 28.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            MineCard(
                tag = "mine:harness",
                title = stringResource(R.string.harness_name),
                subtitle = state.endpoints.firstOrNull()?.name ?: stringResource(R.string.harness_auto),
                wide = true,
                onClick = onOpenChat,
            )
            MineCard(
                tag = "mine:diagnostics",
                title = stringResource(R.string.harness_playback_diagnostics),
                subtitle = stringResource(R.string.harness_scope),
                onClick = onDiagnostics,
            )
            MineCard(
                tag = "mine:search",
                title = stringResource(R.string.harness_find_videos),
                subtitle = stringResource(R.string.harness_scope),
                onClick = onFindVideos,
            )
        }
        Row(modifier = Modifier.padding(top = 26.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            HarnessButton("mine:sessions", stringResource(R.string.harness_sessions), onSessions, primary = false)
            HarnessButton("mine:endpoints", stringResource(R.string.harness_endpoints), onEndpoints, primary = false)
            HarnessButton("mine:privacy", stringResource(R.string.harness_privacy), onPrivacy, primary = false)
            HarnessButton("mine:remote", stringResource(R.string.harness_remote), onOrganizer, primary = false)
        }
    }
}

@Composable
private fun MineCard(tag: String, title: String, subtitle: String, onClick: () -> Unit, wide: Boolean = false) {
    TvFocusable(tag = tag, scaleOnFocus = 1.045f, shape = RoundedCornerShape(20.dp), onClick = onClick) { focused ->
        Box(
            modifier = Modifier
                .width(if (wide) 390.dp else 190.dp)
                .height(158.dp)
                .launcherFocusRing(focused, RoundedCornerShape(20.dp))
                .clip(RoundedCornerShape(20.dp))
                .background(if (focused) HarnessLight else HarnessField)
                .padding(22.dp),
        ) {
            Column {
                Spacer(Modifier.height(30.dp))
                Text(title, color = if (focused) HarnessLightInk else HarnessInk, fontSize = if (wide) 23.sp else 18.sp, fontWeight = FontWeight.SemiBold)
                Text(subtitle, color = if (focused) HarnessLightInk.copy(alpha = 0.72f) else HarnessMuted, fontSize = 13.sp, maxLines = 1)
            }
        }
    }
}

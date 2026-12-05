package com.github.mytv.feature.home

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.mytv.core.designsystem.LauncherCard
import com.github.mytv.core.designsystem.LauncherCardFocused
import com.github.mytv.core.designsystem.LocalLauncherColors
import com.github.mytv.core.designsystem.RowLeft
import com.github.mytv.core.designsystem.launcherFocusRing
import com.github.mytv.core.designsystem.rememberArtwork
import com.github.mytv.core.tvfocus.LocalTvFocus
import com.github.mytv.core.tvfocus.TvFocusable
import com.github.mytv.data.apps.AppEntry
import com.github.mytv.data.channels.ChannelApproval
import com.github.mytv.data.channels.ChannelEntry
import com.github.mytv.data.channels.ChannelProgram
import com.github.mytv.core.designsystem.R as DsR

/**
 * 管理频道（v4 §4.4）：顶部是读取权限状态行，下面按应用分组列出频道，
 * 右侧预览焦点频道的前三个节目。切换立即生效。
 */
@Composable
fun ChannelsPage(
    channels: List<ChannelEntry>,
    approvals: List<ChannelApproval>,
    programs: Map<String, List<ChannelProgram>>,
    appOf: (String) -> AppEntry?,
    permissionShown: Boolean,
    permissionGranted: Boolean,
    enabled: Boolean,
    onAllow: () -> Unit,
    onToggle: (String, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val groups = remember(channels) {
        channels.groupBy { it.packageName }.entries
            .sortedByDescending { (_, list) -> list.any { it.series } }
    }
    val focusTag = LocalTvFocus.current.current?.tag
    val focusedChannel = channels.firstOrNull { "channels:${it.packageName}:${it.key}" == focusTag }
    Box(modifier = modifier.fillMaxSize()) {
        Text(
            text = stringResource(DsR.string.manage_channels),
            color = Color.White,
            fontSize = 22.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = RowLeft, top = 96.dp),
        )
        Column(
            modifier = Modifier
                .padding(start = RowLeft, top = 140.dp)
                .width(520.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 48.dp),
        ) {
            if (permissionShown) {
                PermissionRow(granted = permissionGranted, enabled = enabled, onAllow = onAllow)
            }
            for ((pkg, list) in groups) {
                val app = appOf(pkg)
                GroupHeader(app = app, fallback = pkg)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (channel in list) {
                        val state = approvals.firstOrNull {
                            it.packageName == channel.packageName && it.channelKey == channel.key
                        }?.state ?: "pending"
                        ChannelRow(
                            channel = channel,
                            enabled = enabled,
                            state = state,
                            onClick = { onToggle(channel.packageName, channel.key) },
                        )
                    }
                }
            }
        }
        if (focusedChannel != null) {
            ChannelPreview(
                channel = focusedChannel,
                appLabel = appOf(focusedChannel.packageName)?.label.orEmpty(),
                programs = programs[focusedChannel.rowId].orEmpty().take(3),
                modifier = Modifier.padding(start = 618.dp, top = 140.dp),
            )
        }
    }
}

@Composable
private fun PermissionRow(granted: Boolean, enabled: Boolean, onAllow: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(shape)
            .background(if (granted) Color(0xCC243F2C) else Color(0xD95C2A22))
            .padding(start = 16.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(if (granted) R.string.channels_perm_granted else R.string.channels_perm_denied),
            color = Color.White,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        if (!granted) {
            val pill = RoundedCornerShape(18.dp)
            TvFocusable(
                tag = "channels:perm",
                enabled = enabled,
                scaleOnFocus = 1.05f,
                shape = pill,
                onClick = onAllow,
            ) { focused ->
                Box(
                    modifier = Modifier
                        .height(36.dp)
                        .clip(pill)
                        .background(if (focused) Color(0xFFE6F2FF) else Color.White.copy(alpha = 0.16f))
                        .launcherFocusRing(focused, pill)
                        .padding(horizontal = 18.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.channels_allow),
                        color = if (focused) Color(0xFF000005) else Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
private fun GroupHeader(app: AppEntry?, fallback: String) {
    Row(
        modifier = Modifier.padding(top = 18.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val icon = app?.icon
        if (icon != null) {
            Image(
                bitmap = remember(icon) { icon.asImageBitmap() },
                contentDescription = null,
                modifier = Modifier
                    .size(22.dp)
                    .clip(RoundedCornerShape(7.dp)),
            )
            Spacer(Modifier.width(10.dp))
        }
        Text(
            text = app?.label ?: fallback,
            color = Color.White,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ChannelRow(
    channel: ChannelEntry,
    enabled: Boolean,
    state: String,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    val colors = LocalLauncherColors.current.value
    TvFocusable(
        tag = "channels:${channel.packageName}:${channel.key}",
        enabled = enabled,
        scaleOnFocus = 1.02f,
        shape = shape,
        onClick = onClick,
    ) { focused ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clip(shape)
                .background(if (focused) LauncherCardFocused else LauncherCard)
                .launcherFocusRing(focused, shape)
                .padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = channel.title,
                    color = Color.White,
                    fontSize = 14.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (state == "pending") {
                    Text(
                        text = stringResource(R.string.channel_pending),
                        color = Color(0xFF2A1A00),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .padding(start = 10.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFFF5B640))
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            val on = state == "approved"
            Box(
                modifier = Modifier
                    .height(32.dp)
                    .widthIn(min = 76.dp)
                    .clip(RoundedCornerShape(if (on) 10.dp else 16.dp))
                    .background(if (on) colors.primary else Color(0xFF3A3741))
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(if (on) DsR.string.confirm_show else DsR.string.confirm_hide),
                    color = if (on) colors.onPrimary else Color(0xFFCAC4D0),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun ChannelPreview(
    channel: ChannelEntry,
    appLabel: String,
    programs: List<ChannelProgram>,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.width(312.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = channel.title,
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (appLabel.isNotEmpty()) {
                Text(
                    text = appLabel,
                    color = Color(0xFF9C98A3),
                    fontSize = 12.sp,
                    maxLines = 1,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
        val wide = (programs.firstOrNull()?.widthRatio ?: 1.6f) > 1f
        val shown = if (wide) programs.take(2) else programs
        val cardWidth = if (wide) 312.dp else 96.dp
        Column(
            modifier = Modifier.padding(top = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (wide) {
                shown.forEach { PreviewCard(it, cardWidth) }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    shown.forEach { PreviewCard(it, cardWidth) }
                }
            }
        }
    }
}

@Composable
private fun PreviewCard(program: ChannelProgram, width: androidx.compose.ui.unit.Dp) {
    val ratio = program.widthRatio.coerceIn(0.4f, 3f)
    val height = width / ratio
    val art = rememberArtwork(program.posterArtUri)
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = Modifier
            .size(width, height)
            .clip(shape)
            .background(Color(0xFF2A2730)),
    ) {
        if (art != null) {
            Image(
                bitmap = art,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                text = program.title,
                color = Color.White,
                fontSize = 13.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .offset(x = 10.dp, y = (-8).dp),
            )
        }
    }
}

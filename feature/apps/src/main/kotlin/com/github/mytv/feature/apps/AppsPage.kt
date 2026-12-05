package com.github.mytv.feature.apps

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.mytv.core.designsystem.AppIconSize
import com.github.mytv.core.designsystem.LauncherCard
import com.github.mytv.core.designsystem.LauncherSurfaceContainerHigh
import com.github.mytv.core.designsystem.LocalLauncherColors
import com.github.mytv.core.designsystem.RowLeft
import com.github.mytv.core.designsystem.launcherFocusGlow
import com.github.mytv.core.designsystem.launcherFocusRing
import com.github.mytv.core.designsystem.rememberIconAccent
import com.github.mytv.core.tvfocus.LocalTvFocus
import com.github.mytv.core.tvfocus.TvFocusable
import com.github.mytv.data.apps.AppEntry
import com.github.mytv.data.apps.Folder
import com.github.mytv.core.designsystem.R as DsR

sealed interface AppsGridItem {
    val tag: String

    data class App(val app: AppEntry) : AppsGridItem {
        override val tag: String
            get() = app.tag
    }

    data class FolderTile(
        val folder: Folder,
        val apps: List<AppEntry>,
    ) : AppsGridItem {
        override val tag: String
            get() = "folder:${folder.id}"
    }
}

/** 应用页（v4 §3.2）：9 列圆形图标，列步长 96、行步长 163，名称常显。 */
private const val COLUMNS = 9
private val ColumnGap = 20.dp
private val NameWidth = 92.dp

/** 背景底色；焦点应用的主色按 18% 混入（YouTube 时约 #290C0D）。 */
private val PageInk = Color(0xFF0E0E10)

@Composable
fun AppsPage(
    items: List<AppsGridItem>,
    enabled: Boolean,
    onAppClick: (AppEntry) -> Unit,
    onAppLongClick: (AppEntry) -> Unit,
    onFolderClick: (Folder, List<AppEntry>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val focusTag = LocalTvFocus.current.current?.tag
    val focusedApp = (items.firstOrNull { it.tag == focusTag } as? AppsGridItem.App)?.app
    val accent = rememberIconAccent(focusedApp?.icon, PageInk)
    val tint by animateColorAsState(
        targetValue = if (focusedApp == null) PageInk else lerp(PageInk, accent, 0.18f),
        animationSpec = tween(400),
        label = "appsTint",
    )
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(tint),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = RowLeft, top = 96.dp, bottom = 40.dp),
        ) {
            Text(
                text = stringResource(DsR.string.page_apps_title),
                color = Color.White,
                fontSize = 22.sp,
                fontWeight = FontWeight.Normal,
            )
            Column(modifier = Modifier.padding(top = 24.dp)) {
                for (rowStart in items.indices step COLUMNS) {
                    Row(
                        modifier = Modifier.height(163.dp),
                        horizontalArrangement = Arrangement.spacedBy(ColumnGap),
                    ) {
                        for (index in rowStart until minOf(rowStart + COLUMNS, items.size)) {
                            when (val item = items[index]) {
                                is AppsGridItem.App -> AppGridCard(
                                    app = item.app,
                                    enabled = enabled,
                                    onClick = { onAppClick(item.app) },
                                    onLongClick = { onAppLongClick(item.app) },
                                )
                                is AppsGridItem.FolderTile -> FolderGridCard(
                                    folder = item.folder,
                                    apps = item.apps,
                                    enabled = enabled,
                                    onClick = { onFolderClick(item.folder, item.apps) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GridLabel(text: String, focused: Boolean) {
    Text(
        text = text,
        color = if (focused) Color.White else Color(0xFFCAC4D0),
        fontSize = 12.sp,
        maxLines = 2,
        lineHeight = 15.sp,
        overflow = TextOverflow.Ellipsis,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .width(NameWidth)
            .padding(top = 12.dp),
    )
}

@Composable
private fun AppGridCard(
    app: AppEntry,
    enabled: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val colors = LocalLauncherColors.current.value
    val glow = rememberIconAccent(app.icon, colors.primary)
    TvFocusable(
        tag = app.tag,
        enabled = enabled,
        scaleOnFocus = 1.16f,
        shape = CircleShape,
        onClick = onClick,
        onLongClick = onLongClick,
    ) { focused ->
        Column(
            modifier = Modifier.width(AppIconSize),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(AppIconSize)
                    .launcherFocusGlow(focused, CircleShape, glow)
                    .launcherFocusRing(focused, CircleShape)
                    .clip(CircleShape)
                    .background(LauncherCard),
                contentAlignment = Alignment.Center,
            ) {
                val icon = app.icon
                if (icon != null) {
                    Image(
                        bitmap = remember(icon) { icon.asImageBitmap() },
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    Text(
                        text = app.label.take(1),
                        color = Color.White,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            GridLabel(app.label, focused)
        }
    }
}

@Composable
private fun FolderGridCard(
    folder: Folder,
    apps: List<AppEntry>,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalLauncherColors.current.value
    val shape = RoundedCornerShape(22.dp)
    TvFocusable(
        tag = "folder:${folder.id}",
        enabled = enabled,
        scaleOnFocus = 1.16f,
        shape = shape,
        onClick = onClick,
    ) { focused ->
        Column(
            modifier = Modifier.width(AppIconSize),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(AppIconSize)
                    .launcherFocusGlow(focused, shape, colors.primary)
                    .launcherFocusRing(focused, shape)
                    .clip(shape)
                    .background(LauncherCard)
                    .padding(8.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    for (r in 0 until 3) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            for (c in 0 until 3) {
                                val app = apps.getOrNull(r * 3 + c)
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(18.dp)
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(LauncherSurfaceContainerHigh),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    val icon = app?.icon
                                    if (icon != null) {
                                        Image(
                                            bitmap = remember(icon) { icon.asImageBitmap() },
                                            contentDescription = null,
                                            modifier = Modifier.fillMaxSize(),
                                            contentScale = ContentScale.Crop,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            GridLabel(folder.name, focused)
        }
    }
}

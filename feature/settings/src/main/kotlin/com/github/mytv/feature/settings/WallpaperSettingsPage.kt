package com.github.mytv.feature.settings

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.mytv.core.designsystem.Glyphs
import com.github.mytv.core.designsystem.LauncherCard
import com.github.mytv.core.designsystem.LauncherCardFocused
import com.github.mytv.core.designsystem.LauncherGlyph
import com.github.mytv.core.designsystem.RowLeft
import com.github.mytv.core.designsystem.launcherFocusRing
import com.github.mytv.core.tvfocus.TvFocusable
import com.github.mytv.core.designsystem.R as DsR

/**
 * 「壁纸」页（v3 §07 来源表、§13 片源）的数据。[source] 是生效中的来源（状态接口里的取值）；
 * 没有内容的来源不列出。
 */
data class WallpaperPageState(
    val source: String = "aerial",
    val hasOwn: Boolean = false,
    val hasPhotos: Boolean = false,
    val hasBing: Boolean = false,
    /** 选定信号源的名称；没有信号源时为 null。 */
    val inputName: String? = null,
    val ownLoopOne: Boolean = false,
    val photoRotate: Boolean = false,
    /** 选定的必应图的日期（如「12月21日」）；null 表示「最新」。 */
    val bingDate: String? = null,
    /** 当前必应图的 copyright 原文，显示在预览下方。 */
    val bingCredit: String? = null,
    val idleSeconds: Int = 0,
    val saverIdleSeconds: Int = 600,
    /** 静态来源（照片、必应、内置壁纸）的当前画面。 */
    val preview: ImageBitmap? = null,
)

/** 页面里可聚焦项的标签；来源行为 `wallpaper:<来源>`。 */
object WallpaperTags {
    const val IDLE = "wallpaper:idle"
    const val SAVER_IDLE = "wallpaper:saver_idle"
    const val LOOP_ALL = "wallpaper:loop_all"
    const val LOOP_ONE = "wallpaper:loop_one"
    const val ROTATE = "wallpaper:rotate"

    fun source(key: String) = "wallpaper:$key"
}

/** 来源行的顺序。 */
val WALLPAPER_SOURCES = listOf("aerial", "own", "photo", "bing", "wallpaper", "input")

/** 「空闲后进入环境模式」的选项（秒），0 为关闭。 */
val AMBIENT_IDLE_CHOICES = listOf(0, 10, 30, 60)

/** 「空闲后进入屏保」的选项（秒），0 为关闭。 */
val SAVER_IDLE_CHOICES = listOf(0, 300, 600, 1800, 3600)

fun WallpaperPageState.lists(key: String): Boolean = when (key) {
    "own" -> hasOwn
    "photo" -> hasPhotos
    "bing" -> hasBing
    "input" -> inputName != null
    else -> true
}

@Composable
fun WallpaperSettingsPage(
    state: WallpaperPageState,
    enabled: Boolean,
    onSource: (String) -> Unit,
    onIdle: () -> Unit,
    onOwnLoop: (Boolean) -> Unit,
    onPhotoRotate: () -> Unit,
    modifier: Modifier = Modifier,
    onSaverIdle: () -> Unit = {},
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .testTag("settings"),
    ) {
        Column(modifier = Modifier.padding(start = RowLeft, top = 92.dp)) {
            Text(
                text = stringResource(DsR.string.settings_wallpaper),
                color = Color.White,
                fontSize = 30.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Row(
                modifier = Modifier.padding(top = 26.dp),
                horizontalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (key in WALLPAPER_SOURCES) {
                        if (!state.lists(key)) continue
                        val value = when (key) {
                            "bing" -> state.bingDate ?: stringResource(DsR.string.wallpaper_latest)
                            "input" -> state.inputName.orEmpty()
                            else -> ""
                        }
                        ChoiceRow(
                            tag = WallpaperTags.source(key),
                            label = stringResource(sourceLabel(key)),
                            value = value,
                            valueTag = if (key == "input") "input:name" else null,
                            selected = state.source == key,
                            enabled = enabled,
                            width = 380,
                            onClick = { onSource(key) },
                        )
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChoiceRow(
                        tag = WallpaperTags.IDLE,
                        label = stringResource(DsR.string.ambient_idle),
                        value = idleLabel(state.idleSeconds),
                        selected = false,
                        enabled = enabled,
                        width = 420,
                        onClick = onIdle,
                    )
                    ChoiceRow(
                        tag = WallpaperTags.SAVER_IDLE,
                        label = stringResource(DsR.string.saver_idle),
                        value = saverIdleLabel(state.saverIdleSeconds),
                        selected = false,
                        enabled = enabled,
                        width = 420,
                        onClick = onSaverIdle,
                    )
                    when (state.source) {
                        "own" -> {
                            ChoiceRow(
                                tag = WallpaperTags.LOOP_ALL,
                                label = stringResource(DsR.string.wallpaper_loop_all),
                                selected = !state.ownLoopOne,
                                enabled = enabled,
                                width = 420,
                                onClick = { onOwnLoop(false) },
                            )
                            ChoiceRow(
                                tag = WallpaperTags.LOOP_ONE,
                                label = stringResource(DsR.string.wallpaper_loop_one),
                                selected = state.ownLoopOne,
                                enabled = enabled,
                                width = 420,
                                onClick = { onOwnLoop(true) },
                            )
                        }
                        "photo" -> ChoiceRow(
                            tag = WallpaperTags.ROTATE,
                            label = stringResource(DsR.string.wallpaper_rotate_daily),
                            value = stringResource(if (state.photoRotate) DsR.string.settings_on else DsR.string.settings_off),
                            selected = false,
                            enabled = enabled,
                            width = 420,
                            onClick = onPhotoRotate,
                        )
                    }
                    val preview = state.preview
                    if (preview != null && state.source in setOf("photo", "bing", "wallpaper")) {
                        Image(
                            bitmap = preview,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .padding(top = 6.dp)
                                .width(420.dp)
                                .height(236.dp)
                                .clip(RoundedCornerShape(14.dp)),
                        )
                    }
                    val credit = state.bingCredit
                    if (state.source == "bing" && !credit.isNullOrBlank()) {
                        Text(
                            text = credit,
                            color = Color(0xFFCAC4D0),
                            fontSize = 13.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .width(420.dp)
                                .testTag("wallpaper:copyright"),
                        )
                    }
                }
            }
        }
    }
}

private fun sourceLabel(key: String): Int = when (key) {
    "aerial" -> DsR.string.wallpaper_aerial
    "own" -> DsR.string.wallpaper_own
    "photo" -> DsR.string.wallpaper_photo
    "bing" -> DsR.string.wallpaper_bing
    "input" -> DsR.string.wallpaper_input
    else -> DsR.string.wallpaper_builtin
}

@Composable
private fun idleLabel(seconds: Int): String = when (seconds) {
    0 -> stringResource(DsR.string.ambient_idle_off)
    10 -> stringResource(DsR.string.ambient_idle_10)
    30 -> stringResource(DsR.string.ambient_idle_30)
    60 -> stringResource(DsR.string.ambient_idle_60)
    else -> ""
}

@Composable
private fun saverIdleLabel(seconds: Int): String = when (seconds) {
    0 -> stringResource(DsR.string.ambient_idle_off)
    300 -> stringResource(DsR.string.saver_idle_5m)
    600 -> stringResource(DsR.string.saver_idle_10m)
    1800 -> stringResource(DsR.string.saver_idle_30m)
    3600 -> stringResource(DsR.string.saver_idle_60m)
    else -> if (seconds > 0) "${seconds}s" else stringResource(DsR.string.ambient_idle_off)
}

@Composable
private fun ChoiceRow(
    tag: String,
    label: String,
    selected: Boolean,
    enabled: Boolean,
    width: Int,
    onClick: () -> Unit,
    value: String = "",
    valueTag: String? = null,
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
                .width(width.dp)
                .height(52.dp)
                .launcherFocusRing(focused, RoundedCornerShape(14.dp))
                .clip(RoundedCornerShape(14.dp))
                .background(if (focused) LauncherCardFocused else LauncherCard)
                .padding(horizontal = 18.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(text = label, color = Color.White, fontSize = 17.sp, maxLines = 1)
                Spacer(Modifier.weight(1f))
                if (value.isNotEmpty()) {
                    Text(
                        text = value,
                        color = Color(0xFFCAC4D0),
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .padding(start = 12.dp)
                            .then(if (valueTag != null) Modifier.testTag(valueTag) else Modifier),
                    )
                }
                if (selected) {
                    LauncherGlyph(
                        path = Glyphs.CHECK,
                        color = Color.White,
                        size = 20.dp,
                        modifier = Modifier.padding(start = 10.dp).size(20.dp),
                    )
                }
            }
        }
    }
}

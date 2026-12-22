package com.github.mytv.launcher

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.mytv.core.ambient.BackdropSource
import com.github.mytv.core.designsystem.Glyphs
import com.github.mytv.core.designsystem.LauncherColors
import com.github.mytv.core.designsystem.LauncherGlyph
import com.github.mytv.core.designsystem.LocalLauncherColors
import com.github.mytv.core.designsystem.RowLeft
import com.github.mytv.core.designsystem.launcherFocusRing
import com.github.mytv.core.designsystem.rememberArtwork
import com.github.mytv.core.glass.GlassStyle
import com.github.mytv.core.glass.GlassSurface
import com.github.mytv.core.glass.GlassTier
import com.github.mytv.core.glass.plateAlpha
import com.github.mytv.core.glass.relativeLuminance
import com.github.mytv.core.tvfocus.TvFocusable
import com.github.mytv.data.weather.lookOf
import dev.chrisbanes.haze.HazeInput
import com.github.mytv.core.designsystem.R as DsR

/** 顶栏胶囊左缘（官方图 x 46）。 */
private val TopBarLeft = 46.dp

/** 选中与焦点的 Tab 用浅色实心（官方图 #E6F2FF，字近黑）。 */
private val TabLight = Color(0xFFE6F2FF)
private val TabInk = Color(0xFF000005)

/**
 * 顶栏（v4 §03）：
 * - 胶囊一从 x 46 开始：搜索图标，以及「主页 / 应用 / 小组件」，选中的 Tab 为浅色实心；
 * - 胶囊二：环境模式与快速设置两个圆形图标；
 * - 右侧「时间 | 天气」，不加底板。
 *
 * [hidden] 为主页浏览态，顶栏随内容上移出屏；[lift] 为焦点在应用行时整体上移的距离。
 */
@Composable
fun TopBar(
    page: String,
    overlayOpen: Boolean,
    clockText: String,
    tier: GlassTier,
    hazeInput: HazeInput?,
    onTab: (String) -> Unit,
    onSettings: () -> Unit,
    onSearch: () -> Unit,
    onAmbient: () -> Unit,
    modifier: Modifier = Modifier,
    weatherVisible: Boolean = false,
    weatherTempC: Int? = null,
    weatherCode: Int? = null,
    weatherIsDay: Boolean = true,
    backdrop: BackdropSource = BackdropSource.None,
    highContrast: Boolean = false,
    hidden: Boolean = false,
    lift: Dp = 0.dp,
    mineVisible: Boolean = true,
) {
    val enabled = !overlayOpen
    val colors = LocalLauncherColors.current.value
    val brightest = brightestUnderPlate(backdrop, colors.surfaceContainer)
    val chromeAlpha = plateAlpha(brightest, colors.surfaceContainer, colors.onSurfaceVariant)
    val shift by animateDpAsState(
        targetValue = if (hidden) (-96).dp else -lift,
        animationSpec = tween(320),
        label = "topBarShift",
    )
    val fade by animateFloatAsState(
        targetValue = if (hidden) 0f else 1f,
        animationSpec = tween(320),
        label = "topBarAlpha",
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                translationY = shift.toPx()
                alpha = fade
            }
            .padding(start = TopBarLeft, end = RowLeft, top = 26.dp)
            .height(44.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlassSurface(
            tier = tier,
            colors = colors,
            input = hazeInput,
            style = GlassStyle.Chrome,
            shape = RoundedCornerShape(22.dp),
        ) {
            Row(
                modifier = Modifier.height(44.dp).padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CapsuleIcon(
                    tag = "nav:search",
                    enabled = enabled,
                    colors = colors,
                    onClick = onSearch,
                    glyph = Glyphs.SEARCH,
                    size = 36.dp,
                )
                NavTab(
                    tag = "nav:home",
                    label = stringResource(DsR.string.nav_home),
                    selected = page == "home",
                    enabled = enabled,
                    colors = colors,
                    onClick = { onTab("home") },
                )
                NavTab(
                    tag = "nav:apps",
                    label = stringResource(DsR.string.nav_apps),
                    selected = page == "apps",
                    enabled = enabled,
                    colors = colors,
                    onClick = { onTab("apps") },
                )
                NavTab(
                    tag = "nav:widgets",
                    label = stringResource(DsR.string.nav_widgets),
                    selected = page == "widgets",
                    enabled = enabled,
                    colors = colors,
                    onClick = { onTab("widgets") },
                )
                if (mineVisible) {
                    NavTab(
                        tag = "nav:mine",
                        label = stringResource(DsR.string.nav_mine),
                        selected = page == "mine" || page.startsWith("harness"),
                        enabled = enabled,
                        colors = colors,
                        onClick = { onTab("mine") },
                    )
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        GlassSurface(
            tier = tier,
            colors = colors,
            input = hazeInput,
            style = GlassStyle.Chrome,
            shape = RoundedCornerShape(22.dp),
            chromeAlpha = chromeAlpha,
        ) {
            Row(
                modifier = Modifier.height(44.dp).padding(horizontal = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CapsuleIcon(
                    tag = "nav:ambient",
                    enabled = enabled,
                    colors = colors,
                    onClick = onAmbient,
                    glyph = Glyphs.AMBIENT,
                    size = 32.dp,
                )
                CapsuleIcon(
                    tag = "nav:settings",
                    enabled = enabled,
                    colors = colors,
                    onClick = onSettings,
                    glyph = Glyphs.GEAR,
                    size = 32.dp,
                )
            }
        }
        Spacer(Modifier.weight(1f))
        StatusInline(
            colors = colors,
            clockText = clockText,
            weatherVisible = weatherVisible,
            weatherTempC = weatherTempC,
            weatherCode = weatherCode,
            weatherIsDay = weatherIsDay,
            highContrast = highContrast,
        )
    }
}

private val TabularNumbers = TextStyle(fontFeatureSettings = "tnum")

/** 右侧「时间 | 天气」：17sp，74% 白，不加底板。 */
@Composable
private fun StatusInline(
    colors: LauncherColors,
    clockText: String,
    weatherVisible: Boolean,
    weatherTempC: Int?,
    weatherCode: Int?,
    weatherIsDay: Boolean,
    highContrast: Boolean,
) {
    val look = weatherCode?.let { lookOf(it) }
    val temperature = weatherTempC?.takeIf { weatherVisible }?.let { "$it°" }
    val label = look?.let { stringResource(it.label) }
    val ink = Color.White.copy(alpha = 0.74f)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = clockText,
            color = ink,
            fontSize = 17.sp,
            fontWeight = FontWeight.Medium,
            style = TabularNumbers,
            modifier = Modifier.testTag("clock"),
        )
        if (temperature != null) {
            Box(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .width(1.5.dp)
                    .height(20.dp)
                    .background(ink),
            )
            Row(
                modifier = Modifier.semantics {
                    contentDescription = listOfNotNull(label, temperature).joinToString(" ")
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (look != null) {
                    WeatherGlyph(
                        sky = look.sky,
                        code = weatherCode ?: 0,
                        isDay = weatherIsDay,
                        cloudColor = colors.onSurfaceVariant,
                        size = 20.dp,
                        highContrast = highContrast,
                    )
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    text = temperature,
                    color = ink,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Medium,
                    style = TabularNumbers,
                )
            }
        }
    }
}

@Composable
private fun brightestUnderPlate(source: BackdropSource, fallback: Color): Color {
    val art = (source as? BackdropSource.Artwork)?.let { rememberArtwork(it.uri, 480, 270) }
    return remember(source, art, fallback) {
        when (source) {
            is BackdropSource.None, is BackdropSource.Wallpaper -> fallback
            is BackdropSource.Solid -> Color(source.argb)
            is BackdropSource.Checker -> {
                val first = Color(source.first)
                val second = Color(source.second)
                if (relativeLuminance(first.toArgb()) >= relativeLuminance(second.toArgb())) first else second
            }
            is BackdropSource.Artwork -> {
                if (art == null) {
                    fallback
                } else {
                    // 胶囊二大约在画面左侧 30%–45%、顶部 16% 的范围内
                    val pixels = art.toPixelMap()
                    val x0 = (pixels.width * 0.30f).toInt().coerceIn(0, pixels.width - 1)
                    val x1 = (pixels.width * 0.45f).toInt().coerceIn(x0, pixels.width - 1)
                    val y1 = (pixels.height * 0.16f).toInt().coerceIn(0, pixels.height - 1)
                    var best = fallback
                    var bestLum = -1.0
                    val cols = 2
                    val rows = 2
                    for (cy in 0 until rows) {
                        for (cx in 0 until cols) {
                            val sx0 = x0 + (x1 - x0) * cx / cols
                            val sx1 = x0 + (x1 - x0) * (cx + 1) / cols
                            val sy0 = y1 * cy / rows
                            val sy1 = y1 * (cy + 1) / rows
                            var r = 0L
                            var g = 0L
                            var b = 0L
                            var n = 0
                            for (y in sy0 until sy1.coerceAtLeast(sy0 + 1)) {
                                for (x in sx0 until sx1.coerceAtLeast(sx0 + 1)) {
                                    val c = pixels[x, y]
                                    r += (c.red * 255).toLong()
                                    g += (c.green * 255).toLong()
                                    b += (c.blue * 255).toLong()
                                    n++
                                }
                            }
                            if (n == 0) continue
                            val color = Color(
                                red = (r / n).toInt(),
                                green = (g / n).toInt(),
                                blue = (b / n).toInt(),
                            )
                            val lum = relativeLuminance(color.toArgb())
                            if (lum > bestLum) {
                                bestLum = lum
                                best = color
                            }
                        }
                    }
                    best
                }
            }
        }
    }
}

@Composable
private fun NavTab(
    tag: String,
    label: String,
    selected: Boolean,
    enabled: Boolean,
    colors: LauncherColors,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(18.dp)
    TvFocusable(
        tag = tag,
        enabled = enabled,
        scaleOnFocus = 1.06f,
        shape = shape,
        onClick = onClick,
    ) { focused ->
        val solid = focused || selected
        Box(
            modifier = Modifier
                .height(36.dp)
                .launcherFocusRing(focused, shape)
                .clip(shape)
                .background(if (solid) TabLight else Color.Transparent)
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                color = if (solid) TabInk else colors.onSurface,
                fontSize = 17.sp,
                fontWeight = if (solid) FontWeight.SemiBold else FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun CapsuleIcon(
    tag: String,
    enabled: Boolean,
    colors: LauncherColors,
    onClick: () -> Unit,
    glyph: String,
    size: Dp,
) {
    TvFocusable(
        tag = tag,
        enabled = enabled,
        scaleOnFocus = 1.1f,
        shape = CircleShape,
        onClick = onClick,
    ) { focused ->
        Box(
            modifier = Modifier
                .size(size)
                .launcherFocusRing(focused, CircleShape)
                .clip(CircleShape)
                .background(if (focused) TabLight else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) {
            LauncherGlyph(
                path = glyph,
                color = if (focused) TabInk else colors.onSurface,
                size = 18.dp,
                stroke = 2f,
            )
        }
    }
}

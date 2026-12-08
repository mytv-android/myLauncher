package com.github.mytv.core.designsystem

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

val LauncherPrimary = Color(0xFFD0BCFF)
val LauncherOnPrimary = Color(0xFF381E72)
val LauncherPrimaryContainer = Color(0xFF4F378B)
val LauncherOnPrimaryContainer = Color(0xFFEADDFF)
val LauncherSecondaryContainer = Color(0xFF4A4458)
val LauncherOnSecondaryContainer = Color(0xFFE8DEF8)
val LauncherSurface = Color(0xFF141218)
val LauncherOnSurface = Color(0xFFE6E0E9)
val LauncherOnSurfaceVariant = Color(0xFFCAC4D0)
val LauncherSurfaceContainer = Color(0xFF211F26)
val LauncherSurfaceContainerHigh = Color(0xFF2B2930)
val LauncherOutline = Color(0xFF938F99)
val LauncherFocusRing = Color(0xFFECEEF1)
val LauncherAmbient = Color(0xFF1F0F3D)
val LauncherTertiary = Color(0xFFEFB8C8)
val LauncherScrim = Color(0xB3000000)
val LauncherCard = Color(0xFF2A2730)
val LauncherCardFocused = Color(0xFF3A3641)

/** 浏览态焦点行卡片顶部（D107）。 */
val RowTop = 236.dp
/** 内容左边距（v4 §03：Google TV 实测 58）。 */
val RowLeft = 58.dp
/** 内容卡行高（v4 §3.4：16:9 卡 153×86）。 */
val CardHeight = 86.dp
val ContinueCardWidth = 153.dp
val ContinueCardHeight = 86.dp
/** 应用行圆形直径，步长 96。 */
val AppIconSize = 76.dp

fun launcherColorScheme(colors: LauncherColors): ColorScheme = darkColorScheme(
    primary = colors.primary,
    onPrimary = colors.onPrimary,
    primaryContainer = colors.primaryContainer,
    onPrimaryContainer = colors.onPrimaryContainer,
    secondaryContainer = colors.secondaryContainer,
    onSecondaryContainer = colors.onSecondaryContainer,
    surface = colors.surface,
    onSurface = colors.onSurface,
    surfaceContainer = colors.surfaceContainer,
    surfaceContainerHigh = colors.surfaceContainerHigh,
    outline = colors.outline,
)

private val DefaultLauncherColorScheme by lazy { launcherColorScheme(LauncherColors.Default) }

@Composable
fun MyLauncherTheme(
    colors: State<LauncherColors> = defaultLauncherColorsState(),
    transitioning: State<Boolean> = remember { mutableStateOf(false) },
    highContrastFocus: State<Boolean> = remember { mutableStateOf(false) },
    frozenBackdrop: State<FrozenBackdrop?> = remember { mutableStateOf(null) },
    content: @Composable () -> Unit,
) {
    MaterialExpressiveTheme(
        colorScheme = DefaultLauncherColorScheme,
    ) {
        CompositionLocalProvider(
            LocalLauncherColors provides colors,
            LocalThemeTransitioning provides transitioning,
            LocalHighContrastFocus provides highContrastFocus,
            LocalFrozenBackdrop provides frozenBackdrop,
            content = content,
        )
    }
}

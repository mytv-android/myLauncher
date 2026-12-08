package com.github.mytv.core.dynamiccolor

import androidx.compose.ui.graphics.toArgb
import org.junit.Assert.assertEquals
import org.junit.Test

class SchemeFactoryTest {
    @Test
    fun colorSchemeUsesLauncherColorRoles() {
        for (style in SchemeStyle.entries) {
            for (contrast in listOf(0.0, 0.5, 1.0)) {
                val colors = SchemeFactory.dark(FIXED_SEED, style, contrast)
                val scheme = SchemeFactory.colorScheme(FIXED_SEED, style, contrast)
                assertEquals(colors.surface, scheme.surface)
                assertEquals(colors.primary, scheme.primary)
                assertEquals(colors.onSurface, scheme.onSurface)
            }
        }
    }

    @Test
    fun defaultSplashSurfaceMatchesXmlFallback() {
        val scheme = SchemeFactory.colorScheme(FIXED_SEED, SchemeStyle.Tonal, 0.0)
        assertEquals(0xFF0F0D12.toInt(), scheme.surface.toArgb())
    }
}

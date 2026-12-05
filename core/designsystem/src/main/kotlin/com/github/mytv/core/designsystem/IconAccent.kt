package com.github.mytv.core.designsystem

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import kotlin.math.max
import kotlin.math.min

/**
 * 图标的主色，用于焦点光晕与应用页背景着色（v4 §03）。
 * 缩到 12×12 后按饱和度加权平均；几乎没有彩色像素时返回 null，调用方用主题色。
 */
object IconAccent {
    private val cache = LruCache<Int, Int>(256)

    fun of(bitmap: Bitmap): Color? {
        val key = System.identityHashCode(bitmap)
        cache.get(key)?.let { return if (it == 0) null else Color(it) }
        val argb = compute(bitmap)
        cache.put(key, argb ?: 0)
        return argb?.let { Color(it) }
    }

    private fun compute(bitmap: Bitmap): Int? {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
        val small = try {
            Bitmap.createScaledBitmap(bitmap, 12, 12, true)
        } catch (_: Throwable) {
            return null
        }
        val pixels = IntArray(144)
        small.getPixels(pixels, 0, 12, 0, 0, 12, 12)
        if (small !== bitmap) small.recycle()
        var r = 0.0
        var g = 0.0
        var b = 0.0
        var weight = 0.0
        for (p in pixels) {
            val a = p ushr 24
            if (a < 128) continue
            val pr = (p shr 16) and 0xFF
            val pg = (p shr 8) and 0xFF
            val pb = p and 0xFF
            val hi = max(pr, max(pg, pb))
            val lo = min(pr, min(pg, pb))
            if (hi < 40) continue
            val sat = (hi - lo) / hi.toDouble()
            val w = sat * sat
            r += pr * w
            g += pg * w
            b += pb * w
            weight += w
        }
        if (weight < 2.0) return null
        return (0xFF shl 24) or
            ((r / weight).toInt().coerceIn(0, 255) shl 16) or
            ((g / weight).toInt().coerceIn(0, 255) shl 8) or
            (b / weight).toInt().coerceIn(0, 255)
    }
}

@Composable
fun rememberIconAccent(bitmap: Bitmap?, fallback: Color): Color =
    remember(bitmap, fallback) { bitmap?.let { IconAccent.of(it) } ?: fallback }

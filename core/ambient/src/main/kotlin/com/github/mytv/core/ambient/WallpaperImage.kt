package com.github.mytv.core.ambient

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.Drawable

/**
 * 「此刻」卡的背景（v4 §3.5）：当前壁纸；读不到时用系统内置壁纸；
 * 都没有（多数电视没有壁纸服务）时画一张离线的渐变图，首屏永不留空。
 */
object WallpaperImage {
    @Volatile
    private var cached: Bitmap? = null

    fun load(context: Context, width: Int, height: Int): Bitmap {
        cached?.takeIf { it.width == width && it.height == height && !it.isRecycled }?.let { return it }
        val drawable = systemWallpaper(context)
        val bitmap = Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        if (drawable != null && drawable.intrinsicWidth > 0 && drawable.intrinsicHeight > 0) {
            val scale = maxOf(
                width.toFloat() / drawable.intrinsicWidth,
                height.toFloat() / drawable.intrinsicHeight,
            )
            val w = (drawable.intrinsicWidth * scale).toInt()
            val h = (drawable.intrinsicHeight * scale).toInt()
            val left = (width - w) / 2
            val top = (height - h) / 2
            drawable.setBounds(left, top, left + w, top + h)
            drawable.draw(canvas)
        } else {
            drawFallback(canvas, width.toFloat(), height.toFloat())
        }
        cached = bitmap
        return bitmap
    }

    private fun systemWallpaper(context: Context): Drawable? {
        val manager = try {
            WallpaperManager.getInstance(context)
        } catch (_: Throwable) {
            null
        } ?: return null
        // 读取当前壁纸在部分版本上需要存储权限；失败时退回内置壁纸（不需要权限）
        return try {
            manager.drawable
        } catch (_: Throwable) {
            null
        } ?: try {
            manager.builtInDrawable
        } catch (_: Throwable) {
            null
        }
    }

    /** 夜色山谷：深蓝到青灰的天空，右上一团暖光。 */
    private fun drawFallback(canvas: Canvas, width: Float, height: Float) {
        val sky = Paint().apply {
            shader = LinearGradient(
                0f, 0f, 0f, height,
                intArrayOf(0xFF1B2A45.toInt(), 0xFF2E4660.toInt(), 0xFF1A2230.toInt()),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, width, height, sky)
        val glow = Paint().apply {
            shader = RadialGradient(
                width * 0.72f, height * 0.28f, width * 0.42f,
                intArrayOf(0x66F2B880, 0x00F2B880),
                null,
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, width, height, glow)
        val ridge = Paint().apply { color = 0xFF121925.toInt(); isAntiAlias = true }
        val path = android.graphics.Path().apply {
            moveTo(0f, height * 0.70f)
            lineTo(width * 0.18f, height * 0.58f)
            lineTo(width * 0.34f, height * 0.66f)
            lineTo(width * 0.55f, height * 0.50f)
            lineTo(width * 0.74f, height * 0.62f)
            lineTo(width, height * 0.54f)
            lineTo(width, height)
            lineTo(0f, height)
            close()
        }
        canvas.drawPath(path, ridge)
    }
}

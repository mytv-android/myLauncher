package com.github.mytv.core.ambient

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.media.ExifInterface
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 桌面壁纸（v3 §07「壁纸」来源，§13 照片壁纸）：
 * 手机上传的壁纸照片或查看页「设为壁纸」的图片（`filesDir/wallpaper`，取最新一张）；
 * 没有照片时是内置程序绘制图。不读系统壁纸（电视上通常没有，或是一张黑图），首屏永不留空。
 */
object WallpaperImage {
    private const val DIR = "wallpaper"
    private const val MAX_PHOTOS = 20
    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp")

    private class Entry(val key: String, val bitmap: Bitmap)

    /** 每个尺寸一份（背景与冻结模糊要的尺寸不同），键里带照片路径与修改时间。 */
    private val cache = HashMap<String, Entry>()

    private val _version = MutableStateFlow(0)

    /** 壁纸换了就加一；背景层、冻结模糊与取色据此重新读取。 */
    val version: StateFlow<Int> = _version.asStateFlow()

    fun photoDirectory(context: Context): File = File(context.filesDir, DIR)

    /** 当前的壁纸照片；没有时为 null（显示内置图）。 */
    fun currentPhoto(context: Context): File? =
        photoDirectory(context).listFiles()
            ?.filter { it.isFile && it.extension.lowercase() in IMAGE_EXTENSIONS }
            ?.maxByOrNull { it.lastModified() }

    /** 来源键：取色缓存（SeedCache）按它区分不同的壁纸。 */
    fun sourceKey(context: Context): String =
        currentPhoto(context)?.let { "wallpaper:${it.name}:${it.lastModified()}" } ?: "wallpaper:builtin"

    /** 把 [source] 复制成新的壁纸照片（查看页「设为壁纸」）。图片无法解码时返回 false。 */
    fun setPhoto(context: Context, source: File): Boolean {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(source.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false
        val extension = source.extension.lowercase().takeIf { it in IMAGE_EXTENSIONS } ?: "jpg"
        val dir = photoDirectory(context).apply { mkdirs() }
        val target = File(dir, "wallpaper-${System.currentTimeMillis()}.$extension")
        return try {
            source.copyTo(target, overwrite = true)
            trim(dir)
            invalidate()
            true
        } catch (_: Exception) {
            target.delete()
            false
        }
    }

    /** 壁纸照片换了（网页上传或「设为壁纸」）。 */
    fun invalidate() {
        synchronized(cache) { cache.clear() }
        _version.value = _version.value + 1
    }

    fun load(context: Context, width: Int, height: Int): Bitmap {
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        val photo = currentPhoto(context)
        val key = photo?.let { "${it.path}:${it.lastModified()}" } ?: "builtin"
        val sizeKey = "${w}x$h"
        synchronized(cache) {
            cache[sizeKey]?.takeIf { it.key == key && !it.bitmap.isRecycled }?.let { return it.bitmap }
        }
        val bitmap = photo?.let { decodeCropped(it, w, h) } ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
            drawBuiltIn(Canvas(it), w.toFloat(), h.toFloat())
        }
        synchronized(cache) { cache[sizeKey] = Entry(key, bitmap) }
        return bitmap
    }

    private fun trim(dir: File) {
        val photos = dir.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() } ?: return
        photos.drop(MAX_PHOTOS).forEach { it.delete() }
    }

    /** 按目标尺寸降采样、按 EXIF 旋转，再居中裁成 [width]×[height]。 */
    private fun decodeCropped(file: File, width: Int, height: Int): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0 ||
            bounds.outWidth.toLong() * bounds.outHeight.toLong() > 100_000_000L
        ) {
            null
        } else {
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= width && bounds.outHeight / (sample * 2) >= height) sample *= 2
            val decoded = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
            decoded?.let { cropTo(rotate(it, exifRotation(file)), width, height) }
        }
    } catch (_: Throwable) {
        null
    }

    private fun exifRotation(file: File): Float = try {
        when (ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
    } catch (_: Exception) {
        0f
    }

    private fun rotate(source: Bitmap, degrees: Float): Bitmap {
        if (degrees == 0f) return source
        val matrix = Matrix().apply { postRotate(degrees) }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
            .also { if (it !== source) source.recycle() }
    }

    private fun cropTo(source: Bitmap, width: Int, height: Int): Bitmap {
        val scale = maxOf(width.toFloat() / source.width, height.toFloat() / source.height)
        val cropW = (width / scale).toInt().coerceIn(1, source.width)
        val cropH = (height / scale).toInt().coerceIn(1, source.height)
        val left = (source.width - cropW) / 2
        val top = (source.height - cropH) / 2
        val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(result).drawBitmap(
            source,
            Rect(left, top, left + cropW, top + cropH),
            Rect(0, 0, width, height),
            Paint(Paint.FILTER_BITMAP_FLAG),
        )
        if (result !== source) source.recycle()
        return result
    }

    /** 夜色山谷：深蓝到青灰的天空，右上一团暖光。 */
    private fun drawBuiltIn(canvas: Canvas, width: Float, height: Float) {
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

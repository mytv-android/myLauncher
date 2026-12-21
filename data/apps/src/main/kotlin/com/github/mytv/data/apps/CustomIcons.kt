package com.github.mytv.data.apps

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import java.io.File

/**
 * 自定义应用图标（v3 §14「手机与电脑」桌面栏的「更换图标」）：存在 `filesDir/icons/<包名>_<类名>.<扩展名>`，
 * 每个组件最多一张。写入或删除后在 `launcher_organizer` 里记一个版本号，[AppsRepository] 据此重新读取。
 */
object CustomIcons {
    private const val DIR = "icons"
    private const val PREFS = "launcher_organizer"
    private const val VERSION_PREFIX = "icon:"
    private val EXTENSIONS = setOf("jpg", "png", "webp", "gif")

    fun directory(context: Context): File = File(context.filesDir, DIR)

    private fun baseName(component: String): String = component.replace('/', '_').replace(':', '_')

    /** 该组件的自定义图标文件；没有时为 null。 */
    fun fileFor(context: Context, component: String): File? {
        val base = baseName(component)
        return EXTENSIONS.asSequence()
            .map { File(directory(context), "$base.$it") }
            .filter { it.isFile }
            .maxByOrNull { it.lastModified() }
    }

    /** 保存新图标（替换同一组件的旧图标，不论扩展名）。 */
    fun save(context: Context, component: String, bytes: ByteArray, extension: String): File {
        val dir = directory(context).apply { mkdirs() }
        val base = baseName(component)
        val target = File(dir, "$base.$extension")
        val temp = File(dir, ".$base.$extension.tmp")
        temp.writeBytes(bytes)
        for (other in EXTENSIONS) {
            if (other != extension) File(dir, "$base.$other").delete()
        }
        if (!temp.renameTo(target)) {
            target.delete()
            temp.renameTo(target)
        }
        bump(context, component)
        return target
    }

    /** 恢复默认图标。 */
    fun delete(context: Context, component: String): Boolean {
        val base = baseName(component)
        var removed = false
        for (extension in EXTENSIONS) {
            if (File(directory(context), "$base.$extension").delete()) removed = true
        }
        bump(context, component)
        return removed
    }

    /** 缓存键的一部分：图标换了就变。 */
    fun versionOf(context: Context, component: String): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(VERSION_PREFIX + component, 0L)

    /** 按 [size]×[size] 居中裁切解码；文件坏了返回 null（调用方退回应用自带图标）。 */
    fun load(file: File, size: Int): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            null
        } else {
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= size && bounds.outHeight / (sample * 2) >= size) sample *= 2
            BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
                ?.let { cropSquare(it, size) }
        }
    } catch (_: Throwable) {
        null
    }

    private fun cropSquare(source: Bitmap, size: Int): Bitmap {
        val side = minOf(source.width, source.height)
        val left = (source.width - side) / 2
        val top = (source.height - side) / 2
        val result = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        Canvas(result).drawBitmap(
            source,
            Rect(left, top, left + side, top + side),
            Rect(0, 0, size, size),
            Paint(Paint.FILTER_BITMAP_FLAG),
        )
        if (result !== source) source.recycle()
        return result
    }

    private fun bump(context: Context, component: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putLong(VERSION_PREFIX + component, System.currentTimeMillis())
            .apply()
    }
}

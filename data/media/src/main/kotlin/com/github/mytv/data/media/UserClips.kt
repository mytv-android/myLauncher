package com.github.mytv.data.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.github.mytv.core.ambient.AmbientClip
import com.github.mytv.core.ambient.AmbientSource
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 自己的视频（v3 §13）：「手机与电脑」网页上传到 `filesDir/ambient/videos` 的影片。
 * 上传完成后取一帧算 keyColor、读出时长，存在本地（UserClip）；环境模式与屏保按它们组成片单。
 */
object UserClips {
    const val DIR = "ambient/videos"
    private const val PREFS = "ambient_user_clips"
    private const val PART_SUFFIX = ".part"
    private const val ANALYZE_TIMEOUT_MS = 10_000L

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "user-clips").apply { isDaemon = true }
    }

    fun directory(context: Context): File = File(context.filesDir, DIR)

    /** 已上传完成的影片，最新的在前；临时文件（`.xxx.part`）不算。 */
    fun files(context: Context): List<File> =
        directory(context).listFiles()
            ?.filter { it.isFile && !it.name.startsWith(".") && !it.name.endsWith(PART_SUFFIX) }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()

    /** 片单，按上传时间从旧到新播放。 */
    fun clips(context: Context): List<AmbientClip> = files(context).reversed().map { file ->
        val info = stored(context, file)
        AmbientClip(
            id = idOf(file),
            url = Uri.fromFile(file).toString(),
            source = AmbientSource.OWN,
            keyColor = info?.first ?: 0,
            localFile = file.absolutePath,
            durationMs = info?.second ?: 0L,
        )
    }

    fun idOf(file: File): String = "own:${file.name}"

    /** 文件名对应的影片；名字里带路径或不存在时为 null。 */
    fun fileOf(context: Context, name: String): File? {
        if (name.isBlank() || name.startsWith(".") || '/' in name || '\\' in name) return null
        return File(directory(context), name).takeIf { it.isFile && !it.name.endsWith(PART_SUFFIX) }
    }

    fun delete(context: Context, name: String): Boolean {
        val file = fileOf(context, name) ?: return false
        if (!file.delete()) return false
        prefs(context).edit().remove(keyOf(file.name)).apply()
        return true
    }

    /** 时长（毫秒）；还没分析过的当场分析。 */
    fun durationMs(context: Context, file: File): Long? =
        (stored(context, file) ?: analyze(context, file))?.second?.takeIf { it > 0 }

    /** 取一帧算 keyColor 并读出时长；最多等 10 秒（部分解析器会卡住）。在后台线程调用。 */
    fun analyze(context: Context, file: File): Pair<Int, Long>? {
        val future = executor.submit<Pair<Int, Long>?> {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(file.absolutePath)
                val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: 0L
                val atUs = (duration * 1_000L / 10).coerceAtMost(5_000_000L)
                val frame = retriever.getFrameAtTime(atUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                val color = frame?.let { averageColor(it) } ?: 0
                frame?.recycle()
                color to duration
            } catch (_: Exception) {
                null
            } finally {
                runCatching { retriever.release() }
            }
        }
        val result = try {
            future.get(ANALYZE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            future.cancel(true)
            null
        } ?: return null
        prefs(context).edit()
            .putString(keyOf(file.name), "${file.length()}:${file.lastModified()}:${result.first}:${result.second}")
            .apply()
        return result
    }

    private fun stored(context: Context, file: File): Pair<Int, Long>? {
        val parts = prefs(context).getString(keyOf(file.name), null)?.split(':') ?: return null
        if (parts.size != 4) return null
        if (parts[0].toLongOrNull() != file.length() || parts[1].toLongOrNull() != file.lastModified()) return null
        val color = parts[2].toIntOrNull() ?: return null
        val duration = parts[3].toLongOrNull() ?: return null
        return color to duration
    }

    private fun keyOf(name: String) = "clip:$name"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun averageColor(bitmap: Bitmap): Int {
        val small = Bitmap.createScaledBitmap(bitmap, 32, 18, true)
        val pixels = IntArray(small.width * small.height)
        small.getPixels(pixels, 0, small.width, 0, 0, small.width, small.height)
        if (small !== bitmap) small.recycle()
        var r = 0L
        var g = 0L
        var b = 0L
        for (color in pixels) {
            r += (color ushr 16) and 0xFF
            g += (color ushr 8) and 0xFF
            b += color and 0xFF
        }
        val n = pixels.size.coerceAtLeast(1)
        return (0xFF shl 24) or ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (b / n).toInt()
    }
}

package com.github.mytv.launcher

import android.content.Context
import androidx.media3.common.util.UnstableApi
import com.github.mytv.core.ambient.AmbientPlaybackController
import com.github.mytv.core.ambient.AmbientSource
import com.github.mytv.core.ambient.AmbientStill
import com.github.mytv.core.ambient.WallpaperImage
import com.github.mytv.data.media.AmbientPlaylist
import com.github.mytv.data.media.AmbientResume
import com.github.mytv.data.media.BingStoredImage
import com.github.mytv.data.media.UserClips
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 环境模式与屏保的来源（v3 §13 片源表）：航拍片单、自己的视频（全部轮播 / 单段循环）、照片（轮播）、
 * 必应每日一图（署名常显）、内置壁纸、信号源画面。按桌面设置把对应内容交给 [AmbientPlaybackController]；
 * 桌面内环境模式与 DreamService 共用。来源没有内容时回到航拍片单。
 */
@UnstableApi
class AmbientSources(
    context: Context,
    private val controller: AmbientPlaybackController,
    private val resume: AmbientResume,
    private val scope: CoroutineScope,
) {
    private val appContext = context.applicationContext
    private var job: Job? = null
    private var photos: List<File> = emptyList()
    private var photoIndex = 0

    init {
        // 视频起播失败（连续 3 段、断网）时用照片或内置壁纸，而不是只剩黑底与时钟
        controller.stillProvider = {
            val (width, height) = screenSize()
            val photo = WallpaperImage.photoOfToday(appContext)?.let { WallpaperImage.decodeCropped(it, width, height) }
            if (photo != null) {
                AmbientStill(AmbientSource.PHOTO, photo)
            } else {
                AmbientStill(AmbientSource.WALLPAPER, WallpaperImage.builtIn(width, height))
            }
        }
    }

    /** 当前来源能用左右键换上一张 / 下一段（屏保中，§13）。 */
    var canStep: Boolean = false
        private set

    /**
     * 按设置开始。[saver] 为 true 时是屏保：信号源画面不作屏保内容，改用航拍片单。
     */
    fun start(values: Map<String, String>, saver: Boolean, bing: List<BingStoredImage>) {
        stop()
        when (sourceOf(values)) {
            AmbientSource.OWN -> if (startOwn(values)) return
            AmbientSource.PHOTO -> if (startPhotos()) return
            AmbientSource.BING -> if (startBing(values, bing)) return
            AmbientSource.WALLPAPER -> {
                startBuiltIn()
                return
            }
            AmbientSource.INPUT -> if (!saver && startInput(values)) return
            AmbientSource.AERIAL -> Unit
        }
        startAerial()
    }

    fun stop() {
        job?.cancel()
        job = null
        canStep = false
    }

    fun previous() = step(-1)

    fun next() = step(1)

    private fun step(delta: Int) {
        val state = controller.state.value
        if (state.source == AmbientSource.PHOTO && photos.size > 1 && state.clip == null) {
            photoIndex = (photoIndex + delta + photos.size) % photos.size
            startSlideshow()
        } else if (delta < 0) {
            controller.previousClip()
        } else {
            controller.nextClip()
        }
    }

    private fun startAerial() {
        val clips = try {
            AmbientPlaylist.load(appContext.assets)
        } catch (_: Exception) {
            emptyList()
        }
        val rotation = resume.rotationFor(clips.map { it.id })
        val selected = clips.filter { it.id in rotation }.ifEmpty { clips }
        controller.setPlaylist(selected, AmbientSource.AERIAL)
        controller.start(resume.resumePoint())
        canStep = selected.size > 1
    }

    private fun startOwn(values: Map<String, String>): Boolean {
        val clips = UserClips.clips(appContext)
        if (clips.isEmpty()) return false
        controller.setPlaylist(clips, AmbientSource.OWN, loopOne = values[KEY_OWN_LOOP] == "one")
        val point = resume.resumePoint()?.takeIf { point -> clips.any { it.id == point.clipId } }
        controller.start(point)
        canStep = clips.size > 1
        return true
    }

    private fun startPhotos(): Boolean {
        val all = WallpaperImage.photos(appContext)
        if (all.isEmpty()) return false
        photos = all
        val today = WallpaperImage.photoOfToday(appContext)
        photoIndex = all.indexOfFirst { it.path == today?.path }.coerceAtLeast(0)
        controller.showStill(AmbientStill(AmbientSource.PHOTO, null))
        canStep = all.size > 1
        startSlideshow()
        return true
    }

    /** 当前照片，之后每 30 秒换下一张（交叉淡入）。 */
    private fun startSlideshow() {
        job?.cancel()
        job = scope.launch {
            while (isActive) {
                val file = photos.getOrNull(photoIndex) ?: return@launch
                val (width, height) = screenSize()
                val bitmap = withContext(Dispatchers.IO) { WallpaperImage.decodeCropped(file, width, height) }
                if (bitmap != null) controller.showStill(AmbientStill(AmbientSource.PHOTO, bitmap))
                if (photos.size < 2) return@launch
                delay(PHOTO_INTERVAL_MS)
                photoIndex = (photoIndex + 1) % photos.size
            }
        }
    }

    private fun startBing(values: Map<String, String>, images: List<BingStoredImage>): Boolean {
        val image = pickBing(values, images) ?: return false
        val file = File(File(appContext.filesDir, BING_DIR), image.fileName)
        if (!file.isFile) return false
        controller.showStill(AmbientStill(AmbientSource.BING, null, image.copyright.ifBlank { null }))
        job = scope.launch {
            val (width, height) = screenSize()
            val bitmap = withContext(Dispatchers.IO) { WallpaperImage.decodeCropped(file, width, height) }
            if (bitmap != null) {
                controller.showStill(AmbientStill(AmbientSource.BING, bitmap, image.copyright.ifBlank { null }))
            } else {
                startBuiltIn()
            }
        }
        return true
    }

    private fun startBuiltIn() {
        val (width, height) = screenSize()
        controller.showStill(AmbientStill(AmbientSource.WALLPAPER, WallpaperImage.builtIn(width, height)))
    }

    private fun startInput(values: Map<String, String>): Boolean {
        val id = inputIdOf(appContext, values) ?: return false
        controller.showInput(id)
        return true
    }

    private fun screenSize(): Pair<Int, Int> {
        val metrics = appContext.resources.displayMetrics
        val width = maxOf(metrics.widthPixels, metrics.heightPixels).coerceIn(1, MAX_WIDTH)
        val height = (width * 9 / 16).coerceAtLeast(1)
        return width to height
    }

    companion object {
        const val KEY_SOURCE = "ambient_source"
        const val KEY_OWN_LOOP = "own_loop"
        const val KEY_PHOTO_ROTATE = "photo_rotate"
        const val KEY_BING_PICK = "bing_pick"
        const val KEY_INPUT = "ambient_input"
        const val BING_LATEST = "latest"
        const val BING_DIR = "bing"
        private const val PHOTO_INTERVAL_MS = 30_000L
        private const val MAX_WIDTH = 1920

        fun sourceOf(values: Map<String, String>): AmbientSource =
            values[KEY_SOURCE]?.let { AmbientSource.fromWire(it) } ?: AmbientSource.AERIAL

        /** 「最新」跟随最新一张；选了某天的图而它已被淘汰（只留 8 张）时也回到最新。 */
        fun pickBing(values: Map<String, String>, images: List<BingStoredImage>): BingStoredImage? {
            val pick = values[KEY_BING_PICK]
            return images.firstOrNull { pick != null && pick != BING_LATEST && it.date == pick } ?: images.firstOrNull()
        }

        /** 选定的信号源；没选或已不存在时用系统列出的第一个。没有信号源时为 null。 */
        fun inputIdOf(context: Context, values: Map<String, String>): String? {
            val inputs = tvInputs(context)
            val chosen = values[KEY_INPUT]
            return inputs.firstOrNull { it.id == chosen }?.id ?: inputs.firstOrNull()?.id
        }

        fun tvInputs(context: Context): List<android.media.tv.TvInputInfo> = try {
            val manager = context.getSystemService(Context.TV_INPUT_SERVICE) as? android.media.tv.TvInputManager
            manager?.tvInputList.orEmpty().filter { !it.isHidden(context) }
        } catch (_: Exception) {
            emptyList()
        }
    }
}

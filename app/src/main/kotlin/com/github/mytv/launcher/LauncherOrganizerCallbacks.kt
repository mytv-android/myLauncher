package com.github.mytv.launcher

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.github.mytv.core.ambient.WallpaperImage
import com.github.mytv.feature.organizer.DefaultOrganizerCallbacks
import com.github.mytv.feature.organizer.OpenRequest
import java.io.File

/**
 * 「手机与电脑」与桌面之间的接线（v3 §14）：推送的图片、视频交给查看页与播放页，
 * 网页上传的壁纸照片换掉桌面壁纸，诊断报告带上真实的帧时间，受限模式按桌面的当前模式。
 *
 * 回调在 NanoHTTPD 的工作线程上执行，碰界面状态的都转到主线程。
 */
class LauncherOrganizerCallbacks(
    context: Context,
    private val model: LauncherModel,
) : DefaultOrganizerCallbacks(context) {
    private val main = Handler(Looper.getMainLooper())

    override fun onOpenFile(request: OpenRequest) {
        main.post { model.openMedia(request) }
    }

    override fun onWallpaperChanged(file: File) {
        WallpaperImage.invalidate()
    }

    /** 儿童 / 长辈模式下网页只显示「下载」目录与推送（§14 存储分级）。 */
    override fun restrictedMode(): Boolean = model.restrictedMode != "off"

    override fun frameTimesMs(): List<Double>? = FrameStats.percentilesMs()
}

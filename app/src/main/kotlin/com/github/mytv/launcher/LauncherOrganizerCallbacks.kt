package com.github.mytv.launcher

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.github.mytv.data.media.UserClips
import com.github.mytv.feature.organizer.DefaultOrganizerCallbacks
import com.github.mytv.feature.organizer.OpenRequest
import java.io.File

/**
 * 「手机与电脑」与桌面之间的接线（v3 §14）：推送的图片、视频交给查看页与播放页，
 * 网页上传的壁纸照片与屏保视频成为环境模式的来源（§13），换了的图标立即上桌，
 * 诊断报告带上真实的帧时间，受限模式按桌面的当前模式。
 *
 * 回调在 NanoHTTPD 的工作线程上执行，碰界面状态的都转到主线程。
 */
class LauncherOrganizerCallbacks(
    private val context: Context,
    private val model: LauncherModel,
) : DefaultOrganizerCallbacks(context) {
    private val main = Handler(Looper.getMainLooper())

    override fun onOpenFile(request: OpenRequest) {
        main.post { model.openMedia(request) }
    }

    /** 照片已是当前壁纸（服务端已登记）；来源切到「照片」。 */
    override fun onWallpaperChanged(file: File) {
        main.post { model.onWallpaperPhotoAdded() }
    }

    /** 图标文件已写好或删掉；应用列表重新读取，取色缓存按新图标的键重算。 */
    override fun onIconChanged(component: String, file: File?) {
        main.post { model.refreshApps() }
    }

    /** 上传完成：先取一帧算 keyColor、读出时长（最多 10 秒），再作为环境模式的来源。 */
    override fun onClipUploaded(file: File) {
        UserClips.analyze(context, file)
        main.post { model.onUserClipAdded() }
    }

    override fun onDesktopContentChanged() {
        main.post { model.onDesktopContentChanged() }
    }

    /** 儿童 / 长辈模式下网页只显示「下载」目录与推送（§14 存储分级）。 */
    override fun restrictedMode(): Boolean = model.restrictedMode != "off"

    override fun frameTimesMs(): List<Double>? = FrameStats.percentilesMs()
}

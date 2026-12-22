package com.github.mytv.launcher

import android.service.dreams.DreamService
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.stringResource
import com.github.mytv.core.ambient.AmbientClock
import com.github.mytv.core.ambient.AmbientPlaybackController
import com.github.mytv.core.ambient.AmbientScreen
import com.github.mytv.core.ambient.AmbientSky
import com.github.mytv.core.ambient.AmbientWeather
import com.github.mytv.core.ambient.FrameGrabGuard
import com.github.mytv.core.designsystem.MyLauncherTheme
import com.github.mytv.core.ambient.AmbientSource
import com.github.mytv.core.ambient.WallpaperImage
import com.github.mytv.data.media.AmbientResume
import com.github.mytv.data.media.BingDailyImage
import com.github.mytv.data.media.HttpBingDownloader
import com.github.mytv.data.media.HttpBingFeed
import com.github.mytv.data.media.SharedPreferencesAmbientResumeStore
import com.github.mytv.data.weather.LunarCalendar
import com.github.mytv.data.weather.LunarText
import com.github.mytv.data.weather.Sky
import com.github.mytv.data.weather.WeatherRepository
import com.github.mytv.data.weather.lookOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class LauncherDreamService : DreamService() {
    private var controller: AmbientPlaybackController? = null
    private var sources: AmbientSources? = null
    private var resume: AmbientResume? = null
    private var weatherRepository: WeatherRepository? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isFullscreen = true
        isInteractive = false
        val resumeStore = AmbientResume(SharedPreferencesAmbientResumeStore(this))
        resume = resumeStore
        val playback = AmbientPlaybackController(
            this,
            FrameGrabGuard(android.os.Build.FINGERPRINT),
            resumeStore.asSink(),
            resumeStore.resumePoint(),
        )
        controller = playback
        playback.playbackEvents = HarnessAmbientPlaybackEvents(
            com.github.mytv.data.harness.PlaybackEventRecorder.get(this),
            com.github.mytv.data.harness.HistoryRepository(this, com.github.mytv.data.harness.HarnessDatabase.get(this)),
            "dream",
        )
        playback.setHostActive(true)
        // 与桌面内屏保相同的来源（「壁纸」页）；信号源画面不作屏保内容
        val values = SettingsStore(this).values.value
        playback.setQuality(
            when (values["ambient_quality"]) {
                "dolby_vision_4k" -> com.github.mytv.core.ambient.AmbientQuality.DOLBY_VISION_4K
                "hevc_4k" -> com.github.mytv.core.ambient.AmbientQuality.HEVC_4K
                else -> com.github.mytv.core.ambient.AmbientQuality.H264_1080P
            },
        )
        WallpaperImage.configure(
            photo = AmbientSources.sourceOf(values) == AmbientSource.PHOTO,
            daily = values[AmbientSources.KEY_PHOTO_ROTATE] == "true",
        )
        val bingImages = runCatching {
            BingDailyImage(
                java.io.File(filesDir, AmbientSources.BING_DIR),
                HttpBingFeed { HttpBingFeed.endpointFor(null) },
                HttpBingDownloader(),
            ).images()
        }.getOrDefault(emptyList())
        sources = AmbientSources(this, playback, resumeStore, scope).also {
            it.start(values, saver = true, bing = bingImages)
        }
        val weather = WeatherRepository(this).also { repo ->
            weatherRepository = repo
            scope.launch { repo.refresh() }
        }
        setContentView(
            ComposeView(this).apply {
                setContent {
                    MyLauncherTheme {
                        val ambient by playback.state.collectAsState()
                        val weatherState by weather.state.collectAsState()
                        val look = weatherState.code?.let { lookOf(it) }
                        val condition = look?.let { stringResource(it.label) } ?: ""
                        val sky = when (look?.sky) {
                            Sky.Clear -> AmbientSky.CLEAR
                            Sky.Partly -> AmbientSky.PARTLY
                            Sky.Overcast -> AmbientSky.OVERCAST
                            Sky.Fog -> AmbientSky.FOG
                            Sky.Rain -> AmbientSky.RAIN
                            Sky.Snow -> AmbientSky.SNOW
                            Sky.Thunder -> AmbientSky.THUNDER
                            null -> AmbientSky.CLEAR
                        }
                        val lunar = remember { LunarCalendar.lunarFor(java.util.Date()) }
                        val state = ambient.copy(
                            clock = AmbientClock(is24h = true),
                            weather = if (weatherState.visible && weatherState.tempC != null && look != null) {
                                AmbientWeather(weatherState.tempC ?: 0, condition, sky)
                            } else {
                                null
                            },
                            lunarText = lunar?.let { LunarText.format(this@LauncherDreamService, it) },
                        )
                        AmbientScreen(
                            state = state,
                            modifier = Modifier,
                            onSurfaceView = { view ->
                                if (view == null) playback.detachSurface() else playback.attachSurface(view)
                            },
                            onExit = { finish() },
                            onPreviousClip = { sources?.previous() },
                            onNextClip = { sources?.next() },
                        )
                    }
                }
            },
        )
    }

    override fun onDreamingStopped() {
        resume?.let { store ->
            controller?.state?.value?.clip?.let { clip ->
                store.saveOnLeave(clip.id, controller?.state?.value?.positionMs ?: 0L)
            }
        }
        sources?.stop()
        sources = null
        controller?.setHostActive(false)
        controller?.release()
        controller = null
        scope.cancel()
        super.onDreamingStopped()
    }
}

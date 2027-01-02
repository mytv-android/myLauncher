package com.github.mytv.launcher

import android.app.ActivityManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.provider.Settings
import android.text.format.DateFormat
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.AndroidUiDispatcher
import com.github.mytv.core.ambient.AmbientPlaybackController
import com.github.mytv.core.ambient.AmbientPlayerStatus
import com.github.mytv.core.ambient.AmbientQuality
import com.github.mytv.core.ambient.AmbientState
import com.github.mytv.core.ambient.BackdropOverride
import com.github.mytv.core.ambient.BackdropSource
import com.github.mytv.core.ambient.FrameGrabGuard
import com.github.mytv.core.ambient.FrozenBlurGenerator
import com.github.mytv.core.designsystem.ArtworkLoader
import com.github.mytv.core.designsystem.FrozenBackdrop
import com.github.mytv.core.designsystem.LauncherColors
import com.github.mytv.core.dynamiccolor.FIXED_SEED
import com.github.mytv.core.dynamiccolor.RoomSeedCache
import com.github.mytv.core.dynamiccolor.SchemeStyle
import com.github.mytv.core.dynamiccolor.SeedExtractor
import com.github.mytv.core.dynamiccolor.SeedResult
import com.github.mytv.core.dynamiccolor.SourceKey
import com.github.mytv.core.dynamiccolor.ThemeController
import com.github.mytv.core.glass.DeviceTier
import com.github.mytv.core.glass.GlassTier
import com.github.mytv.core.glass.blurRegionCount
import com.github.mytv.core.glass.resolveGlassTier
import com.github.mytv.core.tvfocus.FocusEntry
import com.github.mytv.core.tvfocus.TvFocusState
import com.github.mytv.core.update.UpdateInstallStage
import com.github.mytv.core.update.UpdateManager
import com.github.mytv.core.update.UpdateState
import com.github.mytv.core.update.UpdateSupport
import com.github.mytv.data.apps.AppEntry
import com.github.mytv.data.apps.AppPrefsRepository
import com.github.mytv.data.apps.AppsRepository
import com.github.mytv.data.apps.Folder
import com.github.mytv.data.channels.ChannelApproval
import com.github.mytv.data.channels.ChannelEntry
import com.github.mytv.data.channels.ChannelProgram
import com.github.mytv.data.channels.ChannelRepository
import com.github.mytv.data.channels.WatchNextEntry
import com.github.mytv.data.channels.WatchNextRepository
import com.github.mytv.data.channels.WatchlistRepository
import com.github.mytv.core.ambient.AmbientSource
import com.github.mytv.core.ambient.WallpaperImage
import com.github.mytv.data.media.UserClips
import com.github.mytv.feature.settings.AMBIENT_IDLE_CHOICES
import com.github.mytv.feature.settings.SAVER_IDLE_CHOICES
import com.github.mytv.feature.settings.WallpaperPageState
import com.github.mytv.feature.settings.WallpaperTags
import com.github.mytv.data.media.BingDailyImage
import com.github.mytv.data.media.BingStoredImage
import com.github.mytv.data.media.HttpBingDownloader
import com.github.mytv.data.media.HttpBingFeed
import com.github.mytv.data.media.AmbientResume
import com.github.mytv.data.media.SharedPreferencesAmbientResumeStore
import com.github.mytv.data.restricted.PinVerifyResult
import com.github.mytv.data.restricted.RestrictedMode
import com.github.mytv.data.restricted.RestrictedRepository
import com.github.mytv.data.series.SeriesRepository
import com.github.mytv.data.widgets.WidgetBinding
import com.github.mytv.data.widgets.WidgetState
import com.github.mytv.data.widgets.WidgetsRepository
import com.github.mytv.data.weather.LunarCalendar
import com.github.mytv.data.weather.LunarText
import com.github.mytv.data.weather.WeatherRepository
import com.github.mytv.data.weather.WeatherState
import com.github.mytv.data.weather.is24h
import com.github.mytv.feature.apps.AppsGridItem
import com.github.mytv.feature.organizer.InstallCardState
import com.github.mytv.feature.organizer.OrganizerState
import com.github.mytv.feature.organizer.PhoneOrganizerServer
import com.github.mytv.feature.widgets.WidgetsUiState
import com.github.mytv.launcher.update.InstallStatusReceiver
import com.github.mytv.feature.home.HeroItem
import com.github.mytv.feature.home.HomeItem
import com.github.mytv.feature.home.HomeRowData
import com.github.mytv.feature.home.MomentHero
import com.github.mytv.feature.home.homeLayout
import com.github.mytv.feature.harness.HarnessPages
import com.github.mytv.data.weather.lookOf
import android.content.pm.PackageManager
import androidx.compose.runtime.snapshotFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext

private const val WEATHER_VISIBLE_MS = 3L * 60 * 60 * 1000
private const val PERMISSION_READ_TV_LISTINGS = "android.permission.READ_TV_LISTINGS"
private const val KEY_RECENT_APP = "last_app"

/** 「壁纸」页的设置键：变了要重算静态壁纸与页面。 */
private val WALLPAPER_KEYS = listOf(
    AmbientSources.KEY_SOURCE,
    AmbientSources.KEY_PHOTO_ROTATE,
    AmbientSources.KEY_BING_PICK,
    AmbientSources.KEY_OWN_LOOP,
    AmbientSources.KEY_INPUT,
    "ambient_idle_s",
    "saver_idle_s",
)
private const val PREVIEW_W = 640
private const val PREVIEW_H = 360

private val SYSTEM_PACKAGES = setOf(
    "com.android.systemui",
    "com.android.tv.settings",
    "com.android.settings",
    "com.google.android.tv.settings",
    "com.android.providers.tv",
    "android",
)

data class MenuRequest(
    val app: AppEntry,
    val folderId: String?,
)

data class RowSnapshot(
    val id: String,
    val items: List<String>,
)

data class FolderSnapshot(
    val id: String,
    val name: String,
    val apps: List<String>,
)

data class FocusSnapshot(
    val tag: String,
    val rowId: String?,
    val index: Int?,
)

data class ThemeSnapshot(
    val seed: Int,
    val sourceKey: String,
    val style: String,
    val contrast: Double,
    val transitioning: Boolean,
    val roles: LauncherColors,
)

data class LauncherSnapshot(
    val page: String,
    val overlay: String?,
    val mode: String,
    val focus: FocusSnapshot?,
    val heroVisible: Boolean,
    val heroIndex: Int?,
    val heroKey: String?,
    /** v4：`content`（精选）或 `moment`（「此刻」卡）；没有 Hero 时为 null。 */
    val heroKind: String? = null,
    /** v4 §4.1：READ_TV_LISTINGS 是否已授予。 */
    val tvListingsGranted: Boolean = false,
    val rows: List<RowSnapshot>,
    val approvals: List<ChannelApproval> = emptyList(),
    /** 已发现的可信系列应用直连包名；发现时已做证书校验，协议版本为 1。 */
    val series: List<String> = emptyList(),
    val watchlist: List<String>,
    val hiddenApps: List<String>,
    val folders: List<FolderSnapshot>,
    val clockIs24h: Boolean,
    val dateText: String = "",
    val lunarText: String = "",
    val weatherVisible: Boolean = false,
    val weatherTempC: Int? = null,
    val weatherCode: Int? = null,
    val weatherCity: String? = null,
    val restrictedMode: String = "off",
    val restrictedRemaining: Long = 0,
    val restrictedHasPin: Boolean = false,
    val restrictedPinLockedUntil: Long = 0,
    val restrictedUnlockedUntil: Long = 0,
    val organizerToken: String = "",
    val widgetsRevision: Int = 0,
    val theme: ThemeSnapshot = ThemeSnapshot(
        seed = FIXED_SEED,
        sourceKey = "fixed",
        style = "tonal",
        contrast = 0.0,
        transitioning = false,
        roles = LauncherColors.Default,
    ),
    val glassTier: String = "T3",
    val blurRegions: Int = 0,
    val deviceTier: String = "mid",
    val frozenBlurBytes: Long = 0,
) {
    companion object {
        val EMPTY = LauncherSnapshot(
            page = "home",
            overlay = null,
            mode = "browse",
            focus = null,
            heroVisible = false,
            heroIndex = null,
            heroKey = null,
            rows = emptyList(),
            watchlist = emptyList(),
            hiddenApps = emptyList(),
            folders = emptyList(),
            clockIs24h = true,
        )
    }
}

private const val HERO_MAX = 5
private const val HERO_AUTO_MS = 9_000L

/**
 * @param resumeSession 活动是从保存的状态重建的（进程在后台被回收、配置变化）。只有这时才恢复上次的页面与焦点；
 * 全新启动（开机、强行停止后再启动）总是从主页开始。
 */
class LauncherModel(context: Context, private val resumeSession: Boolean = false) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + AndroidUiDispatcher.CurrentThread)
    private val appsRepo = AppsRepository(appContext)
    private val seriesRepo = SeriesRepository(appContext)
    private val channelsRepo = WatchNextRepository(appContext, seriesRepo)
    val channelRepo = ChannelRepository(appContext, seriesRepo)
    private val watchlistRepo = WatchlistRepository(appContext)
    private val prefsRepo = AppPrefsRepository(appContext)
    private val settings = SettingsStore(appContext)
    private val seedExtractor = SeedExtractor(RoomSeedCache(appContext))
    private val artworkLoader = ArtworkLoader(appContext)
    private val frozenGenerator = FrozenBlurGenerator(appContext)
    private val weatherRepo = WeatherRepository(appContext)
    private val restrictedRepo = RestrictedRepository(appContext)
    internal val organizerServer = PhoneOrganizerServer(
        appContext,
        callbacks = LauncherOrganizerCallbacks(appContext, this),
        apiExtension = com.github.mytv.feature.organizer.OrganizerApiExtension { session, uri, method, _ ->
            harnessApi.handle(session, uri, method)
        },
    )
    val harness by lazy(LazyThreadSafetyMode.NONE) {
        LauncherHarnessController(appContext, this, scope)
    }
    private val harnessApi by lazy(LazyThreadSafetyMode.NONE) { HarnessRemoteApi(harness) }
    private val updateManager = UpdateManager(
        appContext,
        Intent(appContext, InstallStatusReceiver::class.java)
            .setAction(InstallStatusReceiver.ACTION_INSTALL_STATUS),
    )
    val widgetsRepository: WidgetsRepository = WidgetsHolder.get(appContext)
    private val ambientResume = AmbientResume(SharedPreferencesAmbientResumeStore(appContext))
    private val ambientController = AmbientPlaybackController(
        appContext,
        FrameGrabGuard(Build.FINGERPRINT),
        ambientResume.asSink(),
        ambientResume.resumePoint(),
    )
    var ambientState by mutableStateOf(ambientController.state.value)
        private set

    /** 环境模式与屏保按「壁纸」页的来源放内容（§13）。 */
    private val ambientSources = AmbientSources(appContext, ambientController, ambientResume, scope)

    val focus = TvFocusState()
    val theme = ThemeController(scope)

    var settingsValues by mutableStateOf<Map<String, String>>(emptyMap())
        private set
    var deviceTier by mutableStateOf(DeviceTier.Mid)
        private set
    var glassTier by mutableStateOf(GlassTier.T3)
        private set
    var highContrastFocus by mutableStateOf(false)
        private set
    var homeReset by mutableStateOf(false)
    var homeRequestVersion by mutableIntStateOf(0)
        private set

    /** HOME 请求后短暂抑制 Tab 的停留自动切换，避免焦点过渡期间把页面切走。 */
    var tabSwitchSuppressedUntil = 0L
        private set
    var idleMode by mutableStateOf<String?>(null)
        private set
    var channelEntries by mutableStateOf<List<ChannelEntry>>(emptyList())
        private set
    var channelPrograms by mutableStateOf<Map<String, List<ChannelProgram>>>(emptyMap())
        private set
    var channelApprovals by mutableStateOf<List<ChannelApproval>>(emptyList())
        private set

    /** 已发现且证书可信的系列应用直连（状态接口 `series`）。 */
    private var seriesPackages by mutableStateOf<List<String>>(emptyList())
    var programMenu by mutableStateOf<ChannelProgram?>(null)
        private set
    var backdropSource by mutableStateOf<BackdropSource>(BackdropSource.None)
        private set
    var frozenBackdrop by mutableStateOf<FrozenBackdrop?>(null)
        private set

    private val seedMemory = HashMap<String, SeedResult>()
    private var themeFocusJob: Job? = null
    private var backdropJob: Job? = null
    private var frozenJob: Job? = null
    private val _settingsReady = MutableStateFlow(false)
    val settingsReady = _settingsReady.asStateFlow()
    private var settingsLoaded = false
    private var wallpaperSeed: Int? = null
    private var runtimeGlassCap: GlassTier? = null

    var page by mutableStateOf("home")
        private set
    var overlay by mutableStateOf<String?>(null)
        private set

    /** Set by the host Activity: asks for ACCESS_LOCAL_NETWORK when the organizer page opens. */
    var localNetworkRequester: (() -> Unit)? = null

    /** Set by the host Activity: asks for READ_TV_LISTINGS (v4 §4.1). */
    var tvListingsRequester: (() -> Unit)? = null

    /** 读取频道与节目的权限（v4 §4.1）。 */
    var tvListingsGranted by mutableStateOf(readTvListingsGranted())
        private set

    /** 有 TvProvider（API 26+ 且 authority 存在）时，管理频道页显示权限行。 */
    private val tvProviderPresent: Boolean by lazy { channelRepo.tvProviderPresent() }

    private val recentPrefs = appContext.getSharedPreferences("launcher_recent", Context.MODE_PRIVATE)

    private val bing = BingDailyImage(
        java.io.File(appContext.filesDir, "bing"),
        HttpBingFeed { HttpBingFeed.endpointFor(settingsValues["bing_base_url"]) },
        HttpBingDownloader(),
    )

    /** 必应每日一图（v3 §13）：选定的一张（默认最新）的文件 URI 与 copyright。 */
    var bingImage by mutableStateOf<Pair<String, String>?>(null)
        private set

    /** 本机保存的必应图（最多 8 张，最新的在前）。 */
    private var bingImages: List<BingStoredImage> = emptyList()

    /** 「壁纸」页（桌面设置）。 */
    var settingsWallpaperOpen by mutableStateOf(false)
        private set
    var wallpaperPage by mutableStateOf(com.github.mytv.feature.settings.WallpaperPageState())
        private set
    private var wallpaperPageJob: Job? = null

    /** 最近从桌面打开的应用（「此刻」卡的「打开「X」」）。 */
    var recentPackage by mutableStateOf(recentPrefs.getString(KEY_RECENT_APP, null))
        private set
    var apps by mutableStateOf<List<AppEntry>>(emptyList())
        private set
    var continueItems by mutableStateOf<List<WatchNextEntry>>(emptyList())
        private set
    var watchlistEntries by mutableStateOf<List<WatchNextEntry>>(emptyList())
        private set
    var hiddenApps by mutableStateOf<Set<String>>(emptySet())
        private set
    var folders by mutableStateOf<List<Folder>>(emptyList())
        private set
    var widgetBindings by mutableStateOf<List<WidgetBinding>>(emptyList())
        private set
    var menuRequest by mutableStateOf<MenuRequest?>(null)
        private set
    var folderPickStage by mutableStateOf("folders")
        private set
    var folderOpenId by mutableStateOf<String?>(null)
        private set
    var settingsHiddenExpanded by mutableStateOf(false)
        private set
    var settingsUpdateOpen by mutableStateOf(false)
        private set
    val updateSupported: Boolean = UpdateSupport.isSupported()
    var updateState by mutableStateOf(UpdateState())
        private set
    var clockText by mutableStateOf("")
        private set
    var clockIs24h by mutableStateOf(true)
        private set
    var dateText by mutableStateOf("")
        private set
    var lunarText by mutableStateOf("")
        private set
    var weatherVisible by mutableStateOf(false)
        private set
    var weatherTempC by mutableStateOf<Int?>(null)
        private set
    var weatherCode by mutableStateOf<Int?>(null)
        private set
    var weatherIsDay by mutableStateOf(true)
        private set
    var weatherCity by mutableStateOf<String?>(null)
        private set
    private var weatherUpdatedAt = 0L
    var restrictedMode by mutableStateOf("off")
        private set
    var restrictedAllowed by mutableStateOf<Set<String>>(emptySet())
        private set
    var restrictedRemaining by mutableStateOf(0L)
        private set
    var restrictedHasPin by mutableStateOf(false)
        private set
    var restrictedPinLockedUntil by mutableStateOf(0L)
        private set
    var restrictedUnlockedUntil by mutableStateOf(0L)
        private set
    var pinInput by mutableStateOf("")
        private set
    var pinWrong by mutableStateOf(false)
        private set
    var tvInputs by mutableStateOf<List<android.media.tv.TvInputInfo>>(emptyList())
        private set
    var organizerState by mutableStateOf(organizerServer.state.value)
        private set
    var installCard by mutableStateOf(organizerServer.installManager.state.value)
        private set
    var widgetsUiState by mutableStateOf(WidgetsUiState())
        private set
    private var widgetColorJob: Job? = null
    private var organizerOrigin = "settings"
    var restored by mutableStateOf(false)
        private set
    var uiReady by mutableStateOf(false)
        private set
    var initialFocusApplied by mutableStateOf(false)
        private set
    var appsLoaded by mutableStateOf(false)
        private set
    var channelsLoaded by mutableStateOf(false)
        private set
    /** 频道与节目（Hero 的第一来源）第一次读完。 */
    var channelRowsLoaded by mutableStateOf(false)
        private set
    var userActionVersion by mutableIntStateOf(0)
        private set
    var restoreFocusPending by mutableStateOf(false)
        private set

    private var savedFocus: String? = null
    private var restoredPage: String? = null
    private var lastInteraction = System.currentTimeMillis()
    private var kidsLockRaised = false
    private var homeRequested = false
    private var usedSavedFocus = false
    private var homeFocusPending = true
    private var overlayReturnTag: String? = null
    private var lastStableTag: String? = null
    private var persistJob: Job? = null

    /**
     * Hero 精选（PLAN 第 3 节第 1 条）：每个已批准频道取权重最高的 1 个节目，按频道在主页的顺序，
     * 最多 5 个；不足时用继续观看的前几项补足；两者都没有时为空，主页从第一个内容行开始。
     */
    private val heroItemsState = derivedStateOf { buildHeroItems() }
    val heroItems: List<HeroItem>
        get() = heroItemsState.value

    /** 当前精选的序号；列表变短时按末项显示。 */
    var heroIndex by mutableIntStateOf(0)
        private set
    private var heroSwitchedAt = 0L

    val hero: HeroItem?
        get() {
            val items = heroItems
            if (items.isEmpty()) return null
            return items[heroIndex.coerceIn(0, items.lastIndex)]
        }

    val heroInWatchlist: Boolean
        get() {
            val item = hero ?: return false
            return watchlistEntries.any { it.watchlistKey == item.entry.watchlistKey }
        }

    private fun buildHeroItems(): List<HeroItem> {
        if (restrictedMode == "kids" || restrictedMode == "elders") return emptyList()
        val out = ArrayList<HeroItem>(HERO_MAX)
        val seen = HashSet<String>()
        for (channel in channelEntries) {
            if (out.size >= HERO_MAX) break
            if (!channel.approved) continue
            // 同权重时保留频道里的原有顺序
            val best = channelPrograms[channel.rowId].orEmpty().maxByOrNull { it.weight } ?: continue
            if (!seen.add("${best.packageName}:${best.internalId.ifEmpty { "#${best.id}" }}")) continue
            out += HeroItem(
                key = best.tag,
                entry = best.asWatchEntry(),
                source = channel.title,
                badge = appOf(best.packageName)?.icon,
                fromChannel = true,
                genre = best.genre,
                releaseDate = best.releaseDate,
                program = best,
            )
        }
        for (entry in continueItems) {
            if (out.size >= HERO_MAX) break
            if (!seen.add("${entry.packageName}:${entry.internalProviderId.ifEmpty { "#${entry.id}" }}")) continue
            val app = appOf(entry.packageName)
            out += HeroItem(
                key = entry.key,
                entry = entry,
                source = app?.label.orEmpty(),
                badge = app?.icon,
                fromChannel = false,
            )
        }
        return out
    }

    private fun ChannelProgram.asWatchEntry() = WatchNextEntry(
        packageName = packageName,
        internalProviderId = internalId,
        id = id,
        title = title,
        posterArtUri = posterArtUri,
        intentUri = intentUri,
        durationMillis = durationMillis,
        playbackPositionMillis = playbackPositionMillis,
        type = type,
        seasonNumber = seasonNumber,
        episodeNumber = episodeNumber,
        lastEngagementTimeMillis = lastEngagementTimeMillis,
        description = description,
    )

    fun appOf(packageName: String): AppEntry? = apps.firstOrNull { it.packageName == packageName }

    /**
     * 「此刻」卡（v4 §3.5）：没有精选时的 Hero。时钟，下面一行日期 · 农历 · 天气；
     * 按钮「打开「最近打开的应用」」与「环境模式」。长辈模式不显示 Hero。
     */
    val momentHero: MomentHero?
        get() {
            if (restrictedMode == "elders" || heroItems.isNotEmpty()) return null
            val weather = if (weatherVisible && weatherTempC != null) {
                val label = weatherCode?.let { lookOf(it) }?.let { appContext.getString(it.label) }
                listOfNotNull(label, "$weatherTempC°").joinToString(" ")
            } else {
                null
            }
            val recent = recentPackage?.let { appOf(it) }?.takeIf {
                it.tag !in hiddenApps && (restrictedMode == "off" || it.packageName in restrictedAllowed)
            }
            return MomentHero(
                clock = clockText,
                dateLine = listOfNotNull(dateText, lunarText, weather).filter { it.isNotBlank() }.joinToString(" · "),
                openLabel = recent?.label,
                credit = if (staticWallpaperIsBing()) bingImage?.second?.takeIf { it.isNotBlank() } else null,
            )
        }

    /** Hero 的按钮，从左到右；第一个是主按钮（HOME 与 BACK 的落点）。 */
    fun heroButtonTags(): List<String> {
        if (restrictedMode == "elders") return emptyList()
        if (hero != null) return listOf("hero:play", "hero:watchlist")
        val moment = momentHero ?: return emptyList()
        return listOfNotNull(if (moment.openLabel != null) "hero:open" else null, "hero:ambient")
    }

    fun heroPrimaryTag(): String? = heroButtonTags().firstOrNull()

    fun openRecentApp() {
        val pkg = recentPackage ?: return
        appOf(pkg)?.let { launchApp(it) }
    }

    private fun noteRecent(pkg: String?) {
        if (pkg.isNullOrEmpty() || pkg == appContext.packageName) return
        if (recentPackage != pkg) {
            recentPackage = pkg
            recentPrefs.edit().putString(KEY_RECENT_APP, pkg).apply()
        }
    }

    private fun readTvListingsGranted(): Boolean =
        Build.VERSION.SDK_INT >= 26 &&
            appContext.checkSelfPermission(PERMISSION_READ_TV_LISTINGS) == PackageManager.PERMISSION_GRANTED

    /** 管理频道页是否显示「频道与节目」权限行。 */
    fun tvListingsApplicable(): Boolean = tvProviderPresent

    fun requestTvListings() {
        tvListingsRequester?.invoke()
    }

    /** 回到前台或权限对话框返回后调用：刚授予时立即重读频道与继续观看（v4 §4.1）。 */
    fun recheckTvListings() {
        val now = readTvListingsGranted()
        if (now == tvListingsGranted) return
        tvListingsGranted = now
        if (now) {
            channelRepo.onPermissionChanged()
            channelsRepo.onPermissionChanged()
            if (page == "channels" && focus.current?.tag == "channels:perm") {
                // 「允许」按钮随授予消失；频道是异步重读的，读到后焦点落到第一个频道，
                // 不先退到顶栏（停在 Tab 上会切页）。5 秒内仍没有频道才回到「主页」Tab。
                // 按钮消失时 Compose 会把焦点交给顶栏第一项；用户这期间没按键，就仍由这里落焦点
                val version = userActionVersion
                scope.launch {
                    val first = withTimeoutOrNull(5_000L) {
                        snapshotFlow { manageChannels().firstOrNull() }.filterNotNull().first()
                    }
                    if (page != "channels" || userActionVersion != version) return@launch
                    focus.request(first?.let { "channels:${it.packageName}:${it.key}" } ?: "nav:home")
                }
            }
        }
    }

    /**
     * 方向键切换精选：[delta] 为 ±1，到两端不循环（§09）。切换成功返回 true。
     */
    fun stepHero(delta: Int): Boolean {
        val items = heroItems
        if (items.size < 2) return false
        val current = heroIndex.coerceIn(0, items.lastIndex)
        val next = current + delta
        if (next !in items.indices) return false
        showHero(next)
        return true
    }

    private fun showHero(index: Int) {
        heroIndex = index
        heroSwitchedAt = System.currentTimeMillis()
        val tag = focus.current?.tag ?: return
        if (!tag.startsWith("hero:")) return
        // 背景交叉淡入、主题跟随新的精选；不经过焦点停留延迟
        updateBackdropForTag(tag)
        scope.launch { applyThemeForTag(tag, animate = true) }
    }

    /** 焦点停在 Hero、界面在前台且 9 秒没有操作时，自动切到下一个精选（末项之后回到第一个）。 */
    private suspend fun heroLoop() {
        while (true) {
            delay(1_000L)
            val items = heroItems
            if (!hostResumed || items.size < 2 || page != "home" || overlay != null || idleMode != null) continue
            if (focus.current?.tag?.startsWith("hero:") != true) continue
            val now = System.currentTimeMillis()
            if (now - maxOf(lastInteraction, heroSwitchedAt) < HERO_AUTO_MS) continue
            showHero((heroIndex.coerceIn(0, items.lastIndex) + 1) % items.size)
        }
    }

    private var hostResumed = false

    fun onHostResumed() {
        hostResumed = true
        lastInteraction = System.currentTimeMillis()
        // 用户可能刚在「安装未知应用」页面里打开了开关，回来无条件重试一次
        organizerServer.installManager.retryAfterSettings()
        updateManager.retryAfterSettings()
        updateManager.onAppForeground()
    }

    fun onHostPaused() {
        hostResumed = false
        lastInteraction = System.currentTimeMillis()
        updateManager.onAppPaused()
    }

    init {
        ambientController.playbackEvents = HarnessAmbientPlaybackEvents(
            com.github.mytv.data.harness.PlaybackEventRecorder.get(appContext),
            com.github.mytv.data.harness.HistoryRepository(appContext, com.github.mytv.data.harness.HarnessDatabase.get(appContext)),
            "ambient",
        )
        com.github.mytv.launcher.config.RestrictedConfigEvents.onPinCleared = {
            refreshRestricted(resetQuota = false)
        }
        maybeLaunchBootTarget()
        scope.launch {
            appsRepo.apps.collect {
                apps = it
                refreshSearchAvailability()
            }
        }
        refreshSearchAvailability()
        scope.launch {
            appsRepo.loaded.collect { appsLoaded = it }
        }
        scope.launch {
            channelsRepo.items.collect { continueItems = it }
        }
        scope.launch {
            channelRepo.channels.collect { channelEntries = it }
        }
        scope.launch {
            channelRepo.programs.collect { channelPrograms = it }
        }
        scope.launch {
            channelRepo.approvals.collect { channelApprovals = it }
        }
        scope.launch {
            seriesRepo.providers.collect { list -> seriesPackages = list.map { it.packageName }.distinct().sorted() }
        }
        scope.launch {
            channelsRepo.loaded.collect { channelsLoaded = it }
        }
        scope.launch {
            channelRepo.loaded.collect { channelRowsLoaded = it }
        }
        scope.launch {
            watchlistRepo.entries.collect { watchlistEntries = it }
        }
        scope.launch { bingLoop() }
        scope.launch {
            // 壁纸照片换了（网页上传、查看页「设为壁纸」）：背景、冻结模糊与「壁纸」取色跟着换
            com.github.mytv.core.ambient.WallpaperImage.version.collect { version ->
                if (version == 0) return@collect
                onStaticWallpaperChanged()
                if (settingsWallpaperOpen) refreshWallpaperPage()
            }
        }
        scope.launch {
            // Hero 态的背景是当前精选的海报或壁纸（v4 §3.6）：精选换了、来源刚读到时跟着换
            snapshotFlow { Pair(page, heroBackdrop()) }.collect {
                updateBackdropForTag(focus.current?.tag ?: "nav:home")
            }
        }
        scope.launch {
            prefsRepo.hiddenApps.collect { hiddenApps = it }
        }
        scope.launch {
            prefsRepo.folders.collect { folders = it }
        }
        scope.launch {
            widgetsRepository.bindings.collect { widgetBindings = it }
        }
        scope.launch {
            val (persistedPage, tag) = if (resumeSession) prefsRepo.readPageFocus() else null to null
            if (!homeRequested && persistedPage != null && persistedPage in setOf(
                    "home", "apps", "widgets", "settings", HarnessPages.MINE, HarnessPages.CHAT,
                    HarnessPages.SESSIONS, HarnessPages.ENDPOINTS, HarnessPages.PRIVACY, HarnessPages.MCP,
                )) {
                page = persistedPage
                if (isRemotePage(page)) startOrganizerService()
            }
            restoredPage = page
            savedFocus = tag
            restoreFocusPending = tag != null
            restored = true
            uiReady = true
        }
        theme.onTransitionStart = { StateHub.incrementThemeTransition() }
        scope.launch {
            settings.values.collect { values ->
                val previousSource = settingsValues["color_source"]
                val previousStyle = settingsValues["scheme_style"]
                val previousContrast = settingsValues["contrast"]
                val previousGlass = settingsValues["glass_tier"]
                val previousCity = settingsValues["weather_city"]
                val previousWeatherBase = settingsValues["weather_base_url"]
                val previousRestrictedMode = settingsValues["restricted_mode"]
                val previousRestrictedAllowed = settingsValues["restricted_allowed"]
                val previousQuota = settingsValues["kids_quota_s"]
                val previousPin = settingsValues["pin"]
                val previousUpdateUrl = settingsValues["update_url"]
                val previousUpdateMirror = settingsValues["update_mirror"]
                val previousBingBase = settingsValues["bing_base_url"]
                val previousWallpaper = WALLPAPER_KEYS.map { settingsValues[it] }
                settingsValues = values
                applyAmbientQuality(values["ambient_quality"] ?: "h264_1080p")
                WallpaperImage.configure(
                    photo = AmbientSources.sourceOf(values) == AmbientSource.PHOTO,
                    daily = values[AmbientSources.KEY_PHOTO_ROTATE] == "true",
                )
                if (settingsLoaded && previousWallpaper != WALLPAPER_KEYS.map { values[it] }) {
                    publishBing(bingImages)
                    onStaticWallpaperChanged()
                    refreshWallpaperPage()
                }
                highContrastFocus = values["high_contrast_focus"] == "true"
                deviceTier = when (values["device_tier"]) {
                    "low" -> DeviceTier.Low
                    "mid" -> DeviceTier.Mid
                    "high" -> DeviceTier.High
                    else -> detectDeviceTier(appContext)
                }
                if (previousGlass != values["glass_tier"]) runtimeGlassCap = null
                val resolvedTier = resolveGlassTier(values["glass_tier"] ?: "auto", deviceTier, Build.VERSION.SDK_INT)
                val nextTier = if (runtimeGlassCap == GlassTier.T2 && resolvedTier == GlassTier.T1) GlassTier.T2 else resolvedTier
                val tierChanged = nextTier != glassTier
                glassTier = nextTier
                if (tierChanged) refreshFrozen()
                if (settingsLoaded &&
                    (previousSource != values["color_source"] ||
                        previousStyle != values["scheme_style"] ||
                        previousContrast != values["contrast"])
                ) {
                    applyCurrentTheme(animate = false)
                }
                if (settingsLoaded &&
                    (previousCity != values["weather_city"] || previousWeatherBase != values["weather_base_url"])
                ) {
                    scope.launch { weatherRepo.refresh() }
                }
                if (settingsLoaded && previousBingBase != values["bing_base_url"]) {
                    scope.launch { refreshBing(force = true) }
                }
                if (settingsLoaded && previousUpdateUrl != values["update_url"]) {
                    updateManager.onUrlChanged(values["update_url"] ?: UpdateManager.DEFAULT_UPDATE_URL)
                }
                if (settingsLoaded && previousUpdateMirror != values["update_mirror"]) {
                    updateManager.onMirrorChanged(values["update_mirror"] ?: UpdateManager.DEFAULT_MIRROR)
                }
                if (settingsLoaded) {
                    refreshRestricted(
                        resetQuota = previousRestrictedMode != values["restricted_mode"] ||
                            previousQuota != values["kids_quota_s"],
                    )
                } else {
                    refreshRestricted(resetQuota = true)
                }
                if (!settingsLoaded) {
                    val style = SchemeStyle.fromKey(values["scheme_style"] ?: "tonal")
                    val contrast = (values["contrast"] ?: "0").toDoubleOrNull() ?: 0.0
                    runCatching { theme.initialize(FIXED_SEED, "fixed", style, contrast) }
                    settingsLoaded = true
                    _settingsReady.value = true
                }
            }
        }
        scope.launch {
            BackdropOverride.state.collect { override ->
                if (override != null) {
                    backdropSource = override
                    refreshFrozen()
                } else {
                    updateBackdropForTag(focus.current?.tag, force = true)
                }
            }
        }
        scope.launch { clockLoop() }
        scope.launch {
            weatherRepo.state.collect { applyWeather(it) }
        }
        scope.launch { weatherLoop() }
        scope.launch { idleLoop() }
        scope.launch { heroLoop() }
        scope.launch { restrictedLoop() }
        scope.launch {
            ambientController.state.collect { ambientState = it }
        }
        scope.launch {
            organizerServer.state.collect { state ->
                organizerState = state
                if (isRemotePage(page) && state.pendingConnection != null && overlay != "confirm_phone"
                ) {
                    if (overlay == "menu" && viewerMenuOpen) viewerMenuOpen = false
                    overlayReturnTag = focus.current?.tag
                    overlay = "confirm_phone"
                    focusLater("confirm_phone:allow")
                } else if (overlay == "confirm_phone" && state.pendingConnection == null) {
                    overlay = null
                    val back = overlayReturnTag
                    overlayReturnTag = null
                    focusLater(back ?: "organizer:target")
                }
            }
        }
        scope.launch {
            // 安装卡出现时把焦点交给它，否则遥控器焦点还留在页面背后
            var actionable = false
            organizerServer.installManager.state.collect { state ->
                installCard = state
                val ready = state.state == "ready" || state.state == "blocked"
                // 查看或播放时推来安装包：新推送直接替换当前内容（§14「新推送到达」）
                if (ready && !actionable && (page == "viewer" || page == "player")) closeMedia()
                if (ready && !actionable && page == "organizer") {
                    focusLater(if (state.state == "ready") "install:ok" else "install:cancel")
                }
                actionable = ready
            }
        }
        StateHub.organizerProvider = { organizerServer.organizerJson() }
        StateHub.viewerProvider = { viewerJson() }
        StateHub.playerProvider = { playerJson() }
        StateHub.storageProvider = { organizerServer.storageJson() }
        StateHub.widgetsProvider = {
            org.json.JSONArray().apply {
                for (binding in widgetsRepository.bindings.value) put(binding.toJson())
            }
        }
        StateHub.ambientProvider = {
            val ambient = ambientController.state.value
            org.json.JSONObject()
                .put("source", ambient.source.wireName)
                .put("clip", ambient.clip?.id ?: org.json.JSONObject.NULL)
                .put("positionMs", ambient.positionMs)
                .put("player", ambient.player.wireName)
        }
        scope.launch {
            updateManager.state.collect { state ->
                updateState = state
                if (page == "settings" && settingsUpdateOpen) {
                    when {
                        state.permissionRequired && focus.current?.tag != "update:settings" ->
                            focusLater("update:settings")
                        state.busy && focus.current?.tag == "update:install" ->
                            focusLater("update:back")
                    }
                }
            }
        }
        updateManager.onCheckStarted = { StateHub.incrementUpdateCheck() }
        StateHub.updateProvider = { updateJson(updateState) }
        StateHub.installProvider = { installJson(installCard) }
        updateManager.start()
    }

    private fun refreshRestricted(resetQuota: Boolean) {
        restrictedRepo.importLegacyPlainPin()
        val snapshot = restrictedRepo.snapshot()
        val mode = snapshot.mode.wire
        if (restrictedMode == "kids" && mode != "kids" && page == "kids_lock") {
            page = "home"
            overlay = null
        }
        restrictedMode = mode
        restrictedAllowed = snapshot.allowedPackages
        restrictedHasPin = snapshot.hasPin
        restrictedPinLockedUntil = snapshot.pinLockedUntil
        restrictedUnlockedUntil = snapshot.unlockedUntil
        var remaining = snapshot.remainingSeconds
        if (mode == "kids" && resetQuota && remaining <= 0L && snapshot.kidsQuotaSeconds > 0L) {
            remaining = snapshot.kidsQuotaSeconds
            restrictedRepo.setRemainingSeconds(remaining)
        }
        restrictedRemaining = remaining
        if (remaining > 0L || mode != "kids") kidsLockRaised = false
        if (mode != "off") {
            lastInteraction = System.currentTimeMillis()
        }
    }

    private suspend fun restrictedLoop() {
        while (true) {
            delay(1_000L)
            if (restrictedMode != "kids" || !restored) continue
            val foreground = foregroundPackage() ?: continue
            if (foreground == appContext.packageName) continue
            if (foreground in SYSTEM_PACKAGES) continue
            if (foreground in restrictedAllowed) {
                if (restrictedRemaining > 0L) {
                    restrictedRemaining -= 1L
                    restrictedRepo.setRemainingSeconds(restrictedRemaining)
                }
                if (restrictedRemaining <= 0L && !kidsLockRaised) {
                    kidsLockRaised = true
                    openKidsLock(background = true)
                }
            } else {
                launchLauncher()
            }
        }
    }

    private var lastForegroundPackage: String? = null

    @Suppress("DEPRECATION")
    private fun foregroundPackage(): String? {
        return try {
            val manager = appContext.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
                ?: return lastForegroundPackage
            val now = System.currentTimeMillis()
            val events = manager.queryEvents(now - 120_000L, now)
            val event = UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                if (event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                    lastForegroundPackage = event.packageName
                }
            }
            lastForegroundPackage
        } catch (_: Exception) {
            lastForegroundPackage
        }
    }

    private fun launchLauncher(kidsLock: Boolean = false) {
        try {
            val intent = Intent(appContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            if (kidsLock) intent.putExtra("kids_lock", true)
            appContext.startActivity(intent)
        } catch (_: Exception) {
        }
    }

    private fun openKidsLock(background: Boolean) {
        if (page != "kids_lock") {
            page = "kids_lock"
            overlay = null
            focus.request("kids_lock:extend15")
        }
        if (background) launchLauncher(true)
    }

    fun showKidsLock() {
        openKidsLock(background = false)
    }

    fun openParentPin() {
        overlayReturnTag = focus.current?.tag
        pinInput = ""
        pinWrong = false
        overlay = "pin"
    }

    fun onPinDigit(digit: Char) {
        if (overlay != "pin") return
        if (pinInput.length >= 4) return
        pinInput += digit
        if (pinInput.length == 4) verifyPin()
    }

    fun onPinBackspace() {
        if (overlay != "pin") return
        pinWrong = false
        pinInput = pinInput.dropLast(1)
    }

    private fun verifyPin() {
        when (val result = restrictedRepo.parentPin.verify(pinInput)) {
            is PinVerifyResult.Success -> {
                restrictedRemaining += 15 * 60L
                kidsLockRaised = false
                restrictedRepo.setRemainingSeconds(restrictedRemaining)
                restrictedUnlockedUntil = result.unlockedUntil
                pinInput = ""
                pinWrong = false
                overlay = null
                if (page == "kids_lock") {
                    page = "home"
                    focus.request(defaultHomeFocus() ?: "nav:home")
                }
            }
            else -> {
                pinInput = ""
                pinWrong = true
                refreshRestricted(resetQuota = false)
            }
        }
    }

    private suspend fun idleLoop() {
        while (true) {
            delay(1_000L)
            if (!hostResumed || !restored || page != "home" || overlay != null || idleMode != null) {
                if (!hostResumed || page != "home" || overlay != null) lastInteraction = System.currentTimeMillis()
                continue
            }
            val idle = System.currentTimeMillis() - lastInteraction
            val ambientSeconds = settingsValues["ambient_idle_s"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0
            val saverSeconds = parseSaverIdleSeconds(settingsValues["saver_idle_s"])
            val trigger = resolveIdleTrigger(
                hostResumed = hostResumed,
                restored = restored,
                page = page,
                hasOverlay = overlay != null,
                idleMode = idleMode,
                idleMs = idle,
                ambientIdleSeconds = ambientSeconds,
                saverIdleSeconds = saverSeconds,
            )
            if (trigger != null) enterIdle(trigger)
        }
    }

    private fun enterIdle(mode: String) {
        idleMode = mode
        userActionVersion++
        ambientSources.start(settingsValues, saver = mode == "saver", bing = bingImages)
    }

    /** 屏保中左右键切换上一段 / 下一段（§13）；环境模式里任意键退出。 */
    val ambientCanStep: Boolean
        get() = idleMode == "saver" && ambientSources.canStep

    fun ambientPrevious() = ambientSources.previous()

    fun ambientNext() = ambientSources.next()

    fun attachAmbientSurface(view: android.view.SurfaceView?) {
        if (view == null) ambientController.detachSurface() else ambientController.attachSurface(view)
    }

    fun isIdleMode(): Boolean = idleMode != null

    fun onHostStopped() {
        if (idleMode == null) return
        idleMode = null
        ambientSources.stop()
        ambientState.clip?.let { clip -> ambientResume.saveOnLeave(clip.id, ambientState.positionMs) }
        ambientController.releaseDecoderForBackground()
        lastInteraction = System.currentTimeMillis()
        userActionVersion++
    }

    fun exitIdle(): Boolean {
        if (idleMode == null) return false
        idleMode = null
        ambientSources.stop()
        ambientState.clip?.let { clip -> ambientResume.saveOnLeave(clip.id, ambientState.positionMs) }
        ambientController.pause()
        lastInteraction = System.currentTimeMillis()
        userActionVersion++
        return true
    }

    fun onScreenOff() {
        BootTargetState.launchedThisProcess = false
        restrictedRepo.onScreenOff()
        restrictedUnlockedUntil = restrictedRepo.snapshot().unlockedUntil
    }

    fun startSaver() {
        overlay = null
        enterIdle("saver")
    }

    fun startAmbient() {
        overlay = null
        enterIdle("ambient")
    }

    var searchAvailable by mutableStateOf(false)
        private set
    private var cachedSearchIntent: Intent? = null
    private var searchRefreshJob: Job? = null

    private fun refreshSearchAvailability() {
        searchRefreshJob?.cancel()
        searchRefreshJob = scope.launch {
            val resolved = withContext(Dispatchers.IO) { searchIntent() }
            cachedSearchIntent = resolved
            val available = resolved != null
            searchAvailable = available
            if (!available && focus.current?.tag == "nav:search") {
                focus.request("nav:home")
            }
        }
    }

    /** 系统搜索（Google TV 上是 Katniss）：先找全局搜索，再找 ASSIST；跳过占位桩、未导出或无权启动的组件。 */
    private fun searchIntent(): Intent? {
        val pm = appContext.packageManager
        val selfPkg = appContext.packageName
        for (action in listOf(android.app.SearchManager.INTENT_ACTION_GLOBAL_SEARCH, Intent.ACTION_ASSIST)) {
            val intent = Intent(action)
            val info = pm.resolveActivity(intent, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY) ?: continue
            val activity = info.activityInfo ?: continue
            val pkg = activity.packageName ?: continue
            if (pkg == "android" || pkg == selfPkg || pkg.endsWith(".frameworkpackagestubs")) continue
            if (!activity.exported || !activity.enabled || activity.applicationInfo?.enabled == false) continue
            val perm = activity.permission
            if (!perm.isNullOrEmpty() &&
                appContext.checkSelfPermission(perm) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) continue
            return intent.setComponent(android.content.ComponentName(pkg, activity.name))
        }
        return null
    }

    fun openSearch(): Boolean {
        val intent = cachedSearchIntent ?: searchIntent()?.also {
            cachedSearchIntent = it
            searchAvailable = true
        } ?: run {
            searchAvailable = false
            if (focus.current?.tag == "nav:search") focus.request("nav:home")
            return false
        }
        return try {
            appContext.startActivity(Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: Exception) {
            cachedSearchIntent = null
            searchAvailable = false
            if (focus.current?.tag == "nav:search") focus.request("nav:home")
            false
        }
    }

    fun openWifiSettings() {
        overlay = null
        val intents = listOf(
            Intent(Settings.ACTION_WIFI_SETTINGS),
            Intent(Settings.ACTION_SETTINGS),
        )
        for (intent in intents) {
            try {
                appContext.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (_: Exception) {
            }
        }
    }

    fun openBluetoothSettings() {
        overlay = null
        val intents = listOf(
            Intent(Settings.ACTION_BLUETOOTH_SETTINGS),
            Intent(Settings.ACTION_SETTINGS),
        )
        for (intent in intents) {
            try {
                appContext.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (_: Exception) {
            }
        }
    }

    // ---- 快速设置的实时状态（§14：Wi-Fi / 蓝牙显示状态，音量粗轨滑块，勿扰直接生效）
    var qsVolume by mutableIntStateOf(0)
        private set
    var qsVolumeMax by mutableIntStateOf(15)
        private set
    var qsMuted by mutableStateOf(false)
        private set
    var qsWifiOn by mutableStateOf(false)
        private set
    var qsBluetoothOn by mutableStateOf(false)
        private set
    var qsDndOn by mutableStateOf(false)
        private set
    var qsDndAvailable by mutableStateOf(false)
        private set

    private val audioManager: android.media.AudioManager?
        get() = appContext.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager

    private val notificationManager: android.app.NotificationManager?
        get() = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager

    private fun dndPolicyPage(): Intent? {
        val intent = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
        return if (intent.resolveActivity(appContext.packageManager) != null) intent else null
    }

    fun refreshQuickSettings() {
        val audio = audioManager
        if (audio != null) {
            val stream = android.media.AudioManager.STREAM_MUSIC
            qsVolumeMax = audio.getStreamMaxVolume(stream).coerceAtLeast(1)
            qsVolume = audio.getStreamVolume(stream)
            qsMuted = audio.isStreamMute(stream)
        }
        val cr = appContext.contentResolver
        qsWifiOn = try {
            (appContext.applicationContext.getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager)
                ?.isWifiEnabled
                ?: (Settings.Global.getInt(cr, Settings.Global.WIFI_ON, 0) != 0)
        } catch (_: Exception) {
            Settings.Global.getInt(cr, Settings.Global.WIFI_ON, 0) != 0
        }
        qsBluetoothOn = try {
            Settings.Global.getInt(cr, Settings.Global.BLUETOOTH_ON, 0) != 0
        } catch (_: Exception) {
            false
        }
        val nm = notificationManager
        val granted = nm?.isNotificationPolicyAccessGranted == true
        qsDndAvailable = granted || dndPolicyPage() != null
        qsDndOn = nm != null &&
            nm.currentInterruptionFilter != android.app.NotificationManager.INTERRUPTION_FILTER_ALL &&
            nm.currentInterruptionFilter != android.app.NotificationManager.INTERRUPTION_FILTER_UNKNOWN
    }

    fun quickSettingsValues() = com.github.mytv.feature.quicksettings.QuickSettingsValues(
        colorSource = settingsValues["color_source"] ?: "content",
        glassTier = settingsValues["glass_tier"] ?: "auto",
        schemeStyle = settingsValues["scheme_style"] ?: "tonal",
        date = if (lunarText.isBlank()) dateText else "$dateText · $lunarText",
        volume = qsVolume,
        volumeMax = qsVolumeMax,
        muted = qsMuted,
        wifiOn = qsWifiOn,
        bluetoothOn = qsBluetoothOn,
        dndOn = qsDndOn,
        dndAvailable = qsDndAvailable,
        restricted = restrictedMode == "kids" || restrictedMode == "elders",
    )

    /** 快速设置打开期间每 0.5 秒同步一次（遥控器音量键、系统里改了 Wi-Fi 等）。 */
    private suspend fun quickSettingsLoop() {
        while (overlay == "quick_settings") {
            refreshQuickSettings()
            delay(500L)
        }
    }

    /**
     * 勿扰：已获勿扰权限时直接切换系统的打扰模式（仅允许优先打扰 ↔ 全部）；
     * 没有权限时打开系统的授权页。两者都没有的设备上不显示这一项。
     */
    fun toggleDnd() {
        val nm = notificationManager ?: return
        if (nm.isNotificationPolicyAccessGranted) {
            val next = if (qsDndOn) {
                android.app.NotificationManager.INTERRUPTION_FILTER_ALL
            } else {
                android.app.NotificationManager.INTERRUPTION_FILTER_PRIORITY
            }
            try {
                nm.setInterruptionFilter(next)
            } catch (_: Exception) {
            }
            refreshQuickSettings()
            return
        }
        val page = dndPolicyPage() ?: return
        overlay = null
        try {
            appContext.startActivity(page.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
        }
    }

    /** 音量滑块的左右键；不弹系统音量条，数值显示在滑块上。 */
    fun adjustVolume(delta: Int) {
        val audio = audioManager ?: return
        try {
            audio.adjustStreamVolume(
                android.media.AudioManager.STREAM_MUSIC,
                if (delta > 0) android.media.AudioManager.ADJUST_RAISE
                else android.media.AudioManager.ADJUST_LOWER,
                0,
            )
        } catch (_: Exception) {
        }
        refreshQuickSettings()
    }

    /** 音量滑块上按 OK：静音 / 取消静音。 */
    fun toggleMute() {
        val audio = audioManager ?: return
        try {
            audio.adjustStreamVolume(
                android.media.AudioManager.STREAM_MUSIC,
                android.media.AudioManager.ADJUST_TOGGLE_MUTE,
                0,
            )
        } catch (_: Exception) {
        }
        refreshQuickSettings()
    }

    fun openInputs() {
        overlayReturnTag = focus.current?.tag
        overlay = "inputs"
        tvInputs = try {
            val manager = appContext.getSystemService(Context.TV_INPUT_SERVICE) as? android.media.tv.TvInputManager
            manager?.tvInputList.orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
        tvInputs.firstOrNull()?.let { focusLater("input:${it.id}") } ?: focusLater("inputs")
    }

    fun launchInput(input: android.media.tv.TvInputInfo) {
        overlay = null
        try {
            appContext.startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setData(android.media.tv.TvContract.buildChannelUriForPassthroughInput(input.id))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (_: Exception) {
        }
    }

    fun openTransfer() {
        openOrganizerFrom("quick_settings")
    }

    fun openOrganizer() {
        openOrganizerFrom("settings")
    }

    private fun openOrganizerFrom(origin: String) {
        organizerOrigin = origin
        overlay = null
        page = "organizer"
        localNetworkRequester?.invoke()
        organizerServer.onPageOpened()
        focusLater("organizer:target")
    }

    internal fun startOrganizerService() {
        localNetworkRequester?.invoke()
        organizerServer.onPageOpened()
    }

    internal fun harnessSettingValue(key: String): String = settingsValues[key] ?: when (key) {
        "color_source" -> "content"
        "glass_tier" -> "auto"
        "scheme_style" -> "tonal"
        "contrast" -> "0"
        "high_contrast_focus" -> "false"
        "ambient_idle_s" -> "0"
        "saver_idle_s" -> "600"
        AmbientSources.KEY_SOURCE -> "aerial"
        AmbientSources.KEY_OWN_LOOP -> "all"
        AmbientSources.KEY_PHOTO_ROTATE -> "false"
        "ambient_quality" -> "h264_1080p"
        else -> ""
    }

    internal fun harnessWriteSetting(key: String, value: String): String {
        settings.set(key, value)
        if (key == "ambient_quality") applyAmbientQuality(value)
        val readBack = settings.values.value[key] ?: ""
        LauncherAppLog.i("Settings", "write $key = $value readBack = $readBack")
        return readBack
    }

    private fun applyAmbientQuality(value: String) {
        ambientController.setQuality(
            when (value) {
                "dolby_vision_4k" -> AmbientQuality.DOLBY_VISION_4K
                "hevc_4k" -> AmbientQuality.HEVC_4K
                else -> AmbientQuality.H264_1080P
            },
        )
    }

    internal fun harnessOpenRoute(route: String): Boolean {
        when (route) {
            "home", "apps", "widgets" -> switchPage(route)
            "mine" -> harness.enterMine()
            "harness" -> harness.openChat()
            "settings" -> openSettings()
            "channels" -> openManageChannels()
            "organizer" -> openOrganizerFrom(HarnessPages.MINE)
            "quick_settings" -> openQuickSettings()
            "ambient" -> startAmbient()
            else -> return false
        }
        return true
    }

    internal fun harnessOpenClip(file: java.io.File): Boolean {
        if (!file.isFile || file.parentFile?.canonicalFile != UserClips.directory(appContext).canonicalFile) return false
        openPlayer(MediaEntry(file, "video/*", false, null))
        return true
    }

    internal fun harnessSetWatchlist(entry: WatchNextEntry, included: Boolean) {
        scope.launch { watchlistRepo.setIncluded(entry, included) }
    }

    internal fun harnessSetChannelVisibility(channel: ChannelEntry, visible: Boolean) {
        channelRepo.setApproval(channel.packageName, channel.key, if (visible) "approved" else "denied")
    }

    fun decideOrganizerConnection(allow: Boolean) {
        organizerServer.decideConnection(allow)
    }

    fun disconnectOrganizerSession(id: String) {
        organizerServer.disconnectSession(id)
    }

    fun cancelOrganizerTransfer(id: String) {
        organizerServer.cancelTransfer(id)
    }

    fun removeOrganizerTransfer(id: String) {
        organizerServer.removeTransfer(id)
    }

    fun deleteOrganizerTransfer(id: String) {
        organizerServer.deleteTransfer(id)
    }

    fun openOrganizerTransfer(id: String) {
        organizerServer.openTransfer(id)
    }

    fun setOrganizerTarget(root: String, path: String) {
        organizerServer.setTarget(root, path)
    }

    fun openOrganizerStorageSettings() {
        try {
            appContext.startActivity(
                Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
                    .setData(android.net.Uri.parse("package:${appContext.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (_: Exception) {
            try {
                appContext.startActivity(
                    Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            } catch (_: Exception) {
            }
        }
    }

    fun installPrepared() {
        organizerServer.installManager.install()
    }

    fun cancelInstall() {
        organizerServer.installManager.cancel()
    }

    fun dismissInstall() {
        organizerServer.installManager.clear()
        if (page == "organizer") focusLater("organizer:target")
    }

    fun openInstalledApp() {
        organizerServer.installManager.openInstalled()
    }

    fun installErrorText(): String =
        organizerServer.installManager.errorText(installCard.error)

    /** 没有「安装未知应用」设置页时的 ADB 命令；有设置页时为 null。 */
    fun installSettingsCommand(): String? =
        organizerServer.installManager.unknownSourcesCommand()

    /** 打开「安装未知应用」页面；达到尝试上限或没有处理者时返回 false。 */
    fun openInstallSettings(): Boolean =
        organizerServer.installManager.openUnknownSourcesSettings()

    fun openUpdate() {
        if (!updateSupported) return
        settingsUpdateOpen = true
        overlay = null
        focusLater(
            when {
                updateState.permissionRequired -> "update:settings"
                updateState.available != null -> "update:install"
                else -> "update:back"
            },
        )
    }

    fun closeUpdate() {
        settingsUpdateOpen = false
        focusLater("settings:update")
    }

    // ------------------------------------------------------------------ 壁纸（§07 来源表、§13 片源）

    fun openWallpaperSettings() {
        settingsWallpaperOpen = true
        overlay = null
        refreshWallpaperPage(focusAfter = true)
    }

    fun closeWallpaperSettings() {
        settingsWallpaperOpen = false
        wallpaperPage = wallpaperPage.copy(preview = null)
        focusLater("settings:wallpaper")
    }

    /** 选来源；已选中的「必应每日一图」再按一次换一天的图，「信号源画面」换下一个信号源。 */
    fun selectWallpaperSource(key: String) {
        if (key == wallpaperPage.source) {
            when (key) {
                "bing" -> cycleBingPick()
                "input" -> cycleAmbientInput()
            }
        }
        if ((settingsValues[AmbientSources.KEY_SOURCE] ?: "aerial") != key) {
            settings.set(AmbientSources.KEY_SOURCE, key)
        }
    }

    fun setOwnLoop(one: Boolean) {
        settings.set(AmbientSources.KEY_OWN_LOOP, if (one) "one" else "all")
    }

    fun togglePhotoRotate() {
        val on = settingsValues[AmbientSources.KEY_PHOTO_ROTATE] == "true"
        settings.set(AmbientSources.KEY_PHOTO_ROTATE, (!on).toString())
    }

    /** 关闭 → 10 秒 → 30 秒 → 60 秒 → 关闭。 */
    fun cycleAmbientIdle() {
        val current = settingsValues["ambient_idle_s"]?.toIntOrNull() ?: 0
        val next = AMBIENT_IDLE_CHOICES.firstOrNull { it > current } ?: 0
        settings.set("ambient_idle_s", next.toString())
    }

    /** 关闭 → 5 分钟 → 10 分钟 → 30 分钟 → 1 小时 → 关闭。 */
    fun cycleSaverIdle() {
        val current = parseSaverIdleSeconds(settingsValues["saver_idle_s"])
        val next = SAVER_IDLE_CHOICES.firstOrNull { it > current } ?: 0
        settings.set("saver_idle_s", next.toString())
    }

    private fun cycleBingPick() {
        val options = listOf(AmbientSources.BING_LATEST) + bingImages.map { it.date }.distinct()
        val current = settingsValues[AmbientSources.KEY_BING_PICK]?.takeIf { it in options } ?: AmbientSources.BING_LATEST
        settings.set(AmbientSources.KEY_BING_PICK, options[(options.indexOf(current) + 1) % options.size])
    }

    private fun cycleAmbientInput() {
        val inputs = AmbientSources.tvInputs(appContext)
        if (inputs.size < 2) return
        val current = AmbientSources.inputIdOf(appContext, settingsValues)
        val index = inputs.indexOfFirst { it.id == current }
        settings.set(AmbientSources.KEY_INPUT, inputs[(index + 1) % inputs.size].id)
    }

    /** 网页上传或选了一张壁纸照片（已是当前照片）：来源切到「照片」。 */
    fun onWallpaperPhotoAdded() {
        settings.set(AmbientSources.KEY_SOURCE, AmbientSource.PHOTO.wireName)
        refreshWallpaperPage()
    }

    /** 网页上传了一段视频：作为环境模式与屏保的内容（来源「自己的视频」）。 */
    fun onUserClipAdded() {
        settings.set(AmbientSources.KEY_SOURCE, AmbientSource.OWN.wireName)
        refreshWallpaperPage()
    }

    /** 网页删除了照片或视频、换了图标。 */
    fun onDesktopContentChanged() {
        refreshWallpaperPage()
    }

    fun refreshApps() {
        appsRepo.refresh()
    }

    /** 重算「壁纸」行的值与「壁纸」页；预览图只在页面打开时解码。 */
    private fun refreshWallpaperPage(focusAfter: Boolean = false) {
        wallpaperPageJob?.cancel()
        val values = settingsValues
        val images = bingImages
        val withPreview = settingsWallpaperOpen
        wallpaperPageJob = scope.launch {
            val next = withContext(Dispatchers.IO) { buildWallpaperPage(values, images, withPreview) }
            wallpaperPage = next
            if (focusAfter && settingsWallpaperOpen) focusLater(WallpaperTags.source(next.source))
        }
    }

    private fun buildWallpaperPage(
        values: Map<String, String>,
        images: List<BingStoredImage>,
        withPreview: Boolean,
    ): WallpaperPageState {
        val hasOwn = UserClips.files(appContext).isNotEmpty()
        val hasPhotos = WallpaperImage.photos(appContext).isNotEmpty()
        val bingDir = java.io.File(appContext.filesDir, AmbientSources.BING_DIR)
        val pick = AmbientSources.pickBing(values, images)?.takeIf { java.io.File(bingDir, it.fileName).isFile }
        val inputs = AmbientSources.tvInputs(appContext)
        val inputId = AmbientSources.inputIdOf(appContext, values)
        val inputName = inputs.firstOrNull { it.id == inputId }?.let { input ->
            runCatching { input.loadLabel(appContext).toString() }.getOrNull()?.takeIf { it.isNotBlank() } ?: input.id
        }
        val stored = AmbientSources.sourceOf(values)
        val effective = when (stored) {
            AmbientSource.OWN -> if (hasOwn) stored else AmbientSource.AERIAL
            AmbientSource.PHOTO -> if (hasPhotos) stored else AmbientSource.AERIAL
            AmbientSource.BING -> if (pick != null) stored else AmbientSource.AERIAL
            AmbientSource.INPUT -> if (inputName != null) stored else AmbientSource.AERIAL
            else -> stored
        }
        val bingDate = values[AmbientSources.KEY_BING_PICK]
            ?.takeIf { it != AmbientSources.BING_LATEST && it == pick?.date }
            ?.let { formatBingDate(it) }
        val preview = if (!withPreview) {
            null
        } else {
            when (effective) {
                AmbientSource.PHOTO -> WallpaperImage.photoOfToday(appContext)
                    ?.let { WallpaperImage.decodeCropped(it, PREVIEW_W, PREVIEW_H) }
                AmbientSource.BING -> pick?.let { WallpaperImage.decodeCropped(java.io.File(bingDir, it.fileName), PREVIEW_W, PREVIEW_H) }
                AmbientSource.WALLPAPER -> WallpaperImage.builtIn(PREVIEW_W, PREVIEW_H)
                else -> null
            }?.asImageBitmap()
        }
        return WallpaperPageState(
            source = effective.wireName,
            hasOwn = hasOwn,
            hasPhotos = hasPhotos,
            hasBing = pick != null,
            inputName = inputName,
            ownLoopOne = values[AmbientSources.KEY_OWN_LOOP] == "one",
            photoRotate = values[AmbientSources.KEY_PHOTO_ROTATE] == "true",
            bingDate = bingDate,
            bingCredit = pick?.copyright?.takeIf { it.isNotBlank() },
            idleSeconds = values["ambient_idle_s"]?.toIntOrNull() ?: 0,
            saverIdleSeconds = parseSaverIdleSeconds(values["saver_idle_s"]),
            preview = preview,
        )
    }

    /** 必应图的日期（20261221）按系统的中文月日格式显示。 */
    private fun formatBingDate(date: String): String? = try {
        val parsed = SimpleDateFormat("yyyyMMdd", Locale.ROOT).parse(date) ?: return null
        val pattern = DateFormat.getBestDateTimePattern(Locale.SIMPLIFIED_CHINESE, "MMMd")
        SimpleDateFormat(pattern, Locale.SIMPLIFIED_CHINESE).format(parsed)
    } catch (_: Exception) {
        null
    }

    fun installUpdate() {
        // 兜底已把安装器拉起过（或停在等待确认）时，按同一个包重新打开系统安装器，
        // 不再重复下载与提交会话
        if (
            (updateState.installStage == UpdateInstallStage.WAITING_FOR_CONFIRMATION ||
                updateState.installStage == UpdateInstallStage.WAITING_INSTALLER) &&
            updateManager.openSystemInstaller()
        ) {
            return
        }
        updateManager.downloadAndInstall()
    }

    fun pickUpdateMirror(mirrorId: String) {
        settings.set("update_mirror", mirrorId)
    }

    fun openUpdateSettings() {
        if (updateManager.openUnknownSourcesSettings()) return
        updateManager.openSystemInstaller()
    }

    fun updateSummary(): String {
        val available = updateState.available
        return when {
            updateState.state == "downloading" -> appContext.getString(
                R.string.update_downloading,
                updateState.progressPercent ?: 0,
            )
            available != null -> appContext.getString(
                R.string.update_new_version,
                available.versionName,
            )
            updateState.upToDate -> appContext.getString(R.string.update_latest)
            updateState.state == "error" -> appContext.getString(R.string.update_cannot_install)
            else -> ""
        }
    }

    private fun updateJson(state: UpdateState): org.json.JSONObject {
        val available = state.available?.let {
            org.json.JSONObject()
                .put("versionCode", it.versionCode)
                .put("versionName", it.versionName)
        } ?: org.json.JSONObject.NULL
        return org.json.JSONObject()
            .put("state", state.state)
            .put("available", available)
            .put("lastError", state.lastError?.wireName ?: org.json.JSONObject.NULL)
    }

    private fun installJson(state: InstallCardState): org.json.JSONObject =
        org.json.JSONObject()
            .put("state", state.state)
            .put("pkg", state.packageName ?: org.json.JSONObject.NULL)
            .put("versionCode", state.versionCode)
            .put("error", state.error ?: org.json.JSONObject.NULL)

    private fun closeOrganizer() {
        if (isRemotePage(page)) {
            if (page == "organizer" || page == "viewer" || page == "player") clearMedia()
            organizerServer.onPageClosed()
        }
    }

    private fun isRemotePage(value: String): Boolean = value == "organizer" || value == "viewer" || value == "player" ||
        value == HarnessPages.MINE || value == HarnessPages.CHAT || value == HarnessPages.SESSIONS ||
        value == HarnessPages.ENDPOINTS || value == HarnessPages.PRIVACY || value == HarnessPages.MCP

    // ------------------------------------------------------------------ 查看页与播放页（v3 §14）

    /** 查看页或播放页里的一个文件。[transferId] 是「手机与电脑」传输列表里对应的项。 */
    data class MediaEntry(val file: java.io.File, val mime: String, val push: Boolean, val transferId: String?)

    var viewerItems by mutableStateOf<List<MediaEntry>>(emptyList())
        private set
    var viewerIndex by mutableIntStateOf(0)
        private set
    private var viewerBatch: String? = null
    var viewerInfoVisible by mutableStateOf(false)
        private set
    private var viewerInfoJob: Job? = null

    /** 菜单（overlay = menu）是查看页的「设为壁纸 / 保存到「图片」/ 删除」。 */
    var viewerMenuOpen by mutableStateOf(false)
        private set

    var playerEntry by mutableStateOf<MediaEntry?>(null)
        private set
    var playerControlsVisible by mutableStateOf(true)
        private set
    private var playerControlsJob: Job? = null
    val playerHandle = com.github.mytv.feature.viewer.PlayerHandle()

    /** 查看页、播放页关闭后回到的页面与焦点（原型 closeView → xfRestore）。 */
    private var mediaOrigin = "organizer"
    private var mediaReturnTag: String? = null

    var toastText by mutableStateOf<String?>(null)
        private set
    private var toastJob: Job? = null

    /** 推送或「在电视上打开」到达（主线程）。只在「手机与电脑」页或查看 / 播放页上显示，与服务的前台判断一致。 */
    fun openMedia(request: com.github.mytv.feature.organizer.OpenRequest) {
        if (page != "organizer" && page != "viewer" && page != "player") return
        if (!request.file.isFile) return
        val entry = MediaEntry(request.file, request.mime, request.push, request.transferId)
        when (request.action) {
            com.github.mytv.feature.organizer.TransferAction.VIEW -> openViewer(entry, request.batch)
            com.github.mytv.feature.organizer.TransferAction.PLAY -> openPlayer(entry)
            else -> Unit
        }
    }

    private fun enterMedia(entry: MediaEntry) {
        if (page == "organizer") {
            mediaOrigin = "organizer"
            mediaReturnTag = entry.transferId?.let { "transfer:$it" }
        }
        if (overlay == "menu") {
            viewerMenuOpen = false
            overlay = null
        }
        homeReset = false
        lastInteraction = System.currentTimeMillis()
    }

    private fun openViewer(entry: MediaEntry, batch: String?) {
        // 网页一次选了多张图片时，后到的追加到当前查看页，计数随之更新（§14「新推送到达」）
        if (page == "viewer" && batch != null && batch == viewerBatch) {
            viewerItems = viewerItems + entry
            return
        }
        enterMedia(entry)
        stopPlayer()
        viewerBatch = batch
        if (entry.push) {
            viewerItems = listOf(entry)
            viewerIndex = 0
        } else {
            // 从文件打开时，左右键在同目录的图片间切换
            val siblings = entry.file.parentFile?.listFiles()
                ?.filter { it.isFile && !it.isHidden && imageMime(it.name) != null }
                ?.sortedBy { it.name.lowercase() }
                .orEmpty()
            val items = siblings.map { file ->
                if (file == entry.file) entry else MediaEntry(file, imageMime(file.name) ?: entry.mime, false, null)
            }.ifEmpty { listOf(entry) }
            viewerItems = items
            viewerIndex = items.indexOfFirst { it.file == entry.file }.coerceAtLeast(0)
        }
        page = "viewer"
        showViewerInfo()
        focusLater("viewer")
    }

    private fun openPlayer(entry: MediaEntry) {
        enterMedia(entry)
        viewerItems = emptyList()
        viewerBatch = null
        playerEntry = entry
        LauncherAppLog.i("Player", "open name=${entry.file.name.take(120)} mime=${entry.mime}")
        scope.launch {
            val id = entry.transferId?.let { "transfer:$it" } ?: entry.file.name
            harness.history.record("content_opened", id, entry.file.name, appContext.packageName)
            harness.history.record("playback_started", id, entry.file.name, appContext.packageName)
        }
        page = "player"
        showPlayerControls()
        focusLater("player:toggle")
    }

    private fun stopPlayer() {
        val entry = playerEntry
        if (entry != null) {
            val id = entry.transferId?.let { "transfer:$it" } ?: entry.file.name
            val status = playerHandle.status
            scope.launch {
                harness.history.record("playback_finished", id, entry.file.name, appContext.packageName,
                    status.durationMs, status.positionMs)
            }
        }
        playerEntry = null
        playerControlsJob?.cancel()
        playerControlsVisible = true
    }

    private fun clearMedia() {
        viewerItems = emptyList()
        viewerBatch = null
        viewerInfoJob?.cancel()
        viewerInfoVisible = false
        if (viewerMenuOpen) {
            viewerMenuOpen = false
            if (overlay == "menu") overlay = null
        }
        stopPlayer()
    }

    /** BACK、删除最后一张：回到「手机与电脑」页上对应的传输项。 */
    fun closeMedia() {
        val origin = mediaOrigin
        val current = (viewerItems.getOrNull(viewerIndex) ?: playerEntry)?.transferId?.let { "transfer:$it" }
        clearMedia()
        page = origin
        // 回到打开它的传输项；那一项已删除时回到当前显示的项，再不行回到列表第一项（原型 xfRestore / xfDefault）
        val rows = organizerState.transfers.sortedByDescending { it.createdAt }.map { "transfer:${it.id}" }
        val target = listOfNotNull(mediaReturnTag, current).firstOrNull { it in rows }
            ?: rows.firstOrNull()
            ?: "organizer:target"
        focusLater(target)
    }

    fun showViewerInfo() {
        viewerInfoVisible = true
        viewerInfoJob?.cancel()
        viewerInfoJob = scope.launch {
            delay(3_000)
            viewerInfoVisible = false
        }
    }

    fun toggleViewerInfo() {
        if (viewerInfoVisible) {
            viewerInfoJob?.cancel()
            viewerInfoVisible = false
        } else {
            showViewerInfo()
        }
    }

    /** 左右键换图；到两端时返回 false（不循环）。 */
    fun stepViewer(delta: Int): Boolean {
        val next = viewerIndex + delta
        if (next !in viewerItems.indices) return false
        viewerIndex = next
        showViewerInfo()
        return true
    }

    fun openViewerMenu() {
        if (page != "viewer" || viewerItems.isEmpty()) return
        viewerMenuOpen = true
        overlayReturnTag = "viewer"
        overlay = "menu"
        focusLater("viewer:wallpaper")
    }

    /** 「保存到「图片」」只对推送区里的文件（§14）。 */
    fun viewerCanSave(): Boolean {
        val entry = viewerItems.getOrNull(viewerIndex) ?: return false
        if (!entry.push) return false
        val pushDir = java.io.File(appContext.cacheDir, "push").canonicalPath
        return runCatching { entry.file.canonicalPath.startsWith(pushDir + java.io.File.separator) }.getOrDefault(false)
    }

    private fun onViewerMenuAction(tag: String) {
        val entry = viewerItems.getOrNull(viewerIndex)
        viewerMenuOpen = false
        overlay = null
        focusLater("viewer")
        if (entry == null) return
        when (tag) {
            "viewer:wallpaper" -> scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    com.github.mytv.core.ambient.WallpaperImage.setPhoto(appContext, entry.file)
                }
                // 「设为壁纸」加入照片壁纸来源（§14 查看页）
                if (ok) settings.set(AmbientSources.KEY_SOURCE, AmbientSource.PHOTO.wireName)
                showToast(appContext.getString(if (ok) R.string.toast_wallpaper_set else R.string.toast_failed))
            }
            "viewer:save" -> scope.launch {
                val ok = withContext(Dispatchers.IO) { saveToPictures(entry.file) }
                showToast(appContext.getString(if (ok) R.string.toast_saved_pictures else R.string.toast_failed))
            }
            "viewer:delete" -> deleteViewerItem(entry)
        }
    }

    private fun deleteViewerItem(entry: MediaEntry) {
        val transferId = entry.transferId
        scope.launch {
            withContext(Dispatchers.IO) {
                if (transferId != null && organizerState.transfers.any { it.id == transferId }) {
                    organizerServer.deleteTransfer(transferId)
                    organizerServer.removeTransfer(transferId)
                } else {
                    runCatching { entry.file.delete() }
                }
            }
        }
        showToast(appContext.getString(R.string.toast_deleted))
        val remaining = viewerItems.filterIndexed { index, _ -> index != viewerIndex }
        if (remaining.isEmpty()) {
            closeMedia()
            return
        }
        viewerItems = remaining
        viewerIndex = viewerIndex.coerceAtMost(remaining.lastIndex)
        showViewerInfo()
    }

    private fun saveToPictures(file: java.io.File): Boolean = try {
        val mime = imageMime(file.name) ?: "image/jpeg"
        if (Build.VERSION.SDK_INT >= 29) {
            val resolver = appContext.contentResolver
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, file.name)
                put(android.provider.MediaStore.Images.Media.MIME_TYPE, mime)
                put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, android.os.Environment.DIRECTORY_PICTURES)
                put(android.provider.MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            if (uri == null) {
                false
            } else {
                val written = resolver.openOutputStream(uri)?.use { out ->
                    file.inputStream().use { it.copyTo(out) }
                    true
                } ?: false
                if (written) {
                    values.clear()
                    values.put(android.provider.MediaStore.Images.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                } else {
                    resolver.delete(uri, null, null)
                }
                written
            }
        } else {
            @Suppress("DEPRECATION")
            val dir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_PICTURES)
            dir.mkdirs()
            var target = java.io.File(dir, file.name)
            var n = 1
            while (target.exists()) {
                target = java.io.File(dir, "${file.nameWithoutExtension} ($n).${file.extension}")
                n++
            }
            file.copyTo(target)
            android.media.MediaScannerConnection.scanFile(appContext, arrayOf(target.path), arrayOf(mime), null)
            true
        }
    } catch (_: Exception) {
        false
    }

    private fun imageMime(name: String): String? = when (name.substringAfterLast('.', "").lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "bmp" -> "image/bmp"
        "heic", "heif" -> if (Build.VERSION.SDK_INT >= 28) "image/heif" else null
        "avif" -> if (Build.VERSION.SDK_INT >= 31) "image/avif" else null
        else -> null
    }

    /** 播放页：控制层显示 4 秒后收起（播放中、视频）；音乐始终显示。 */
    fun showPlayerControls() {
        playerControlsVisible = true
        playerControlsJob?.cancel()
        val entry = playerEntry ?: return
        if (entry.mime.startsWith("audio/")) return
        playerControlsJob = scope.launch {
            delay(4_000)
            while (playerHandle.status.state != "playing") delay(500)
            playerControlsVisible = false
        }
    }

    /** 控制层收起时的左右键：±10 秒，按住时加速。 */
    fun seekPlayer(direction: Int, repeatCount: Int) {
        val step = 10_000L * (1 + repeatCount / 5).coerceAtMost(6)
        playerHandle.seekBy(direction * step)
        showPlayerControls()
    }

    /** 播放页的 BACK：视频先收起控制层，再退出。 */
    private fun backFromPlayer() {
        val entry = playerEntry
        if (entry != null && !entry.mime.startsWith("audio/") && playerControlsVisible &&
            playerHandle.status.state != "error"
        ) {
            playerControlsJob?.cancel()
            playerControlsVisible = false
            return
        }
        closeMedia()
    }

    /** 「用其他应用打开」：有外部处理者时经 FileProvider 授权读取。 */
    fun openPlayerExternally(): Boolean {
        val entry = playerEntry ?: return false
        val intent = mediaViewIntent(entry) ?: return false
        return try {
            appContext.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun hasExternalPlayer(): Boolean {
        val entry = playerEntry ?: return false
        val intent = mediaViewIntent(entry) ?: return false
        return intent.resolveActivity(appContext.packageManager) != null
    }

    private fun mediaViewIntent(entry: MediaEntry): Intent? {
        val uri = try {
            androidx.core.content.FileProvider.getUriForFile(appContext, "${appContext.packageName}.media.fileprovider", entry.file)
        } catch (_: Exception) {
            return null
        }
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, entry.mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    private fun showToast(text: String) {
        toastText = text
        toastJob?.cancel()
        toastJob = scope.launch {
            delay(2_500)
            toastText = null
        }
    }

    private fun viewerJson(): org.json.JSONObject? {
        if (page != "viewer") return null
        val entry = viewerItems.getOrNull(viewerIndex) ?: return null
        return org.json.JSONObject()
            .put("name", entry.file.name)
            .put("index", viewerIndex)
            .put("count", viewerItems.size)
    }

    private fun playerJson(): org.json.JSONObject? {
        if (page != "player") return null
        val entry = playerEntry ?: return null
        val status = playerHandle.status
        return org.json.JSONObject()
            .put("state", status.state)
            .put("name", entry.file.name)
            .put("positionMs", status.positionMs)
            .put("durationMs", status.durationMs)
    }

    private fun maybeLaunchBootTarget() {
        if (BootTargetState.launchedThisProcess) return
        val prefs = appContext.getSharedPreferences("launcher_settings", Context.MODE_PRIVATE)
        val freshBoot = if (Build.VERSION.SDK_INT >= 24) {
            // 进程在开机很久之后被回收重启时不能再按“新开机”打开目标应用
            if (android.os.SystemClock.elapsedRealtime() > 120_000L) {
                false
            } else {
                val count = try {
                    Settings.Global.getInt(appContext.contentResolver, Settings.Global.BOOT_COUNT, -1)
                } catch (_: Exception) {
                    -1
                }
                val seen = prefs.getInt("boot_count_seen", -1)
                if (count >= 0) prefs.edit().putInt("boot_count_seen", count).commit()
                count >= 0 && count != seen
            }
        } else {
            android.os.SystemClock.elapsedRealtime() < 120_000L
        }
        if (!freshBoot) return
        val target = prefs.getString("boot_target", "home") ?: "home"
        if (!target.startsWith("app:")) return
        val component = android.content.ComponentName.unflattenFromString(target.removePrefix("app:"))
            ?: return
        BootTargetState.launchedThisProcess = true
        prefs.edit().putLong("boot_elapsed_ms", android.os.SystemClock.elapsedRealtime()).commit()
        try {
            appContext.startActivity(
                Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .setComponent(component)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED),
            )
        } catch (_: Exception) {
        }
    }

    fun onScreenOn() {
        if (BootTargetState.launchedThisProcess) return
        val prefs = appContext.getSharedPreferences("launcher_settings", Context.MODE_PRIVATE)
        val bootElapsed = prefs.getLong("boot_elapsed_ms", 0L)
        if (bootElapsed > 0L && android.os.SystemClock.elapsedRealtime() - bootElapsed < 25_000L) return
        val target = prefs.getString("boot_target", "home") ?: "home"
        if (!target.startsWith("app:")) return
        val component = android.content.ComponentName.unflattenFromString(target.removePrefix("app:"))
            ?: return
        BootTargetState.launchedThisProcess = true
        try {
            appContext.startActivity(
                Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .setComponent(component)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED),
            )
        } catch (_: Exception) {
        }
    }

    private fun applyWeather(state: WeatherState) {
        weatherUpdatedAt = state.updatedAtMillis
        weatherTempC = state.tempC
        weatherCode = state.code
        weatherIsDay = state.isDay
        weatherCity = state.city
        weatherVisible = state.visible && state.tempC != null &&
            System.currentTimeMillis() - state.updatedAtMillis < WEATHER_VISIBLE_MS
    }

    private suspend fun weatherLoop() {
        while (true) {
            try {
                weatherRepo.refresh()
            } catch (_: Exception) {
                // The policy keeps the previous reading and backoff.
            }
            delay(10 * 60_000L)
        }
    }

    fun onFocusSettled(tag: String?) {
        if (tag.isNullOrBlank()) return
        themeFocusJob?.cancel()
        themeFocusJob = scope.launch {
            delay(600)
            if (focus.current?.tag != tag) return@launch
            applyThemeForTag(tag, animate = true)
        }
        backdropJob?.cancel()
        backdropJob = scope.launch {
            delay(260)
            if (focus.current?.tag != tag) return@launch
            updateBackdropForTag(tag)
        }
        widgetColorJob?.cancel()
        widgetColorJob = scope.launch {
            delay(6_000L)
            if (focus.current?.tag != tag) return@launch
            applyWidgetColors()
        }
    }

    private fun applyWidgetColors() {
        val colors = theme.colors.value
        val map = mapOf(
            android.R.color.system_accent1_100 to colors.primary.toArgb(),
            android.R.color.system_accent1_500 to colors.primary.toArgb(),
            android.R.color.system_accent2_100 to colors.secondaryContainer.toArgb(),
            android.R.color.system_neutral1_100 to colors.surface.toArgb(),
            android.R.color.system_neutral2_100 to colors.surfaceContainer.toArgb(),
        )
        if (widgetsRepository.applyColors(map, force = true) > 0) {
            for (binding in widgetsRepository.bindings.value) {
                StateHub.incrementWidgetReload(binding.appWidgetId)
            }
        }
    }

    fun onWidgetsUiState(state: WidgetsUiState) {
        widgetsUiState = state
    }

    fun setHighContrast(value: Boolean) {
        settings.set("high_contrast_focus", if (value) "true" else "false")
    }

    fun onFrameBudgetExceeded(): Boolean {
        if ((settingsValues["glass_tier"] ?: "auto") != "auto") return false
        if (glassTier != GlassTier.T1) return false
        runtimeGlassCap = GlassTier.T2
        glassTier = GlassTier.T2
        refreshFrozen()
        return true
    }

    fun adjustSetting(key: String, delta: Int) {
        val current = settingsValues[key]
        val next = when (key) {
            "color_source" -> cycle(current ?: "content", listOf("content", "icon", "wallpaper", "fixed"), delta)
            "glass_tier" -> cycle(current ?: "auto", listOf("auto", "T1", "T2", "T3"), delta)
            "scheme_style" -> cycle(current ?: "tonal", listOf("tonal", "content", "vibrant", "expressive"), delta)
            "contrast" -> cycle(current ?: "0", listOf("0", "0.5", "1"), delta)
            else -> return
        }
        settingsValues = settingsValues + (key to next)
        if (key == "glass_tier") {
            if (next != "auto") runtimeGlassCap = null
            val resolved = resolveGlassTier(next, deviceTier, Build.VERSION.SDK_INT)
            val tier = if (runtimeGlassCap == GlassTier.T2 && resolved == GlassTier.T1) GlassTier.T2 else resolved
            if (tier != glassTier) {
                glassTier = tier
                refreshFrozen()
            }
        } else {
            applyCurrentTheme(animate = false)
        }
        settings.set(key, next)
    }

    private fun cycle(current: String, values: List<String>, delta: Int): String {
        val index = values.indexOf(current).takeIf { it >= 0 } ?: 0
        return values[(index + delta).mod(values.size)]
    }

    private fun applyCurrentTheme(animate: Boolean) {
        val tag = focus.current?.tag ?: return
        scope.launch { applyThemeForTag(tag, animate) }
    }

    private suspend fun applyThemeForTag(tag: String, animate: Boolean) {
        val style = SchemeStyle.fromKey(settingsValues["scheme_style"] ?: "tonal")
        val contrast = (settingsValues["contrast"] ?: "0").toDoubleOrNull() ?: 0.0
        when (settingsValues["color_source"] ?: "content") {
            "fixed" -> theme.apply(FIXED_SEED, "fixed", style, contrast, animate = false)
            "wallpaper" -> {
                val seed = wallpaperSeed()
                if (seed != null) theme.apply(seed, "wallpaper", style, contrast, animate)
            }
            "icon" -> {
                val seed = appSeedForTag(tag)
                if (seed != null) theme.apply(seed.first, seed.second, style, contrast, animate)
            }
            else -> {
                val seed = contentSeedForTag(tag)
                if (seed != null) theme.apply(seed.first, seed.second, style, contrast, animate)
            }
        }
    }

    private suspend fun contentSeedForTag(tag: String): Pair<Int, String>? = when {
        tag.startsWith("app:") || tag.startsWith("folder:") -> appSeedForTag(tag)
        tag.startsWith("wn:") || tag.startsWith("wl:") -> {
            val entry = continueItems.firstOrNull { it.key == tag || it.watchlistKey == tag }
                ?: watchlistEntries.firstOrNull { it.watchlistKey == tag }
            entry?.let { artSeed(it) }
        }
        tag.startsWith("hero:") -> hero?.let { artSeed(it.entry) }
        tag.startsWith("prog:") -> programForTag(tag)?.posterArtUri?.let { artSeedForUri(it) }
        else -> null
    }

    private fun programForTag(tag: String): ChannelProgram? {
        for (list in channelPrograms.values) {
            list.firstOrNull { it.tag == tag }?.let { return it }
        }
        return null
    }

    private suspend fun appSeedForTag(tag: String): Pair<Int, String>? {
        val app = if (tag.startsWith("folder:")) {
            val folderId = tag.removePrefix("folder:")
            folderApps(folderId)?.second?.firstOrNull()
        } else {
            apps.firstOrNull { it.tag == tag }
        } ?: return null
        val key = "app:${app.packageName}:${app.versionCode}:${app.lastUpdateTime}:${app.iconKey}"
        val existing = seedMemory[key]
        val result = existing ?: seedExtractor.seedFor(SourceKey(key)) { appIconPixels(app) }
            .also { seedMemory[key] = it }
        return (result as? SeedResult.Seed)?.let { it.argb to key }
    }

    private suspend fun artSeed(entry: WatchNextEntry): Pair<Int, String>? =
        entry.posterArtUri?.let { artSeedForUri(it) }

    private suspend fun artSeedForUri(uri: String): Pair<Int, String>? {
        val key = "art:$uri"
        val existing = seedMemory[key]
        val result = existing ?: seedExtractor.seedFor(SourceKey(key)) {
            artworkLoader.pixels(uri, 48, 48)
        }.also { seedMemory[key] = it }
        return (result as? SeedResult.Seed)?.let { it.argb to key }
    }

    private fun appIconPixels(app: AppEntry): IntArray? {
        val icon = app.icon ?: return null
        val scaled = Bitmap.createScaledBitmap(icon, 48, 48, true)
        val pixels = IntArray(48 * 48)
        scaled.getPixels(pixels, 0, 48, 0, 0, 48, 48)
        if (scaled !== icon) scaled.recycle()
        return pixels
    }

    /**
     * 「壁纸」取色来源（§07）：桌面自己的壁纸（手机上传或「设为壁纸」的照片，没有时是内置图），整图缩到 48×48 取色。
     * 不读系统壁纸（电视上通常没有）。键为照片路径加修改时间，换壁纸后重新计算。
     */
    private suspend fun wallpaperSeed(): Int? {
        wallpaperSeed?.let { return it }
        val bingFile = if (staticWallpaperIsBing()) {
            bingImage?.first?.let { android.net.Uri.parse(it).path }?.let { java.io.File(it) }
        } else {
            null
        }
        val (key, pixels) = withContext(Dispatchers.IO) {
            val bing = bingFile?.let { WallpaperImage.decodeCropped(it, 48, 48) }
            val bitmap = bing ?: WallpaperImage.load(appContext, 48, 48)
            val pixels = IntArray(48 * 48)
            bitmap.getPixels(pixels, 0, 48, 0, 0, 48, 48)
            bing?.recycle()
            val key = if (bing != null) "bing:${bingFile.name}" else WallpaperImage.sourceKey(appContext)
            key to pixels
        }
        val result = seedExtractor.seedFor(SourceKey(key)) { pixels }
        return (result as? SeedResult.Seed)?.argb?.also { wallpaperSeed = it }
    }

    /** Hero 态的背景：精选的海报（没有海报时用壁纸），「此刻」卡用壁纸。 */
    private fun heroBackdrop(): BackdropSource? = when {
        hero != null -> hero?.entry?.posterArtUri?.let { BackdropSource.Artwork(it) } ?: BackdropSource.Wallpaper
        // 「此刻」卡的背景是当前的静态壁纸（v4 §3.5）：来源是照片或内置壁纸时用 WallpaperImage，否则用必应图
        momentHero != null -> staticBackdrop()
        else -> null
    }

    private fun staticBackdrop(): BackdropSource =
        bingImage?.takeIf { staticWallpaperIsBing() }?.let { BackdropSource.Artwork(it.first) }
            ?: BackdropSource.Wallpaper

    /** 上一次的静态壁纸背景；背景正显示它时，换壁纸后背景跟着换（例如在「壁纸」页里换来源）。 */
    private var lastStaticBackdrop: BackdropSource = BackdropSource.Wallpaper

    /**
     * 静态壁纸是必应图：来源是「必应每日一图」，或来源是视频、信号源画面（它们的静态部分用必应图）。
     * 来源是「照片」「内置壁纸」或还没有必应图时用 WallpaperImage。
     */
    private fun staticWallpaperIsBing(): Boolean = bingImage != null &&
        AmbientSources.sourceOf(settingsValues).let { it != AmbientSource.PHOTO && it != AmbientSource.WALLPAPER }

    /** 静态壁纸换了：「壁纸」取色、冻结模糊跟着换。 */
    private fun onStaticWallpaperChanged() {
        wallpaperSeed = null
        val next = staticBackdrop()
        val showingStatic = backdropSource == lastStaticBackdrop || backdropSource == BackdropSource.Wallpaper
        lastStaticBackdrop = next
        if (showingStatic && BackdropOverride.state.value == null && backdropSource != next) {
            backdropSource = next
            refreshFrozen()
        } else if (backdropSource == BackdropSource.Wallpaper) {
            refreshFrozen()
        }
        if ((settingsValues["color_source"] ?: "content") == "wallpaper") applyCurrentTheme(animate = true)
    }

    private fun publishBing(images: List<BingStoredImage>) {
        bingImages = images
        val image = AmbientSources.pickBing(settingsValues, images) ?: return
        val file = java.io.File(java.io.File(appContext.filesDir, AmbientSources.BING_DIR), image.fileName)
        if (!file.exists()) return
        val next = android.net.Uri.fromFile(file).toString() to image.copyright
        if (next == bingImage) return
        bingImage = next
        if (staticWallpaperIsBing()) onStaticWallpaperChanged()
    }

    /** 每天最多请求一次（BingDailyImage 自己限流）；失败时保留已下载的图。 */
    private suspend fun bingLoop() {
        publishBing(withContext(Dispatchers.IO) { bing.images() })
        // 接口地址来自设置（bing_base_url），设置读到之后再发第一次请求
        _settingsReady.first { it }
        while (true) {
            refreshBing(force = false)
            delay(3 * 60 * 60_000L)
        }
    }

    private suspend fun refreshBing(force: Boolean) {
        val height = appContext.resources.displayMetrics.heightPixels
        when (val result = withContext(Dispatchers.IO) { bing.refresh(height, force) }) {
            is com.github.mytv.data.media.BingRefresh.Ready -> publishBing(result.images)
            is com.github.mytv.data.media.BingRefresh.SkippedForToday -> publishBing(result.images)
            is com.github.mytv.data.media.BingRefresh.Fallback -> publishBing(result.images)
            else -> Unit
        }
    }

    private fun isHomeHeroMode(tag: String): Boolean =
        page == "home" && restrictedMode != "elders" && !homeLayout(homeRows(), tag, homeReset).browse

    private fun updateBackdropForTag(tag: String?, force: Boolean = false) {
        if (BackdropOverride.state.value != null) return
        if (tag == null) return
        val heroSource = if (isHomeHeroMode(tag)) heroBackdrop() else null
        val source = heroSource ?: run {
            val uri = when {
                tag.startsWith("hero:") -> hero?.entry?.posterArtUri
                tag.startsWith("prog:") -> programForTag(tag)?.posterArtUri
                tag.startsWith("wn:") || tag.startsWith("wl:") ->
                    (continueItems.firstOrNull { it.key == tag || it.watchlistKey == tag }
                        ?: watchlistEntries.firstOrNull { it.watchlistKey == tag })?.posterArtUri
                else -> null
            } ?: return
            BackdropSource.Artwork(uri)
        }
        if (force || source != backdropSource) {
            backdropSource = source
            refreshFrozen()
        }
    }

    private fun refreshFrozen() {
        frozenJob?.cancel()
        val tier = glassTier
        if (tier != GlassTier.T2) {
            frozenBackdrop = null
            return
        }
        val source = backdropSource
        val metrics = appContext.resources.displayMetrics
        frozenJob = scope.launch {
            frozenBackdrop = frozenGenerator.generate(source, metrics.widthPixels, metrics.heightPixels)
        }
    }

    private fun detectDeviceTier(context: Context): DeviceTier {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val info = ActivityManager.MemoryInfo()
        manager?.getMemoryInfo(info)
        val lowMemory = manager?.isLowRamDevice == true || info.totalMem <= 1_600_000_000L
        return when {
            lowMemory -> DeviceTier.Low
            Build.VERSION.SDK_INT < 31 -> DeviceTier.Mid
            else -> DeviceTier.High
        }
    }

    fun refresh() {
        appsRepo.refresh()
        channelsRepo.refresh()
    }

    fun ensureFocus() {
        if (!restored || overlay != null) return
        if (focus.pendingTag != null) return
        if (restoreFocusPending) {
            val saved = savedFocus
            if (saved != null && page == restoredPage && isAvailable(saved)) {
                if (focus.current?.tag != saved) applyFocus(saved)
                if (appsLoaded && channelsLoaded && focus.current?.tag == saved) {
                    restoreFocusPending = false
                }
                return
            }
            if (appsLoaded && channelsLoaded) restoreFocusPending = false
        }
        if (!dataReadyForPage()) return
        if (page == "home" && homeFocusPending) {
            if (!usedSavedFocus) {
                usedSavedFocus = true
                val saved = savedFocus
                if (saved != null && isAvailable(saved)) {
                    applyFocus(saved)
                    homeFocusPending = false
                    return
                }
            }
            val target = defaultHomeFocus()
            if (target != null) {
                applyFocus(target)
                homeFocusPending = false
            }
            return
        }
        if (!usedSavedFocus) {
            usedSavedFocus = true
            val saved = savedFocus
            if (saved != null && isAvailable(saved)) {
                applyFocus(saved)
                return
            }
        }
        if (focus.current != null) return
        applyFocus(defaultFocusForPage())
    }

    private fun applyFocus(tag: String?) {
        if (tag.isNullOrEmpty()) return
        initialFocusApplied = true
        focus.request(tag)
    }

    fun userInteracted() {
        homeFocusPending = false
        homeReset = false
        initialFocusApplied = true
        restoreFocusPending = false
        lastInteraction = System.currentTimeMillis()
        userActionVersion++
    }

    fun noteFocus(tag: String?) {
        if (tag.isNullOrBlank()) return
        if (tag.startsWith("menu:") || tag.startsWith("folder_pick:") ||
            tag.startsWith("folder_name:") || tag.startsWith("qs") ||
            tag.startsWith("picker:") || tag == "folder_open"
        ) {
            return
        }
        lastStableTag = tag
        if (tag.startsWith("hero:") || tag.startsWith("nav:")) homeReset = false
        persistSoon()
    }

    private fun persistSoon() {
        persistJob?.cancel()
        persistJob = scope.launch {
            delay(100)
            prefsRepo.savePageFocus(page, lastStableTag)
        }
    }

    fun switchPage(newPage: String) {
        if (page == newPage) {
            if (newPage == HarnessPages.MINE) startOrganizerService()
            return
        }
        if (!isRemotePage(newPage)) closeOrganizer()
        LauncherAppLog.d("Nav", "page=$page->$newPage")
        homeReset = false
        page = newPage
        overlay = null
        folderOpenId = null
        menuRequest = null
        settingsHiddenExpanded = false
        settingsUpdateOpen = false
        settingsWallpaperOpen = false
        persistSoon()
        val tag = lastStableTag
        scope.launch { prefsRepo.savePageFocus(newPage, tag) }
    }

    fun onHomeRequested() {
        exitIdle()
        lastInteraction = System.currentTimeMillis()
        closeOrganizer()
        if (restrictedMode == "kids" && restrictedRemaining <= 0L) {
            overlay = null
            page = "kids_lock"
            focus.request("kids_lock:extend15")
            return
        }
        restoreFocusPending = false
        overlay = null
        folderOpenId = null
        menuRequest = null
        folderPickStage = "folders"
        settingsHiddenExpanded = false
        settingsUpdateOpen = false
        settingsWallpaperOpen = false
        page = "home"
        heroIndex = 0
        homeRequestVersion++
        homeRequested = true
        homeFocusPending = true
        tabSwitchSuppressedUntil = System.currentTimeMillis() + 1500
        homeReset = true
        initialFocusApplied = true
        refresh()
        val target = defaultHomeFocus()
        if (target != null) {
            focus.request(target)
            lastStableTag = target
        }
        persistSoon()
    }

    fun onBack() {
        if (overlay != null) {
            closeOverlay()
            return
        }
        if (page == "kids_lock") {
            return
        }
        if ((page == HarnessPages.MINE || page.startsWith("harness")) && harness.handleBack()) return
        homeReset = false
        if (page == "viewer") {
            closeMedia()
            return
        }
        if (page == "player") {
            backFromPlayer()
            return
        }
        if (page == "organizer") {
            closeOrganizer()
            page = organizerOrigin
            if (isRemotePage(organizerOrigin)) startOrganizerService()
            focus.request(if (organizerOrigin == HarnessPages.MINE) "nav:mine" else "nav:home")
            persistSoon()
            return
        }
        if (page == "settings" && settingsUpdateOpen) {
            closeUpdate()
            return
        }
        if (page == "settings" && settingsWallpaperOpen) {
            closeWallpaperSettings()
            return
        }
        if (page == "local_auth") {
            closeLocalAuth()
            return
        }
        if (page == "settings" || page == "apps" || page == "widgets" || page == "channels") {
            val target = if (page == "channels") "manage_channels" else "nav:home"
            page = "home"
            focus.request(target)
            persistSoon()
            return
        }
        val entry = focus.current
        when {
            entry == null -> focus.request("nav:home")
            entry.tag.startsWith("hero:") -> focus.request("nav:home")
            entry.rowId != null -> focus.request(heroPrimaryTag() ?: "nav:home")
            entry.tag.startsWith("nav:") -> Unit
            else -> focus.request("nav:home")
        }
    }

    fun openQuickSettings() {
        homeReset = false
        overlayReturnTag = focus.current?.tag
        overlay = "quick_settings"
        refreshQuickSettings()
        focus.request(com.github.mytv.feature.quicksettings.QUICK_SETTINGS_FIRST_FOCUS)
        scope.launch { quickSettingsLoop() }
    }

    fun openSettings() {
        homeReset = false
        overlay = null
        folderOpenId = null
        menuRequest = null
        settingsHiddenExpanded = false
        settingsUpdateOpen = false
        settingsWallpaperOpen = false
        page = "settings"
        focus.request("settings:hidden_apps")
        refreshWallpaperPage()
        persistSoon()
    }

    fun toggleHiddenList() {
        settingsHiddenExpanded = !settingsHiddenExpanded
    }

    fun openMenu(app: AppEntry, folderId: String? = null) {
        menuRequest = MenuRequest(app, folderId)
        // Inside an open folder the return target stays the folder tile (BACK closes the folder onto it).
        if (folderId == null) overlayReturnTag = focus.current?.tag
        overlay = "menu"
        focus.request(if (folderId == null) "menu:move" else "menu:unfolder")
    }

    fun onMenuAction(tag: String) {
        if (tag.startsWith("viewer:")) {
            onViewerMenuAction(tag)
            return
        }
        if (tag == "menu:remove") {
            programMenu?.let(::removeProgram)
            overlay = null
            menuRequest = null
            return
        }
        val request = menuRequest
        when (tag) {
            "menu:move" -> closeMenu()
            "menu:folder" -> {
                if (request != null) {
                    folderPickStage = "folders"
                    overlay = "folder_pick"
                    focus.request("folder_pick:new")
                }
            }
            "menu:hide" -> if (request != null) hideApp(request) else closeMenu()
            "menu:uninstall" -> {
                val app = request?.app
                closeMenu()
                if (app != null) {
                    val pkgUri = android.net.Uri.parse("package:${app.packageName}")
                    val launched = runCatching {
                        val intent = Intent(Intent.ACTION_DELETE)
                            .setData(pkgUri)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        appContext.startActivity(intent)
                    }.isSuccess
                    if (!launched) {
                        runCatching {
                            val fallback = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                                .setData(pkgUri)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            appContext.startActivity(fallback)
                        }
                    }
                }
            }
            "menu:unfolder" -> if (request != null) unfolder(request) else closeMenu()
        }
    }

    private fun closeMenu() {
        menuRequest = null
        if (viewerMenuOpen) {
            viewerMenuOpen = false
            overlay = null
            focusLater("viewer")
            return
        }
        if (folderOpenId != null) {
            overlay = "folder_open"
            focusLater(firstFolderAppTag())
        } else {
            overlay = null
            restoreFocusOrFallback(overlayReturnTag)
        }
    }

    fun closeOverlay() {
        when (overlay) {
            "folder_pick" -> {
                overlay = null
                menuRequest = null
                folderPickStage = "folders"
                restoreFocusOrFallback(overlayReturnTag)
            }
            "folder_open" -> {
                overlay = null
                folderOpenId = null
                restoreFocusOrFallback(overlayReturnTag)
            }
            // BACK on a menu opened inside a folder returns to that folder
            "menu" -> closeMenu()
            else -> {
                overlay = null
                restoreFocusOrFallback(overlayReturnTag)
            }
        }
    }

    internal fun focusLater(tag: String?) {
        if (tag.isNullOrEmpty()) return
        scope.launch {
            delay(40)
            focus.request(tag)
        }
    }

    private fun restoreFocusOrFallback(tag: String?) {
        val target = if (tag != null && isAvailable(tag)) tag else defaultFocusForPage()
        focusLater(target)
    }

    fun openPicker() {
        overlayReturnTag = focus.current?.tag
        overlay = "picker"
        focus.request("picker:builtin:clock")
    }

    fun pickBuiltin() {
        overlay = null
        restoreFocusOrFallback(overlayReturnTag)
    }

    fun openFolder(folder: Folder, appsInFolder: List<AppEntry>) {
        folderOpenId = folder.id
        overlayReturnTag = focus.current?.tag
        overlay = "folder_open"
        focus.request(appsInFolder.firstOrNull()?.tag)
    }

    fun pickExistingFolder(folder: Folder) {
        val request = menuRequest
        if (request == null) {
            closeOverlay()
            return
        }
        val tag = request.app.tag
        val updated = folders.map { current ->
            if (current.id == folder.id) {
                if (current.apps.contains(tag)) current else current.copy(apps = current.apps + tag)
            } else {
                current.copy(apps = current.apps - tag)
            }
        }
        folders = updated
        scope.launch { prefsRepo.setFolders(updated) }
        overlay = null
        menuRequest = null
        folderPickStage = "folders"
        focusFolderTile(folder.id)
    }

    fun showFolderNames() {
        folderPickStage = "names"
        focus.request("folder_name:av")
    }

    fun chooseFolderName(name: String) {
        val request = menuRequest ?: return
        val id = nextFolderId()
        val updated = folders.map { it.copy(apps = it.apps - request.app.tag) } +
            Folder(id, name, listOf(request.app.tag))
        folders = updated
        scope.launch { prefsRepo.setFolders(updated) }
        overlay = null
        menuRequest = null
        folderPickStage = "folders"
        focusFolderTile(id)
    }

    /** After an app moves into a folder, keep the user's place on that folder's tile. */
    private fun focusFolderTile(folderId: String) {
        val tag = "folder:$folderId"
        val shown = when (page) {
            "home" -> appRowItems().any { it.tag == tag }
            "apps" -> appsGridItems().any { it.tag == tag }
            else -> false
        }
        focusLater(if (shown) tag else defaultFocusForPage() ?: "nav:home")
    }

    private fun nextFolderId(): String {
        val max = folders.mapNotNull { it.id.removePrefix("f").toIntOrNull() }.maxOrNull() ?: 0
        return "f${max + 1}"
    }

    internal fun harnessOrganizeApp(packageName: String, action: String, folderId: String, targetIndex: Int): Boolean {
        val tags = apps.filter { it.packageName == packageName }.map { it.tag }
        require(tags.isNotEmpty()) { "APP_NOT_FOUND" }
        var nextFolders = folders
        var nextHidden = hiddenApps
        when (action) {
            "hide" -> {
                nextHidden = hiddenApps + tags
                nextFolders = folders.mapNotNull { folder ->
                    val remaining = folder.apps - tags.toSet()
                    if (remaining.isEmpty()) null else folder.copy(apps = remaining)
                }
            }
            "show" -> nextHidden = hiddenApps - tags.toSet()
            "ungroup" -> nextFolders = folders.mapNotNull { folder ->
                val remaining = folder.apps - tags.toSet()
                if (remaining.isEmpty()) null else folder.copy(apps = remaining)
            }
            "group", "move" -> {
                val id = if (action == "group" && folderId.isBlank()) nextFolderId() else folderId
                val base = folders.mapNotNull { folder ->
                    val remaining = folder.apps - tags.toSet()
                    if (remaining.isEmpty()) null else folder.copy(apps = remaining)
                }.toMutableList()
                val index = base.indexOfFirst { it.id == id }
                if (index >= 0) {
                    val folder = base[index]
                    val insertion = if (action == "move" && targetIndex >= 0) targetIndex.coerceIn(0, folder.apps.size) else folder.apps.size
                    base[index] = folder.copy(apps = folder.apps.toMutableList().apply { addAll(insertion, tags) })
                } else {
                    require(action == "group" && folderId.isBlank()) { "FOLDER_NOT_FOUND" }
                    base += Folder(id, appContext.getString(com.github.mytv.core.designsystem.R.string.folder_other), tags)
                }
                nextFolders = base
            }
            else -> throw IllegalArgumentException("APP_ACTION_NOT_ALLOWED")
        }
        val changed = nextHidden != hiddenApps || nextFolders != folders
        hiddenApps = nextHidden
        folders = nextFolders
        scope.launch {
            prefsRepo.setHidden(nextHidden)
            prefsRepo.setFolders(nextFolders)
        }
        persistSoon()
        return changed
    }

    private fun hideApp(request: MenuRequest) {
        val app = request.app
        val nextHidden = hiddenApps + app.tag
        hiddenApps = nextHidden
        scope.launch { prefsRepo.setHidden(nextHidden) }
        val nextFolders = folders.map { it.copy(apps = it.apps - app.tag) }
        folders = nextFolders
        scope.launch { prefsRepo.setFolders(nextFolders) }
        menuRequest = null
        folderOpenId = null
        overlay = null
        focusLater(defaultFocusForPage() ?: "nav:home")
        persistSoon()
    }

    fun restoreHidden(app: AppEntry) {
        val next = hiddenApps - app.tag
        hiddenApps = next
        scope.launch { prefsRepo.setHidden(next) }
        focus.request("settings:hidden_apps")
    }

    private fun unfolder(request: MenuRequest) {
        val app = request.app
        val folderId = request.folderId ?: return
        val next = folders.mapNotNull { folder ->
            if (folder.id != folderId) {
                folder
            } else {
                val apps = folder.apps - app.tag
                if (apps.isEmpty()) null else folder.copy(apps = apps)
            }
        }
        folders = next
        scope.launch { prefsRepo.setFolders(next) }
        menuRequest = null
        val stillOpen = next.any { it.id == folderId }
        if (stillOpen) {
            overlay = "folder_open"
            focusLater(firstFolderAppTag())
        } else {
            folderOpenId = null
            overlay = null
            focusLater(defaultFocusForPage() ?: "nav:home")
        }
        persistSoon()
    }

    fun toggleHeroWatchlist() {
        val item = hero ?: return
        scope.launch { watchlistRepo.toggle(item.entry) }
    }

    fun playHero() {
        val item = hero ?: return
        val program = item.program
        if (program != null) launchProgram(program) else launchWatchNext(item.entry)
    }

    fun launchWatchNext(entry: WatchNextEntry) {
        launchWatchNextOwned(entry)
    }

    internal fun launchWatchNextOwned(entry: WatchNextEntry): Boolean {
        val opened = launchOwnedIntent(entry.intentUri, entry.packageName)
        if (opened) scope.launch {
            harness.history.record("content_opened", entry.key, entry.title, entry.packageName,
                entry.durationMillis, entry.playbackPositionMillis)
            harness.history.record("playback_started", entry.key, entry.title, entry.packageName,
                entry.durationMillis, entry.playbackPositionMillis)
        }
        return opened
    }

    /**
     * 打开节目的 INTENT_URI（PLAN 补充规则 5）：解析出的目标包名必须等于该行的 package_name。
     * 显式写了组件或包名的，必须就是该行的应用；只有 URI 的（如 `bugvideo://video/1`），
     * 限定由该行的应用处理，它处理不了就不跳转，不交给其他应用。
     */
    private fun launchOwnedIntent(raw: String?, owner: String): Boolean {
        if (raw.isNullOrBlank()) return false
        val intent = try {
            Intent.parseUri(raw, Intent.URI_INTENT_SCHEME)
        } catch (_: Exception) {
            return false
        }
        intent.selector = null
        val explicit = intent.component?.packageName ?: intent.`package`
        if (explicit != null && explicit != owner) return false
        if (explicit == null) intent.setPackage(owner)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            appContext.startActivity(intent)
            noteRecent(owner)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun launchApp(app: AppEntry) {
        if (restrictedMode != "off" && app.packageName !in restrictedAllowed) return
        appsRepo.launch(app)
        noteRecent(app.packageName)
    }

    /**
     * 主页的行（v4 §3.4）：第一个内容行，然后是「你的应用」（排第二），
     * 再是其余内容行、小组件速览和「管理频道」。空行不出现。
     */
    fun homeRows(): List<HomeRowData> {
        val kids = restrictedMode == "kids"
        val content = ArrayList<HomeRowData>()
        if (!kids && continueItems.isNotEmpty()) {
            content += HomeRowData(
                id = "continue",
                title = "",
                items = continueItems.map { HomeItem.Next(it) },
            )
        }
        if (!kids && watchlistEntries.isNotEmpty()) {
            content += HomeRowData(
                id = "watchlist",
                title = "",
                items = watchlistEntries.map { HomeItem.Next(it, inWatchlist = true) },
            )
        }
        if (!kids) {
            for (channel in channelEntries.filter { it.approved }) {
                val programs = channelPrograms[channel.rowId].orEmpty()
                if (programs.isEmpty()) continue
                content += HomeRowData(
                    id = channel.rowId,
                    title = channel.title,
                    items = programs.map { HomeItem.Program(it) },
                )
            }
        }
        val result = ArrayList<HomeRowData>()
        content.firstOrNull()?.let { result += it }
        val appItems = appRowItems()
        if (appItems.isNotEmpty()) {
            result += HomeRowData(id = "apps", title = "", items = appItems)
        }
        if (content.size > 1) result += content.subList(1, content.size)
        if (!kids) {
            val glance = widgetBindings.filter { it.onHome && it.state == WidgetState.OK }.take(4)
            if (glance.isNotEmpty()) {
                result += HomeRowData(
                    id = "widgets",
                    title = "",
                    items = glance.map { HomeItem.Widget(it.appWidgetId) },
                )
            }
            if (channelEntries.isNotEmpty() || (tvProviderPresent && !tvListingsGranted)) {
                result += HomeRowData(
                    id = "manage",
                    title = "",
                    items = listOf(HomeItem.ManageChannels),
                )
            }
        }
        return result
    }

    /**
     * 管理频道页的顺序（v4 §4.4）：系列应用在前，再按应用名、频道 _id。
     * 与批准状态无关，切换开关时列表不重排，焦点下的条目不变。
     */
    fun manageChannels(): List<ChannelEntry> = channelEntries.sortedWith(
        compareByDescending<ChannelEntry> { it.series }
            .thenBy(String.CASE_INSENSITIVE_ORDER) { appOf(it.packageName)?.label ?: it.packageName }
            .thenBy { it.packageName }
            .thenBy { it.id }
            .thenBy { it.title },
    )

    /** 管理频道页可聚焦项的上下顺序：权限行的「允许」（需要时），然后是各频道。 */
    fun channelsFocusOrder(): List<String> =
        listOfNotNull("channels:perm".takeIf { tvListingsApplicable() && !tvListingsGranted }) +
            manageChannels().map { "channels:${it.packageName}:${it.key}" }

    fun toggleChannel(pkg: String, key: String) {
        val current = channelApprovals.firstOrNull {
            it.packageName == pkg && it.channelKey == key
        }?.state
        channelRepo.setApproval(pkg, key, if (current == "approved") "denied" else "approved")
    }

    /** 桌面设置 →「小组件授权」：本机授权页（v4 §5.3）。 */
    fun openLocalAuth() {
        overlay = null
        page = "local_auth"
        homeReset = false
        persistSoon()
    }

    /** 本机授权页结束（完成或离开），回到桌面设置的「小组件授权」行。 */
    fun closeLocalAuth() {
        if (page != "local_auth") return
        page = "settings"
        focus.request("settings:widget_auth")
        persistSoon()
    }

    fun openManageChannels() {
        overlay = null
        page = "channels"
        homeReset = false
        focus.request(channelsFocusOrder().firstOrNull() ?: "nav:home")
        persistSoon()
    }

    fun openProgramMenu(program: ChannelProgram) {
        programMenu = program
        overlayReturnTag = focus.current?.tag
        overlay = "menu"
        focus.request("menu:remove")
    }

    fun removeProgram(program: ChannelProgram) {
        programMenu = null
        overlay = null
        channelRepo.removeProgram(program.packageName, program.internalId)
        focus.request(program.tag)
    }

    fun launchProgram(program: ChannelProgram) {
        launchProgramOwned(program)
    }

    internal fun launchProgramOwned(program: ChannelProgram): Boolean {
        val opened = launchOwnedIntent(program.intentUri, program.packageName)
        if (opened) scope.launch {
            harness.history.record("content_opened", program.tag, program.title, program.packageName,
                program.durationMillis, program.playbackPositionMillis)
            harness.history.record("playback_started", program.tag, program.title, program.packageName,
                program.durationMillis, program.playbackPositionMillis)
        }
        return opened
    }

    fun appRowItems(): List<HomeItem> {
        return buildAppItems(cap = 10)
    }

    private fun visibleApps(): List<AppEntry> {
        val restricted = restrictedMode != "off"
        return apps.filter {
            it.tag !in hiddenApps && (!restricted || it.packageName in restrictedAllowed)
        }
    }

    fun appsGridItems(): List<AppsGridItem> {
        val valid = visibleApps()
        val foldersValid = if (restrictedMode != "off") emptyList() else folders.mapNotNull { folder ->
            val members = folder.apps.mapNotNull { tag -> valid.firstOrNull { it.tag == tag } }
            if (members.isEmpty()) null else folder to members
        }
        val memberTags = foldersValid.flatMap { it.second }.map { it.tag }.toSet()
        val inserted = HashSet<String>()
        val result = ArrayList<AppsGridItem>()
        for (app in valid) {
            val folderPair = foldersValid.firstOrNull { it.second.any { member -> member.tag == app.tag } }
            if (folderPair != null) {
                if (inserted.add(folderPair.first.id)) {
                    result += AppsGridItem.FolderTile(folderPair.first, folderPair.second)
                }
                continue
            }
            if (app.tag !in memberTags) result += AppsGridItem.App(app)
        }
        return result
    }

    fun folderApps(folderId: String): Pair<Folder, List<AppEntry>>? {
        val folder = folders.firstOrNull { it.id == folderId } ?: return null
        val apps = folder.apps.mapNotNull { tag -> apps.firstOrNull { it.tag == tag && it.tag !in hiddenApps } }
        if (apps.isEmpty()) return null
        return folder to apps
    }

    fun hiddenAppEntries(): List<AppEntry> =
        apps.filter { it.tag in hiddenApps }

    fun currentRows(): List<RowSnapshot> {
        if (page != "home") return emptyList()
        if (restrictedMode == "elders") {
            // 长辈模式的主页只有应用磁贴（EldersHome），状态与界面一致。
            val tags = appRowItems().filterIsInstance<HomeItem.App>().map { it.tag }
            return if (tags.isEmpty()) emptyList() else listOf(RowSnapshot("apps", tags))
        }
        return homeRows().map { RowSnapshot(it.id, it.items.map { item -> item.tag }) }
    }

    fun snapshot(): LauncherSnapshot {
        val entry: FocusEntry? = focus.current
        val heroItem = if (page == "home") hero else null
        val moment = if (page == "home" && heroItem == null) momentHero else null
        val heroShown = page == "home" && restrictedMode != "elders" && (heroItem != null || moment != null)
        // v4 §3.6：顶栏、Hero、第一行与排第二的应用行是 Hero 态，第三行起是浏览态
        val heroMode = heroShown && entry != null && !homeLayout(homeRows(), entry.tag, homeReset).browse
        // 从小组件选择器进入的本机授权画在小组件页之上，状态接口里同样是页面 local_auth
        val widgetWire = if (page == "widgets") widgetsUiState.overlayWire else null
        return LauncherSnapshot(
            page = if (widgetWire == "local_auth") "local_auth" else page,
            mode = idleMode ?: if (heroMode) "hero" else "browse",
            focus = entry?.let {
                FocusSnapshot(
                    tag = it.tag,
                    rowId = it.rowId,
                    index = it.index.takeIf { _ -> it.rowId != null },
                )
            },
            heroVisible = heroShown,
            heroIndex = if (heroItem != null) heroIndex.coerceIn(0, heroItems.lastIndex) else null,
            heroKey = heroItem?.key,
            heroKind = when {
                !heroShown -> null
                heroItem != null -> "content"
                else -> "moment"
            },
            tvListingsGranted = tvListingsGranted,
            rows = currentRows(),
            approvals = channelApprovals,
            series = seriesPackages,
            watchlist = watchlistEntries.map { it.watchlistKey },
            hiddenApps = hiddenApps.sorted(),
            folders = folders.map { FolderSnapshot(it.id, it.name, it.apps) },
            clockIs24h = clockIs24h,
            dateText = dateText,
            lunarText = lunarText,
            weatherVisible = weatherVisible,
            weatherTempC = if (weatherVisible) weatherTempC else null,
            weatherCode = if (weatherVisible) weatherCode else null,
            weatherCity = if (weatherVisible) weatherCity else null,
            restrictedMode = restrictedMode,
            restrictedRemaining = restrictedRemaining,
            restrictedHasPin = restrictedHasPin,
            restrictedPinLockedUntil = restrictedPinLockedUntil,
            restrictedUnlockedUntil = restrictedUnlockedUntil,
            organizerToken = organizerState.token + "|" + organizerState.transfers.size + "|" +
                (organizerState.pendingConnection?.id ?: "") + "|" + organizerState.sessions.size,
            widgetsRevision = widgetsRepository.bindings.value.size * 1000 +
                widgetsRepository.bindings.value.sumOf { it.appWidgetId },
            overlay = overlay ?: widgetWire?.takeIf { it != "local_auth" },
            theme = ThemeSnapshot(
                seed = theme.seed,
                sourceKey = theme.sourceKey,
                style = theme.styleName,
                contrast = theme.contrast,
                transitioning = theme.transitioning,
                roles = theme.roleColors,
            ),
            glassTier = glassTier.name,
            blurRegions = blurRegionCount(glassTier, overlay == "quick_settings"),
            deviceTier = when (deviceTier) {
                DeviceTier.Low -> "low"
                DeviceTier.Mid -> "mid"
                DeviceTier.High -> "high"
            },
            frozenBlurBytes = frozenBackdrop?.bytes ?: 0L,
        )
    }

    private fun buildAppItems(cap: Int): List<HomeItem> {
        val valid = visibleApps()
        val foldersValid = if (restrictedMode != "off") emptyList() else folders.mapNotNull { folder ->
            val members = folder.apps.mapNotNull { tag -> valid.firstOrNull { it.tag == tag } }
            if (members.isEmpty()) null else folder to members
        }
        val memberTags = foldersValid.flatMap { it.second }.map { it.tag }.toSet()
        val inserted = HashSet<String>()
        val result = ArrayList<HomeItem>()
        for (app in valid) {
            if (result.size >= cap) break
            val folderPair = foldersValid.firstOrNull { it.second.any { member -> member.tag == app.tag } }
            if (folderPair != null) {
                if (inserted.add(folderPair.first.id)) {
                    result += HomeItem.FolderTile(folderPair.first, folderPair.second)
                }
                continue
            }
            if (app.tag !in memberTags) result += HomeItem.App(app)
        }
        return result
    }

    private fun dataReadyForPage(): Boolean = when (page) {
        "home" -> appsLoaded && channelsLoaded && channelRowsLoaded
        "kids_lock" -> true
        "apps" -> appsLoaded && apps.isNotEmpty()
        "settings" -> appsLoaded
        "channels" -> true
        "local_auth" -> true
        else -> true
    }

    private fun firstFolderAppTag(): String? {
        val folderId = folderOpenId ?: return null
        return folderApps(folderId)?.second?.firstOrNull()?.tag
    }

    private fun defaultHomeFocus(): String? {
        if (restrictedMode == "elders") return appRowItems().firstOrNull()?.tag
        return heroPrimaryTag() ?: appRowItems().firstOrNull()?.tag
    }

    private fun defaultFocusForPage(): String? = when (page) {
        "home" -> defaultHomeFocus()
        "apps" -> appsGridItems().firstOrNull()?.tag ?: "nav:apps"
        "widgets" -> "widget:builtin:clock"
        HarnessPages.MINE -> "mine:harness"
        HarnessPages.CHAT -> if (harness.state.endpoints.isEmpty()) "harness:add_endpoint" else "harness:input"
        HarnessPages.SESSIONS -> "sessions:back"
        HarnessPages.ENDPOINTS -> "endpoint:dialect"
        HarnessPages.PRIVACY -> "privacy:history_collection"
        "kids_lock" -> "kids_lock:extend15"
        "local_auth" -> "local_auth:other"
        "settings" -> if (settingsUpdateOpen) {
            when {
                updateState.permissionRequired -> "update:settings"
                updateState.available != null -> "update:install"
                else -> "update:back"
            }
        } else if (settingsWallpaperOpen) {
            WallpaperTags.source(wallpaperPage.source)
        } else if (settingsHiddenExpanded) {
            hiddenAppEntries().firstOrNull()?.let { "hidden:${it.tag}" } ?: "settings:hidden_apps"
        } else {
            "settings:hidden_apps"
        }
        else -> "nav:home"
    }

    private fun isAvailable(tag: String): Boolean {
        if (tag.startsWith("nav:")) return true
        return when (page) {
            "home" -> when {
                tag.startsWith("hero:") -> tag in heroButtonTags()
                tag.startsWith("wn:") -> continueItems.any { it.key == tag }
                tag.startsWith("wl:") -> watchlistEntries.any { it.watchlistKey == tag }
                tag.startsWith("folder:") -> folders.any { "folder:${it.id}" == tag }
                tag.startsWith("app:") -> appRowItems().any { it.tag == tag }
                tag.startsWith("prog:") -> channelPrograms.values.any { list -> list.any { it.tag == tag } }
                tag == "manage_channels" -> homeRows().any { it.id == "manage" }
                else -> false
            }
            "channels" -> tag.startsWith("channels:") || tag == "nav:home"
            HarnessPages.MINE -> tag.startsWith("mine:")
            HarnessPages.CHAT -> tag.startsWith("harness:")
            HarnessPages.SESSIONS -> tag.startsWith("sessions:") || tag.startsWith("session:")
            HarnessPages.ENDPOINTS -> tag.startsWith("endpoint:")
            HarnessPages.PRIVACY -> tag.startsWith("privacy:")
            "local_auth" -> tag.startsWith("local_auth:")
            "apps" -> when {
                tag.startsWith("app:") -> appsGridItems().any { it.tag == tag }
                tag.startsWith("folder:") -> appsGridItems().any { it.tag == tag }
                else -> false
            }
            "widgets" -> tag == "widget:builtin:clock" || tag == "widget:add"
            "kids_lock" -> tag == "kids_lock:extend15"
            "settings" -> when {
                settingsUpdateOpen && tag in setOf("update:install", "update:settings", "update:back") -> true
                settingsWallpaperOpen -> tag.startsWith("wallpaper:")
                tag == "settings" || tag == "settings:hidden_apps" ||
                    (tag == "settings:update" && updateSupported) ||
                    tag == "settings:widget_auth" || tag == "settings:wallpaper" -> true
                tag.startsWith("hidden:") -> settingsHiddenExpanded &&
                    hiddenAppEntries().any { "hidden:${it.tag}" == tag }
                else -> false
            }
            else -> false
        }
    }

    private suspend fun clockLoop() {
        while (true) {
            updateClock()
            val wait = 60_000L - (System.currentTimeMillis() % 60_000L) + 200L
            delay(wait.coerceAtLeast(1_000L))
        }
    }

    private fun updateClock() {
        val value = try {
            Settings.System.getString(appContext.contentResolver, Settings.System.TIME_12_24)
        } catch (_: Exception) {
            null
        }
        val is24 = is24h(value)
        val pattern = if (is24) "HH:mm" else "a hh:mm"
        val now = Date()
        val text = try {
            SimpleDateFormat(pattern, Locale.SIMPLIFIED_CHINESE).format(now)
        } catch (_: Exception) {
            DateFormat.format(pattern, System.currentTimeMillis()).toString()
        }
        clockIs24h = is24
        if (clockText != text) clockText = text
        val datePattern = DateFormat.getBestDateTimePattern(Locale.SIMPLIFIED_CHINESE, "MMMd")
        val datePart = SimpleDateFormat(datePattern, Locale.SIMPLIFIED_CHINESE).format(now)
        val weekPart = SimpleDateFormat("EEE", Locale.SIMPLIFIED_CHINESE).format(now)
        val nextDate = "$datePart $weekPart"
        if (dateText != nextDate) dateText = nextDate
        val lunar = LunarCalendar.lunarFor(now)
        val nextLunar = if (lunar != null) LunarText.format(appContext, lunar) else ""
        if (lunarText != nextLunar) lunarText = nextLunar
        WallpaperImage.onDayChanged()
        if (weatherUpdatedAt > 0L) {
            weatherVisible = weatherTempC != null &&
                System.currentTimeMillis() - weatherUpdatedAt < WEATHER_VISIBLE_MS
        }
    }
}

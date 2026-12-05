package com.github.mytv.data.channels

import android.content.Context
import android.database.ContentObserver
import android.database.Cursor
import android.media.tv.TvContract
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.BaseColumns
import com.github.mytv.data.series.SeriesRepository
import com.github.mytv.data.series.SeriesTrust
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicInteger

class ChannelRepository(
    private val context: Context,
    private val series: SeriesRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs = ChannelStateStore.prefs(context)
    private val _approvals = MutableStateFlow<List<ChannelApproval>>(emptyList())
    val approvals: StateFlow<List<ChannelApproval>> = _approvals.asStateFlow()
    private val _channels = MutableStateFlow<List<ChannelEntry>>(emptyList())
    val channels: StateFlow<List<ChannelEntry>> = _channels.asStateFlow()
    private val _programs = MutableStateFlow<Map<String, List<ChannelProgram>>>(emptyMap())
    val programs: StateFlow<Map<String, List<ChannelProgram>>> = _programs.asStateFlow()
    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()
    private val rebuildSeq = AtomicInteger()
    private val rebuildLock = Mutex()
    private var rebuildJob: Job? = null

    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            refresh()
        }
    }

    private val prefListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        refresh()
    }

    init {
        registerObservers()
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        scope.launch {
            series.channels.collect { refresh() }
        }
        scope.launch {
            series.previewPrograms.collect { refresh() }
        }
        refresh()
    }

    private fun registerObservers() {
        try {
            context.contentResolver.unregisterContentObserver(observer)
        } catch (_: Exception) {
        }
        try {
            context.contentResolver.registerContentObserver(TvContract.Channels.CONTENT_URI, true, observer)
            if (Build.VERSION.SDK_INT >= 26) {
                context.contentResolver.registerContentObserver(TvContract.PreviewPrograms.CONTENT_URI, true, observer)
            }
        } catch (_: Exception) {
        }
    }

    /** 读取权限刚被授予（v4 §4.1）：重新注册观察者并立即重读，不需要重启。 */
    fun onPermissionChanged() {
        registerObservers()
        refresh()
    }

    /**
     * 发布会逐条删除、插入节目，一行节目会触发多次通知。
     * 合并短时间内的多次刷新，只提交最后一次读取的结果，
     * 避免较早的读取（正好落在删除与插入之间）较晚完成，把只剩一条节目的旧行写回去。
     */
    fun refresh() {
        val seq = rebuildSeq.incrementAndGet()
        rebuildJob?.cancel()
        rebuildJob = scope.launch {
            delay(30)
            rebuildLock.withLock {
                if (seq != rebuildSeq.get()) return@withLock
                rebuild(seq)
            }
        }
    }

    private fun rebuild(seq: Int) {
        val channels = ArrayList<ChannelEntry>()
        val programs = LinkedHashMap<String, ArrayList<ChannelProgram>>()
        val seriesPkgs = HashSet<String>()
        if (Build.VERSION.SDK_INT >= 26 && hasTvProvider()) {
            readTvChannels(channels, seriesPkgs)
            readTvPrograms(channels, programs)
        }
        // 系列直连按包启用（v4 §4.3）：TvProvider 里已有该应用的行时以 TvProvider 为准
        val tvPackages = channels.mapTo(HashSet()) { it.packageName }
        mergeBridge(channels, programs, seriesPkgs, tvPackages)
        // 每个应用 _id 最小的预览频道是它的默认频道
        val defaults = channels.filter { it.preview && it.id > 0 }
            .groupBy { it.packageName }
            .mapValues { (_, list) -> list.minByOrNull { it.id }?.key }
        val approvals = ArrayList<ChannelApproval>(channels.size)
        val applied = channels.map { channel ->
            val (state, reason) = approvalState(channel, defaults[channel.packageName] == channel.key)
            approvals += ChannelApproval(channel.packageName, channel.key, state, reason)
            channel.copy(
                approved = state == "approved",
                reason = reason,
                approvedAt = if (state == "approved") {
                    ChannelStateStore.approvedAt(prefs, channel.packageName, channel.key)
                } else {
                    0L
                },
            )
        }
        // 主页顺序：系列应用 → 其他应用，组内按批准时间（v4 §4.4）
        val sorted = applied.sortedWith(
            compareByDescending<ChannelEntry> { it.approved }
                .thenByDescending { it.series }
                .thenBy { it.approvedAt }
                .thenBy { it.title },
        )
        val orderedPrograms = LinkedHashMap<String, List<ChannelProgram>>()
        for (channel in sorted) {
            val list = programs[channel.rowId] ?: continue
            orderedPrograms[channel.rowId] = list.sortedWith(
                compareByDescending<ChannelProgram> { it.weight }
                    .thenByDescending { it.lastEngagementTimeMillis },
            )
        }
        if (seq != rebuildSeq.get()) return
        _channels.value = sorted
        _programs.value = orderedPrograms
        _approvals.value = approvals
        _loaded.value = true
    }

    /** 返回（状态, 原因）。自动规则只在频道第一次出现时计算一次（v4 §4.2）。 */
    private fun approvalState(channel: ChannelEntry, isDefault: Boolean): Pair<String, String?> {
        val pkg = channel.packageName
        val approveKey = "a|$pkg|${channel.key}"
        val certKey = "c|$pkg|${channel.key}"
        var stored = prefs.getString(approveKey, null)
        var storedReason = ChannelStateStore.reason(prefs, pkg, channel.key)
        val trusted = channel.series || SeriesTrust.isTrusted(context, pkg)
        if (stored == "approved") {
            // 批准与当时应用的签名绑定：同名不同证书（冒名应用）不继承之前的批准
            val current = SeriesTrust.certDigest(context, channel.packageName)
            val storedCert = prefs.getString(certKey, null)
            val stale = if (storedCert != null) {
                current == null || !storedCert.equals(current, ignoreCase = true)
            } else {
                SeriesTrust.isTrustedPackage(channel.packageName) && !trusted
            }
            if (stale) {
                ChannelStateStore.write(prefs, pkg, channel.key, "pending", ChannelStateStore.REASON_AUTO, null)
                if (!trusted) return "pending" to null
                // 证书变了、但现在装的是可信系列应用（先装过冒名应用）：按下面的规则重算
                stored = "pending"
                storedReason = ChannelStateStore.REASON_AUTO
            } else {
                // 之前批准过不代表这次安装拿到过回传；重装/更新后按安装版本补发一次
                ensureApproveSent(channel)
                return "approved" to (storedReason ?: ChannelStateStore.REASON_USER)
            }
        }
        // 需要按 v4 规则重算的待处理：v3 留下的没有原因；自动规则给的、而该应用现在是可信系列应用
        // （冒名应用先发布过同名频道，正版装上后仍自动显示）。用户的选择（含关掉的 denied）永远保留
        val recompute = stored == "pending" &&
            (storedReason == null || (trusted && storedReason == ChannelStateStore.REASON_AUTO))
        if (stored != null && !recompute) {
            return stored to storedReason?.takeIf { it != ChannelStateStore.REASON_AUTO }
        }
        val firstRequested = channel.id > 0 && ChannelStateStore.firstRequestChannel(prefs, pkg) == channel.id
        val (state, reason) = ChannelStateStore.initialState(trusted, channel.browsable, firstRequested, isDefault)
        val cert = if (state == "approved") SeriesTrust.certDigest(context, pkg) else null
        ChannelStateStore.write(prefs, pkg, channel.key, state, reason, cert)
        if (state == "approved" && trusted) ensureApproveSent(channel)
        return state to reason.takeIf { it != ChannelStateStore.REASON_AUTO }
    }

    /** 每个安装版本回传一次 approve：重装/更新后要重新得知频道已批准，进程重启不会重复。 */
    private fun ensureApproveSent(channel: ChannelEntry) {
        val stampKey = "u|${channel.packageName}|${channel.key}"
        val stamp = try {
            context.packageManager.getPackageInfo(channel.packageName, 0).lastUpdateTime
        } catch (_: Exception) {
            0L
        }
        if (prefs.getLong(stampKey, -1L) == stamp) return
        prefs.edit().putLong(stampKey, stamp).apply()
        series.approve(channel.packageName, channel.key)
    }

    private fun hasTvProvider(): Boolean = try {
        context.contentResolver.query(
            TvContract.Channels.CONTENT_URI,
            arrayOf(BaseColumns._ID),
            null,
            null,
            null,
        )?.use { true } ?: false
    } catch (_: Exception) {
        false
    }

    private fun readTvChannels(out: ArrayList<ChannelEntry>, seriesPkgs: MutableSet<String>) {
        val projection = arrayOf(
            BaseColumns._ID,
            TvContract.Channels.COLUMN_PACKAGE_NAME,
            TvContract.Channels.COLUMN_DISPLAY_NAME,
            TvContract.Channels.COLUMN_APP_LINK_INTENT_URI,
            TvContract.Channels.COLUMN_INTERNAL_PROVIDER_ID,
            TvContract.Channels.COLUMN_BROWSABLE,
            TvContract.Channels.COLUMN_TYPE,
        )
        val cursor = try {
            context.contentResolver.query(TvContract.Channels.CONTENT_URI, projection, null, null, null)
        } catch (_: Exception) {
            null
        } ?: return
        cursor.use {
            while (it.moveToNext()) {
                val pkg = it.string(1) ?: continue
                val key = it.string(4).orEmpty().ifEmpty { "#${it.long(0)}" }
                if (pkg == context.packageName) continue
                val trusted = SeriesTrust.isTrusted(context, pkg)
                if (trusted) seriesPkgs += pkg
                val channel = ChannelEntry(
                    packageName = pkg,
                    key = key,
                    title = it.string(2).orEmpty(),
                    logoUri = TvContract.buildChannelLogoUri(it.long(0)).toString(),
                    appLinkIntentUri = it.string(3),
                    approved = false,
                    browsable = it.int(5) != 0,
                    series = trusted,
                    type = 0,
                    id = it.long(0),
                    preview = it.string(6) == TvContract.Channels.TYPE_PREVIEW,
                )
                out += channel
            }
        }
    }

    private fun readTvPrograms(channels: List<ChannelEntry>, out: MutableMap<String, ArrayList<ChannelProgram>>) {
        val byId = HashMap<Long, ChannelEntry>()
        // Re-query ids because readTvChannels does not keep them.
        val idCursor = try {
            context.contentResolver.query(
                TvContract.Channels.CONTENT_URI,
                arrayOf(BaseColumns._ID, TvContract.Channels.COLUMN_PACKAGE_NAME, TvContract.Channels.COLUMN_INTERNAL_PROVIDER_ID),
                null,
                null,
                null,
            )
        } catch (_: Exception) {
            null
        }
        idCursor?.use {
            while (it.moveToNext()) {
                val pkg = it.string(1) ?: continue
                val key = it.string(2).orEmpty().ifEmpty { "#${it.long(0)}" }
                val match = channels.firstOrNull { c -> c.packageName == pkg && c.key == key } ?: continue
                byId[it.long(0)] = match
            }
        }
        val projection = arrayOf(
            BaseColumns._ID,
            TvContract.PreviewPrograms.COLUMN_CHANNEL_ID,
            TvContract.PreviewPrograms.COLUMN_PACKAGE_NAME,
            TvContract.PreviewPrograms.COLUMN_INTERNAL_PROVIDER_ID,
            TvContract.PreviewPrograms.COLUMN_TITLE,
            TvContract.PreviewPrograms.COLUMN_SHORT_DESCRIPTION,
            TvContract.PreviewPrograms.COLUMN_POSTER_ART_URI,
            TvContract.PreviewPrograms.COLUMN_POSTER_ART_ASPECT_RATIO,
            TvContract.PreviewPrograms.COLUMN_TYPE,
            TvContract.PreviewPrograms.COLUMN_INTENT_URI,
            TvContract.PreviewPrograms.COLUMN_WEIGHT,
            TvContract.PreviewPrograms.COLUMN_LIVE,
            TvContract.PreviewPrograms.COLUMN_DURATION_MILLIS,
            TvContract.PreviewPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS,
            TvContract.PreviewPrograms.COLUMN_SEASON_DISPLAY_NUMBER,
            TvContract.PreviewPrograms.COLUMN_EPISODE_DISPLAY_NUMBER,
            TvContract.WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS,
            TvContract.PreviewPrograms.COLUMN_CANONICAL_GENRE,
            TvContract.PreviewPrograms.COLUMN_RELEASE_DATE,
        )
        val cursor = try {
            context.contentResolver.query(TvContract.PreviewPrograms.CONTENT_URI, projection, null, null, null)
        } catch (_: Exception) {
            null
        } ?: return
        cursor.use {
            while (it.moveToNext()) {
                val channel = byId[it.long(1)] ?: continue
                val internal = it.string(3).orEmpty()
                if (isRemoved(channel.packageName, internal)) continue
                val program = ChannelProgram(
                    packageName = channel.packageName,
                    channelKey = channel.key,
                    internalId = internal,
                    title = it.string(4).orEmpty(),
                    description = it.string(5),
                    posterArtUri = it.string(6),
                    aspectRatio = it.int(7),
                    type = it.int(8),
                    intentUri = it.string(9),
                    weight = it.int(10),
                    live = it.int(11) != 0,
                    durationMillis = it.long(12),
                    playbackPositionMillis = it.long(13),
                    seasonNumber = parseDisplayNumber(it.string(14)),
                    episodeNumber = parseDisplayNumber(it.string(15)),
                    lastEngagementTimeMillis = it.long(16),
                    genre = it.string(17),
                    releaseDate = it.string(18),
                    id = it.long(0),
                )
                out.getOrPut(channel.rowId) { ArrayList() } += program
            }
        }
    }

    private fun mergeBridge(
        channels: ArrayList<ChannelEntry>,
        programs: MutableMap<String, ArrayList<ChannelProgram>>,
        seriesPkgs: MutableSet<String>,
        tvPackages: Set<String>,
    ) {
        val bridgeChannels = series.channels.value
        val byId = HashMap<String, ChannelEntry>()
        for (bridgeChannel in bridgeChannels) {
            if (bridgeChannel.key.isEmpty()) continue
            if (bridgeChannel.packageName in tvPackages) continue
            seriesPkgs += bridgeChannel.packageName
            val existing = channels.firstOrNull {
                it.packageName == bridgeChannel.packageName && it.key == bridgeChannel.key
            }
            val channel = existing ?: ChannelEntry(
                packageName = bridgeChannel.packageName,
                key = bridgeChannel.key,
                title = bridgeChannel.title,
                logoUri = bridgeChannel.logoUri,
                appLinkIntentUri = bridgeChannel.appLinkIntentUri,
                approved = true,
                browsable = bridgeChannel.browsable,
                series = true,
                type = 0,
            ).also { channels += it }
            byId[bridgeChannel.id.toString()] = channel
        }
        for (bridgeProgram in series.previewPrograms.value) {
            if (bridgeProgram.packageName in tvPackages) continue
            val channel = byId[bridgeProgram.channelKey] ?: channels.firstOrNull {
                it.packageName == bridgeProgram.packageName && it.series
            } ?: continue
            if (isRemoved(bridgeProgram.packageName, bridgeProgram.key)) continue
            val program = ChannelProgram(
                packageName = bridgeProgram.packageName,
                channelKey = channel.key,
                internalId = bridgeProgram.key,
                title = bridgeProgram.title,
                description = bridgeProgram.description,
                posterArtUri = bridgeProgram.posterArtUri,
                aspectRatio = bridgeProgram.aspectRatio,
                type = bridgeProgram.type,
                intentUri = bridgeProgram.intentUri,
                weight = bridgeProgram.weight,
                live = bridgeProgram.live,
                durationMillis = bridgeProgram.durationMillis,
                playbackPositionMillis = bridgeProgram.playbackPositionMillis,
                seasonNumber = bridgeProgram.seasonNumber,
                episodeNumber = bridgeProgram.episodeNumber,
                lastEngagementTimeMillis = bridgeProgram.lastEngagementTimeMillis,
                genre = bridgeProgram.genre,
                releaseDate = bridgeProgram.releaseDate,
                id = 0L,
            )
            programs.getOrPut(channel.rowId) { ArrayList() } += program
        }
    }

    /** 用户在管理频道页或确认页的决定，永远优先于自动规则。 */
    fun setApproval(pkg: String, key: String, state: String, reason: String = ChannelStateStore.REASON_USER) {
        val cert = if (state == "approved") SeriesTrust.certDigest(context, pkg).orEmpty() else null
        ChannelStateStore.write(prefs, pkg, key, state, reason, cert)
        if (state == "approved" && SeriesTrust.isTrusted(context, pkg)) {
            series.approve(pkg, key)
        }
        refresh()
    }

    fun approve(pkg: String, key: String) = setApproval(pkg, key, "approved")

    fun deny(pkg: String, key: String) = setApproval(pkg, key, "denied")

    fun approvalFor(pkg: String, key: String): String? =
        _approvals.value.firstOrNull { it.packageName == pkg && it.channelKey == key }?.state

    /**
     * 按 _id 找频道。先查内存；没有时不带 selection 遍历一次：
     * 没有 ACCESS_ALL_EPG_DATA 时带 selection 的查询会抛 SecurityException（M0 ④）。
     */
    fun channelById(id: Long): ChannelEntry? {
        _channels.value.firstOrNull { it.id == id }?.let { return it }
        try {
            context.contentResolver.query(
                TvContract.Channels.CONTENT_URI,
                arrayOf(
                    BaseColumns._ID,
                    TvContract.Channels.COLUMN_PACKAGE_NAME,
                    TvContract.Channels.COLUMN_INTERNAL_PROVIDER_ID,
                ),
                null,
                null,
                null,
            )?.use { c ->
                while (c.moveToNext()) {
                    if (c.long(0) != id) continue
                    val pkg = c.string(1).orEmpty()
                    val key = c.string(2).orEmpty().ifEmpty { "#$id" }
                    return ChannelEntry(
                        packageName = pkg,
                        key = key,
                        title = "",
                        logoUri = null,
                        appLinkIntentUri = null,
                        approved = false,
                        browsable = false,
                        series = false,
                        type = 0,
                        id = id,
                    )
                }
            }
        } catch (_: Exception) {
        }
        return null
    }

    fun onBrowsableRequested(packageName: String?, channelId: Long?) {
        val channel = channelId?.let { channelById(it) }
        val pkg = channel?.packageName ?: packageName
        if (pkg.isNullOrEmpty()) return
        ChannelStateStore.onBrowsableRequested(
            prefs = prefs,
            pkg = pkg,
            key = channel?.key,
            channelId = channelId ?: -1L,
            cert = SeriesTrust.certDigest(context, pkg),
            trusted = SeriesTrust.isTrusted(context, pkg),
        )
        refresh()
    }

    /** 这台设备有 TvProvider（android.media.tv）且系统版本支持预览频道。 */
    fun tvProviderPresent(): Boolean =
        Build.VERSION.SDK_INT >= 26 && try {
            context.packageManager.resolveContentProvider(TvContract.AUTHORITY, 0) != null
        } catch (_: Exception) {
            false
        }

    fun removeProgram(pkg: String, internalId: String) {
        if (internalId.isEmpty()) return
        prefs.edit().putBoolean("r|$pkg|$internalId", true).apply()
        // 先从内存里拿掉，界面立即少一项；随后的重建再与 TvProvider 对齐
        _programs.value = _programs.value.mapValues { (_, list) ->
            list.filterNot { it.packageName == pkg && it.internalId == internalId }
        }
        if (SeriesTrust.isTrusted(context, pkg)) series.hide(pkg, internalId)
        refresh()
    }

    fun isRemoved(pkg: String, internalId: String): Boolean =
        internalId.isNotEmpty() && prefs.getBoolean("r|$pkg|$internalId", false)

    fun approvedChannels(): List<ChannelEntry> = _channels.value.filter { it.approved }

    fun programsFor(rowId: String): List<ChannelProgram> = _programs.value[rowId] ?: emptyList()

    fun allPrograms(): List<ChannelProgram> = _programs.value.values.flatten()

    fun seriesFor(pkg: String): Boolean = SeriesTrust.isTrusted(context, pkg)

    fun close() {
        try {
            context.contentResolver.unregisterContentObserver(observer)
        } catch (_: Exception) {
        }
        prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
    }
}

private fun Cursor.string(column: Int): String? = if (column < 0 || isNull(column)) null else getString(column)

private fun Cursor.long(column: Int): Long = if (column < 0 || isNull(column)) 0L else getLong(column)

private fun Cursor.int(column: Int): Int = if (column < 0 || isNull(column)) 0 else getInt(column)

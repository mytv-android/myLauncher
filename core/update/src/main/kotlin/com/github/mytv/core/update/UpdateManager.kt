package com.github.mytv.core.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.StrictMode
import androidx.core.content.FileProvider
import com.github.mytv.core.install.SelfUpdateInstaller
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class UpdateInstallResult(
    val status: Int,
    val failure: UpdateInstallFailure?,
)

object UpdateInstallEvents {
    private val _events = MutableSharedFlow<UpdateInstallResult>(extraBufferCapacity = 16)
    val events = _events.asSharedFlow()

    fun publish(result: UpdateInstallResult) {
        _events.tryEmit(result)
    }
}

class UpdateManager(
    context: Context,
    resultIntent: Intent,
    private val feed: UpdateFeed = HttpUpdateFeed(),
    private val downloader: UpdateDownloader = UpdateDownloader(File(context.filesDir, "updates")),
    private val metadataReader: ApkMetadataReader = AndroidApkMetadataReader(context),
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val appContext = context.applicationContext
    private val installer = SelfUpdateInstaller(appContext, resultIntent)
    private val selector = MirrorSelector(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val schedule = UpdateSchedule()
    private val operationMutex = Mutex()
    private val started = AtomicBoolean(false)
    private val _state = MutableStateFlow(UpdateState())
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private var currentUrl = ""
    @Volatile
    private var currentMirrorId = DEFAULT_MIRROR
    private var preparedApk: File? = null
    private var autoInstallStartedFor: File? = null
    private var installFallbackTried = false
    private var installFallbackPending = false
    @Volatile
    private var foreground = false
    private var loopJob: Job? = null
    private var checkJob: Job? = null
    private var settingsAttempts = 0
    private var settingsReturnPending = false

    var onCheckStarted: () -> Unit = {}

    fun start() {
        if (!UpdateSupport.isSupported()) return
        if (!started.compareAndSet(false, true)) return
        currentMirrorId = configuredMirror()
        publishMirrors()
        installer.abandonStale()
        scope.launch {
            UpdateInstallEvents.events.collect(::applyInstallResult)
        }
        val storedResult = UpdateInstallStore.consume(appContext)
        val url = configuredUrl()
        if (url.isBlank()) {
            if (storedResult == null) {
                _state.value = UpdateState(
                    mirrorId = currentMirrorId,
                    mirrors = _state.value.mirrors,
                )
            } else {
                storedResult.let(::applyInstallResult)
            }
            return
        }
        currentUrl = url
        val initialCheck = check(forceStartup = true)
        scope.launch {
            initialCheck?.join()
            storedResult?.let(::applyInstallResult)
            if (isActive && currentUrl == url) startLoop()
        }
    }

    fun onUrlChanged(url: String) {
        if (!UpdateSupport.isSupported()) return
        val normalized = url.trim()
        if (normalized == currentUrl) return
        currentUrl = normalized
        loopJob?.cancel()
        checkJob?.cancel()
        selector.invalidate()
        preparedApk = null
        _state.value = UpdateState(mirrorId = currentMirrorId, mirrors = mirrorOptions())
        if (normalized.isBlank()) return
        val initialCheck = check(forceStartup = true)
        scope.launch {
            initialCheck?.join()
            if (isActive && currentUrl == normalized) startLoop()
        }
    }

    fun onMirrorChanged(mirrorId: String) {
        if (!UpdateSupport.isSupported()) return
        val normalized = mirrorId.trim().ifBlank { DEFAULT_MIRROR }
        currentMirrorId = normalized
        selector.invalidate()
        publishMirrors()
        if (_state.value.state == "downloading") return
        if (currentUrl.isNotBlank()) check(forceStartup = true)
    }

    fun downloadAndInstall() {
        if (!UpdateSupport.isSupported()) return
        val manifest = _state.value.available ?: return
        scope.launch {
            operationMutex.withLock {
                if (_state.value.state == "downloading") return@withLock
                deleteExportedCopy()
                // 重新下载就是一次新的安装尝试：清掉上一次的自动安装与兜底标记
                autoInstallStartedFor = null
                installFallbackTried = false
                installFallbackPending = false
                _state.value = _state.value.copy(
                    state = "downloading",
                    lastError = null,
                    progressPercent = 0,
                    permissionRequired = false,
                    installStage = UpdateInstallStage.DOWNLOADING,
                    installFailure = null,
                )
                val downloaded = try {
                    downloader.download(
                        manifest,
                        selector.urls(manifest.url, currentMirrorId),
                    ) { percent ->
                        _state.value = _state.value.copy(progressPercent = percent)
                    }
                } catch (_: Throwable) {
                    _state.value = _state.value.copy(
                        state = "error",
                        lastError = UpdateError.NETWORK,
                        progressPercent = null,
                        installStage = UpdateInstallStage.IDLE,
                    )
                    return@withLock
                }

                val installed = metadataReader.installed(appContext.packageName)
                val apk = metadataReader.read(downloaded.file)
                if (installed == null || apk == null) {
                    downloaded.file.delete()
                    _state.value = _state.value.copy(
                        state = "error",
                        lastError = UpdateError.PACKAGE,
                        progressPercent = null,
                        installStage = UpdateInstallStage.IDLE,
                    )
                    return@withLock
                }
                val error = verifyUpdateAndDelete(
                    installed = installed,
                    sdkInt = Build.VERSION.SDK_INT,
                    manifest = manifest,
                    apk = apk,
                    file = downloaded.file,
                    actualSize = downloaded.size,
                    actualSha256 = downloaded.sha256,
                )
                if (error != null) {
                    _state.value = _state.value.copy(
                        state = "error",
                        lastError = error,
                        progressPercent = null,
                        installStage = UpdateInstallStage.IDLE,
                    )
                    return@withLock
                }

                preparedApk = downloaded.file
                installFallbackTried = false
                _state.value = _state.value.copy(
                    state = "ready",
                    lastError = null,
                    progressPercent = 100,
                    permissionRequired = !canInstallPackages(),
                    installStage = UpdateInstallStage.IDLE,
                    installFailure = null,
                    notes = manifest.notesAfter(installed.versionCode),
                )
                // 同一个文件只自动拉起一次安装会话；用户手动重试走自己的入口
                if (canInstallPackages() && autoInstallStartedFor != downloaded.file) {
                    autoInstallStartedFor = downloaded.file
                    installPrepared()
                }
            }
        }
    }

    fun retryAfterSettings(): Boolean {
        if (!settingsReturnPending || settingsAttempts <= 0) return false
        settingsReturnPending = false
        if (!_state.value.permissionRequired) return false
        if (!canInstallPackages()) {
            // 设置页回来仍然没有授权，而且已经试满次数：交给 ROM 的安装器
            return settingsAttempts >= MAX_SETTINGS_ATTEMPTS && openSystemInstaller()
        }
        val apk = preparedApk ?: return false
        scope.launch {
            operationMutex.withLock {
                if (preparedApk == apk && canInstallPackages()) installPrepared()
            }
        }
        return true
    }

    fun openUnknownSourcesSettings(): Boolean {
        if (settingsAttempts >= MAX_SETTINGS_ATTEMPTS) return false
        val intents = if (Build.VERSION.SDK_INT >= 26) {
            listOf(
                android.content.Intent(
                    android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    android.net.Uri.parse("package:${appContext.packageName}"),
                ),
                android.content.Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES),
                android.content.Intent(
                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.parse("package:${appContext.packageName}"),
                ),
                android.content.Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS),
            )
        } else {
            listOf(android.content.Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS))
        }
        for (intent in intents) {
            val resolves = runCatching { intent.resolveActivity(appContext.packageManager) != null }.getOrDefault(false)
            if (!resolves) continue
            val opened = runCatching {
                appContext.startActivity(intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            }.isSuccess
            if (opened) {
                settingsAttempts++
                settingsReturnPending = true
                return true
            }
        }
        return false
    }

    fun canInstallPackages(): Boolean = Build.VERSION.SDK_INT < 26 ||
        appContext.packageManager.canRequestPackageInstalls()

    /** 回到前台后再补做被推迟的安装器拉起，后台直接 startActivity 会被系统拦掉。 */
    fun onAppForeground() {
        foreground = true
        if (!installFallbackPending) return
        installFallbackPending = false
        val apk = preparedApk?.takeIf { it.isFile } ?: return
        if (!canInstallPackages()) return
        fallbackToSystemInstaller(apk)
    }

    fun onAppPaused() {
        foreground = false
    }

    /**
     * 把已下载并校验过的更新包交给 ROM 自己的安装器。先尝试 content://，再尝试
     * file://；两者都拉不起来时保留待安装 APK，并提示用户稍后重试。
     */
    fun openSystemInstaller(): Boolean {
        val apk = preparedApk?.takeIf { it.isFile } ?: run {
            UpdateNotifications.showFailure(appContext)
            return false
        }
        return fallbackToSystemInstaller(apk)
    }

    private fun fallbackToSystemInstaller(apk: File): Boolean {
        _state.value = _state.value.copy(
            state = "ready",
            lastError = null,
            permissionRequired = false,
            installStage = UpdateInstallStage.WAITING_INSTALLER,
            installFailure = null,
        )
        UpdateNotifications.cancelPermissionNotification(appContext)
        if (launchContentSystemInstaller(apk)) return true
        if (launchFileSystemInstaller(apk)) return true
        _state.value = _state.value.copy(
            state = "error",
            permissionRequired = false,
            installStage = UpdateInstallStage.IDLE,
            installFailure = UpdateInstallFailure.OTHER,
        )
        UpdateNotifications.showFailure(appContext)
        return false
    }

    private fun launchContentSystemInstaller(apk: File): Boolean {
        val uri = runCatching {
            FileProvider.getUriForFile(
                appContext,
                "${appContext.packageName}.update.fileprovider",
                apk,
            )
        }.getOrNull() ?: return false
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK
        return launchSystemInstaller(uri, flags)
    }

    private fun launchFileSystemInstaller(apk: File): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching {
                StrictMode.setVmPolicy(StrictMode.VmPolicy.Builder().build())
            }
        }
        return launchSystemInstaller(Uri.fromFile(apk), Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    private fun launchSystemInstaller(uri: Uri, flags: Int): Boolean {
        val candidates = listOf(
            Intent(Intent.ACTION_VIEW),
            Intent(Intent.ACTION_INSTALL_PACKAGE),
        )
        for (intent in candidates) {
            intent.setDataAndType(uri, APK_MIME_TYPE)
            val launched = runCatching {
                appContext.startActivity(intent.addFlags(flags))
            }.isSuccess
            if (launched) return true
        }
        return false
    }

    private fun deleteExportedCopy() {
        val dir = appContext.getExternalFilesDir(null) ?: return
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.name.startsWith("myLauncher-") && file.name.endsWith(".apk")) {
                file.delete()
            }
        }
    }

    fun silentInstallExpected(): Boolean {
        if (Build.VERSION.SDK_INT < 31) return false
        val installingPackage = if (Build.VERSION.SDK_INT >= 30) {
            appContext.packageManager.getInstallSourceInfo(appContext.packageName).installingPackageName
        } else {
            @Suppress("DEPRECATION")
            appContext.packageManager.getInstallerPackageName(appContext.packageName)
        }
        return installingPackage == appContext.packageName
    }

    fun dispose() {
        scope.cancel()
    }

    private fun configuredUrl(): String = appContext
        .getSharedPreferences("launcher_settings", Context.MODE_PRIVATE)
        .getString("update_url", DEFAULT_UPDATE_URL)
        .orEmpty()
        .trim()

    private fun configuredMirror(): String = appContext
        .getSharedPreferences("launcher_settings", Context.MODE_PRIVATE)
        .getString("update_mirror", DEFAULT_MIRROR)
        .orEmpty()
        .trim()
        .ifBlank { DEFAULT_MIRROR }

    private fun mirrorOptions(): List<UpdateMirrorOption> = buildList {
        add(UpdateMirrorOption(UpdateMirrors.AUTO, ""))
        UpdateMirrors.routes(appContext).forEach { add(UpdateMirrorOption(it.id, it.label)) }
    }

    private fun publishMirrors() {
        val mirrors = mirrorOptions()
        _state.value = _state.value.copy(mirrorId = currentMirrorId, mirrors = mirrors)
    }

    private suspend fun fetchFirst(urls: List<String>): UpdateManifest {
        var lastError: Throwable? = null
        for (url in urls) {
            try {
                return feed.fetch(url)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                lastError = error
            }
        }
        throw lastError ?: UpdateNetworkException("no route")
    }

    private fun check(forceStartup: Boolean): Job? {
        if (!UpdateSupport.isSupported()) return null
        val url = currentUrl
        if (url.isBlank()) return null
        checkJob?.cancel()
        checkJob = scope.launch {
            operationMutex.withLock {
                if (url != currentUrl) return@withLock
                if (!forceStartup && !schedule.isDue(now())) return@withLock
                onCheckStarted()
                _state.value = _state.value.copy(
                    state = "checking",
                    lastError = null,
                    progressPercent = null,
                    installFailure = null,
                )
                if (UpdateMirrors.isMirrorable(url)) {
                    UpdateMirrors.refreshIfStale(appContext)
                    publishMirrors()
                }
                val manifest = try {
                    fetchFirst(selector.urls(url, currentMirrorId))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    schedule.recordFailure(now())
                    _state.value = _state.value.copy(
                        state = "error",
                        lastError = UpdateError.NETWORK,
                        installStage = UpdateInstallStage.IDLE,
                    )
                    return@withLock
                }
                if (url != currentUrl) return@withLock
                schedule.recordSuccess(now())
                val installed = metadataReader.installed(appContext.packageName)
                if (installed == null) {
                    _state.value = _state.value.copy(
                        state = "error",
                        lastError = UpdateError.PACKAGE,
                    )
                    return@withLock
                }
                when {
                    manifest.minSdk > Build.VERSION.SDK_INT -> _state.value = _state.value.copy(
                        state = "error",
                        lastError = UpdateError.VERSION,
                    )
                    manifest.versionCode <= installed.versionCode -> _state.value = UpdateState(
                        state = "idle",
                        upToDate = true,
                        mirrorId = currentMirrorId,
                        mirrors = _state.value.mirrors,
                    )
                    else -> _state.value = UpdateState(
                        state = "available",
                        available = manifest,
                        notes = manifest.notesAfter(installed.versionCode),
                        mirrorId = currentMirrorId,
                        mirrors = _state.value.mirrors,
                    )
                }
            }
        }
        return checkJob
    }

    private fun startLoop() {
        loopJob?.cancel()
        loopJob = scope.launch {
            while (isActive) {
                val delayMillis = schedule.nextDelayMillis(now()).coerceAtLeast(1_000L)
                delay(delayMillis)
                check(forceStartup = false)?.join()
            }
        }
    }

    private suspend fun installPrepared() {
        val apk = preparedApk ?: return
        // 每次新的安装尝试只允许兜底一次，避免系统安装器被取消后又自动重开
        installFallbackTried = false
        installFallbackPending = false
        if (!canInstallPackages()) {
            _state.value = _state.value.copy(
                state = "ready",
                permissionRequired = true,
                installStage = UpdateInstallStage.IDLE,
            )
            return
        }
        val silentExpected = silentInstallExpected()
        if (!silentExpected && foreground &&
            preferSystemInstallerBeforeSession(Build.VERSION.SDK_INT) &&
            (launchContentSystemInstaller(apk) || launchFileSystemInstaller(apk))
        ) {
            UpdateNotifications.cancelPermissionNotification(appContext)
            _state.value = _state.value.copy(
                state = "ready",
                permissionRequired = false,
                installStage = UpdateInstallStage.WAITING_INSTALLER,
                installFailure = null,
            )
            return
        }
        _state.value = _state.value.copy(
            state = "ready",
            permissionRequired = false,
            installStage = if (silentExpected) {
                UpdateInstallStage.INSTALLING
            } else {
                UpdateInstallStage.WAITING_FOR_CONFIRMATION
            },
            installFailure = null,
        )
        try {
            installer.install(apk)
        } catch (_: SecurityException) {
            _state.value = _state.value.copy(
                permissionRequired = true,
                installStage = UpdateInstallStage.IDLE,
            )
        } catch (_: Throwable) {
            _state.value = _state.value.copy(
                state = "error",
                installStage = UpdateInstallStage.IDLE,
                installFailure = UpdateInstallFailure.OTHER,
            )
        }
    }

    private fun applyInstallResult(result: UpdateInstallResult) {
        UpdateInstallStore.clear(appContext)
        installer.clearTrackedSession()
        when (result.status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> _state.value = _state.value.copy(
                state = "ready",
                permissionRequired = false,
                installStage = UpdateInstallStage.WAITING_FOR_CONFIRMATION,
                installFailure = null,
            )
            PackageInstaller.STATUS_SUCCESS -> {
                installFallbackTried = false
                installFallbackPending = false
                autoInstallStartedFor = null
                preparedApk?.delete()
                preparedApk = null
                _state.value = UpdateState(
                    state = "idle",
                    upToDate = true,
                    mirrorId = currentMirrorId,
                    mirrors = _state.value.mirrors,
                )
            }
            else -> {
                val apk = preparedApk?.takeIf { it.isFile }
                if (shouldFallbackToSystemInstaller(result.status) &&
                    canInstallPackages() &&
                    apk != null &&
                    !installFallbackTried
                ) {
                    installFallbackTried = true
                    if (foreground) {
                        fallbackToSystemInstaller(apk)
                    } else {
                        // 系统确认界面盖在前面时先记下，回到前台再拉起
                        installFallbackPending = true
                        _state.value = _state.value.copy(
                            state = "ready",
                            lastError = null,
                            permissionRequired = false,
                            installStage = UpdateInstallStage.WAITING_INSTALLER,
                            installFailure = null,
                        )
                    }
                    return
                }
                _state.value = _state.value.copy(
                    state = "error",
                    permissionRequired = result.failure == UpdateInstallFailure.UNKNOWN_SOURCES,
                    installStage = UpdateInstallStage.IDLE,
                    installFailure = result.failure,
                )
            }
        }
    }

    companion object {
        private const val MAX_SETTINGS_ATTEMPTS = 2
        private const val APK_MIME_TYPE = "application/vnd.android.package-archive"
        const val DEFAULT_MIRROR = UpdateMirrors.AUTO
        const val DEFAULT_UPDATE_URL =
            "https://github.com/mytv-android/myLauncher/releases/latest/download/update.json"
    }
}

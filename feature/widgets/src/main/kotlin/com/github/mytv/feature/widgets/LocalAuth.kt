package com.github.mytv.feature.widgets

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import com.github.mytv.opt.localadb.AdbException
import com.github.mytv.opt.localadb.AdbKey
import com.github.mytv.opt.localadb.LoopbackAdb
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** 本机授权从哪里进入：小组件选择器（完成后添加刚选的小组件）或桌面设置。 */
enum class LocalAuthOrigin { WIDGETS, SETTINGS }

/**
 * 本机授权页的状态（v4 §05）。[state] 与状态接口 `localAuth.state` 一致：
 * idle | dev | adb | connecting | waiting | granting | done | failed。
 */
data class LocalAuthUi(
    val state: String = "idle",
    val origin: LocalAuthOrigin = LocalAuthOrigin.WIDGETS,
    val devEnabled: Boolean = false,
    val adbEnabled: Boolean = false,
    /** 流程开始时 USB 调试的原值；原来关着的，结束后按 [restoreAdb] 关回去。 */
    val adbWasEnabled: Boolean? = null,
    val restoreAdb: Boolean = true,
    val keyPresent: Boolean = false,
    val fingerprint: String? = null,
    /** 本次是否一并授予「读取频道与节目」（有 TvProvider 且未授予时）。 */
    val grantTvListings: Boolean = false,
    /** failed 的原因：true 为端口连不上，false 为系统对话框被取消或超时（回到第 ③ 步重试）。 */
    val connectError: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("state", state)
        .put("adbWasEnabled", adbWasEnabled ?: JSONObject.NULL)
        .put("keyPresent", keyPresent)
}

/**
 * 不用电脑的小组件授权：连本机 127.0.0.1:5555，用户在系统对话框里按「允许」后，
 * 以 shell 身份执行 grantbind（需要时一并 pm grant READ_TV_LISTINGS），桌面用真实绑定验证，
 * 然后按需关回 USB 调试、删除密钥。一次性会话，不常驻、不保留连接（v4 §5.2–5.6）。
 */
class LocalAuthController(context: Context, private val scope: CoroutineScope) {
    private val context = context.applicationContext
    private val key = AdbKey()
    private val adb = LoopbackAdb(key)
    private val _ui = MutableStateFlow(LocalAuthUi(keyPresent = keyPresent()))
    val ui: StateFlow<LocalAuthUi> = _ui.asStateFlow()

    /** 授权成功（验证通过）后调用，宿主借此刷新读取权限等状态。 */
    var onGranted: (() -> Unit)? = null

    private var verifier: suspend () -> Boolean = { true }
    private var job: Job? = null
    private var active = false
    private var observing = false

    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            evaluate()
        }
    }

    /** 进入授权页。[verify] 在授权命令执行后调用，返回 true 表示真实绑定已经成功。 */
    fun start(origin: LocalAuthOrigin, verify: suspend () -> Boolean) {
        job?.cancel()
        active = true
        verifier = verify
        registerObservers()
        _ui.value = LocalAuthUi(
            state = "idle",
            origin = origin,
            adbWasEnabled = readAdb(),
            restoreAdb = true,
            keyPresent = keyPresent(),
            grantTvListings = needsTvListings(),
        )
        evaluate()
    }

    /** 离开授权页：取消进行中的会话（关闭套接字），删除没用完的密钥。 */
    fun stop() {
        if (!active) return
        active = false
        job?.cancel()
        job = null
        unregisterObservers()
        if (_ui.value.state != "done") destroyKey()
        _ui.update { LocalAuthUi(keyPresent = keyPresent()) }
    }

    fun toggleRestore() {
        _ui.update { it.copy(restoreAdb = !it.restoreAdb) }
    }

    /** 第 ③ 步的「重试」与端口错误的「重试」。 */
    fun retry() {
        if (!active) return
        val state = _ui.value.state
        if (state == "connecting" || state == "waiting" || state == "granting") return
        _ui.update { it.copy(state = "idle", connectError = false) }
        evaluate()
    }

    /** 第 ① 步「去设置」：开发者选项在「关于」页里打开。 */
    fun openDeviceInfo() = openSettings(Settings.ACTION_DEVICE_INFO_SETTINGS)

    /** 第 ② 步「去设置」：开发者选项页。 */
    fun openDevelopmentSettings() = openSettings(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)

    private fun openSettings(action: String) {
        val intents = listOf(Intent(action), Intent(Settings.ACTION_SETTINGS))
        for (intent in intents) {
            try {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (_: ActivityNotFoundException) {
            } catch (_: SecurityException) {
            }
        }
    }

    private fun evaluate() {
        if (!active) return
        val adbOn = readAdb()
        // 有的固件在开发者选项关着时也允许 USB 调试；USB 调试开着就视为第 ① 步已满足
        val devOn = readDev() || adbOn
        _ui.update { it.copy(devEnabled = devOn, adbEnabled = adbOn) }
        val state = _ui.value.state
        // 会话进行中不打断：收尾时关掉 USB 调试也会触发这里；中途被关掉时连接会断开，按失败处理
        if (state == "connecting" || state == "waiting" || state == "granting" || state == "done") return
        when {
            !devOn -> setStep("dev")
            !adbOn -> setStep("adb")
            state != "failed" -> connect()
            else -> Unit
        }
    }

    private fun setStep(state: String) {
        if (_ui.value.state != state) _ui.update { it.copy(state = state, connectError = false) }
    }

    private fun connect() {
        job?.cancel()
        _ui.update { it.copy(state = "connecting", connectError = false) }
        job = scope.launch {
            try {
                val fingerprint = withContext(Dispatchers.IO) {
                    key.ensure()
                    key.fingerprint()
                }
                _ui.update { it.copy(fingerprint = fingerprint, keyPresent = true) }
                // 先用 300ms 探测端口，通了才发起连接
                if (!adb.probe(PROBE_TIMEOUT_MS)) {
                    fail(connectError = true)
                    return@launch
                }
                val pkg = context.packageName
                val ok = adb.session(onAwaitingUser = { _ui.update { it.copy(state = "waiting") } }) {
                    _ui.update { it.copy(state = "granting") }
                    // 用真实的用户号：API 34 的 appwidget 命令把 current 原样传给系统服务（-2），会被拒绝
                    val user = android.os.Process.myUid() / PER_USER_RANGE
                    val granted = shell("appwidget grantbind --package $pkg --user $user")
                    if (granted.isNotBlank()) Log.w(TAG, "grantbind: ${granted.trim().take(200)}")
                    if (needsTvListings()) shell("pm grant --user $user $pkg $PERMISSION_TV_LISTINGS")
                    val verified = withContext(Dispatchers.Main) { verifier() }
                    val current = _ui.value
                    if (verified && current.restoreAdb && current.adbWasEnabled == false) {
                        // 最后一条，单独发送：adbd 随之退出，连接断开即视为成功
                        shell("settings put global adb_enabled 0", mayDisconnect = true)
                    }
                    verified
                }
                if (!ok) Log.w(TAG, "grant not verified")
                if (ok) {
                    destroyKey()
                    _ui.update { it.copy(state = "done", keyPresent = keyPresent()) }
                    onGranted?.invoke()
                } else {
                    fail(connectError = false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: AdbException.ConnectFailed) {
                Log.w(TAG, "connect failed: ${e.message}")
                fail(connectError = true)
            } catch (e: Exception) {
                // 取消、60 秒无响应、协议错误：回到第 ③ 步，可以重试
                Log.w(TAG, "session failed: ${e.javaClass.simpleName}: ${e.message}", e)
                fail(connectError = false)
            }
        }
    }

    private fun fail(connectError: Boolean) {
        _ui.update { it.copy(state = "failed", connectError = connectError) }
    }

    private fun registerObservers() {
        if (observing) return
        val resolver = context.contentResolver
        try {
            resolver.registerContentObserver(
                Settings.Global.getUriFor(Settings.Global.DEVELOPMENT_SETTINGS_ENABLED),
                false,
                observer,
            )
            resolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ADB_ENABLED), false, observer)
            observing = true
        } catch (_: Exception) {
        }
    }

    private fun unregisterObservers() {
        if (!observing) return
        observing = false
        try {
            context.contentResolver.unregisterContentObserver(observer)
        } catch (_: Exception) {
        }
    }

    private fun readDev(): Boolean = readGlobal(Settings.Global.DEVELOPMENT_SETTINGS_ENABLED)

    private fun readAdb(): Boolean = readGlobal(Settings.Global.ADB_ENABLED)

    private fun readGlobal(name: String): Boolean = try {
        Settings.Global.getInt(context.contentResolver, name, 0) != 0
    } catch (_: Exception) {
        false
    }

    private fun needsTvListings(): Boolean {
        if (Build.VERSION.SDK_INT < 26) return false
        val present = try {
            context.packageManager.resolveContentProvider(TV_AUTHORITY, 0) != null
        } catch (_: Exception) {
            false
        }
        return present && context.checkSelfPermission(PERMISSION_TV_LISTINGS) != PackageManager.PERMISSION_GRANTED
    }

    private fun keyPresent(): Boolean = try {
        key.exists()
    } catch (_: Exception) {
        false
    }

    private fun destroyKey() {
        try {
            key.destroy()
        } catch (_: Exception) {
        }
    }

    private companion object {
        const val TAG = "LocalAuth"
        /** UserHandle.PER_USER_RANGE：uid = 用户号 × 100000 + 应用 id。 */
        const val PER_USER_RANGE = 100_000
        const val PROBE_TIMEOUT_MS = 300
        const val TV_AUTHORITY = "android.media.tv"
        const val PERMISSION_TV_LISTINGS = "android.permission.READ_TV_LISTINGS"
    }
}

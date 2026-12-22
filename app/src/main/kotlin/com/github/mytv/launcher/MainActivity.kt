package com.github.mytv.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.FrameMetrics
import android.view.Window
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import com.github.mytv.core.designsystem.MyLauncherTheme
import com.github.mytv.feature.organizer.LocalNetworkAccess
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class MainActivity : ComponentActivity() {
    private lateinit var model: LauncherModel
    private var createdAt = 0L
    private var frameListener: Window.OnFrameMetricsAvailableListener? = null
    private val frameHandler = Handler(Looper.getMainLooper())
    private val frameDurations = LongArray(600)
    private var frameCount = 0
    private var frameWindowStart = 0L
    private var downgradeNoticeShown = false
    private val localNetworkPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            Log.i("MainActivity", "ACCESS_LOCAL_NETWORK granted=$granted")
        }

    /**
     * Android 17 blocks the transfer server's LAN sockets without
     * ACCESS_LOCAL_NETWORK (ADR-005). Asked when the page the user is looking at
     * needs it; the server keeps running either way — the grant is per UID and
     * already listening sockets become reachable again.
     */
    private fun requestLocalNetworkAccess() {
        if (LocalNetworkAccess.shouldRequest(this)) {
            localNetworkPermission.launch(LocalNetworkAccess.PERMISSION)
        }
    }

    private val tvListingsPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
            getSharedPreferences(PERMISSION_PREFS, MODE_PRIVATE).edit().putBoolean(KEY_TV_LISTINGS_ASKED, true).apply()
            model.recheckTvListings()
        }

    /**
     * 「频道与节目」的「允许」（v4 §4.1）：系统还能弹窗时弹窗；
     * 拒绝过且系统已不再弹窗时，打开本应用的应用信息页。
     */
    private fun requestTvListings() {
        if (Build.VERSION.SDK_INT < 26) return
        val asked = getSharedPreferences(PERMISSION_PREFS, MODE_PRIVATE).getBoolean(KEY_TV_LISTINGS_ASKED, false)
        if (asked && !shouldShowRequestPermissionRationale(PERMISSION_TV_LISTINGS)) {
            try {
                startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
                )
            } catch (_: Exception) {
                tvListingsPermission.launch(PERMISSION_TV_LISTINGS)
            }
            return
        }
        tvListingsPermission.launch(PERMISSION_TV_LISTINGS)
    }

    private val homeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_CLOSE_SYSTEM_DIALOGS &&
                intent.getStringExtra("reason") == "homekey"
            ) {
                model.onHomeRequested()
            }
        }
    }
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_ON) {
                model.onScreenOn()
            } else if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                model.onScreenOff()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        var settingsReady = false
        splashScreen.setKeepOnScreenCondition { !settingsReady }
        super.onCreate(savedInstanceState)
        LauncherAppLog.init(this)
        LauncherAppLog.i("App", "MainActivity created resumeSession=${savedInstanceState != null}")
        createdAt = SystemClock.elapsedRealtime()
        model = LauncherModel(this, resumeSession = savedInstanceState != null)
        model.localNetworkRequester = { requestLocalNetworkAccess() }
        model.tvListingsRequester = { requestTvListings() }
        lifecycleScope.launch {
            val ready = runCatching {
                withTimeoutOrNull(2_000L) { model.settingsReady.first { it } } != null
            }.getOrDefault(false)
            val surface = if (ready) {
                runCatching { model.startupSurfaceArgb() }.getOrNull()
            } else {
                null
            }
            val background = surface ?: resources.getColor(R.color.splash_surface, theme)
            runCatching { window.setBackgroundDrawable(ColorDrawable(background)) }
            settingsReady = true
        }
        val homeFilter = IntentFilter(Intent.ACTION_CLOSE_SYSTEM_DIALOGS)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(homeReceiver, homeFilter, Context.RECEIVER_NOT_EXPORTED)
            registerReceiver(
                screenReceiver,
                IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_ON)
                    addAction(Intent.ACTION_SCREEN_OFF)
                },
                Context.RECEIVER_NOT_EXPORTED,
            )
        } else {
            registerReceiver(homeReceiver, homeFilter)
            registerReceiver(
                screenReceiver,
                IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_ON)
                    addAction(Intent.ACTION_SCREEN_OFF)
                },
            )
        }
        if (android.os.Build.VERSION.SDK_INT >= 24) {
            val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
                val duration = try {
                    metrics.getMetric(FrameMetrics.TOTAL_DURATION)
                } catch (_: Throwable) {
                    return@OnFrameMetricsAvailableListener
                }
                FrameStats.record(duration)
                if (frameCount < frameDurations.size) frameDurations[frameCount++] = duration
                val now = SystemClock.elapsedRealtime()
                if (frameWindowStart == 0L) frameWindowStart = now
                if (now - frameWindowStart >= 3000 && frameCount >= 30) {
                    val sorted = frameDurations.copyOf(frameCount).apply { sort() }
                    val p95 = sorted[(frameCount - 1) * 95 / 100]
                    frameCount = 0
                    frameWindowStart = now
                    if (p95 > 16_700_000L && model.onFrameBudgetExceeded() && !downgradeNoticeShown) {
                        downgradeNoticeShown = true
                        Toast.makeText(this, getString(R.string.glass_downgraded), Toast.LENGTH_LONG).show()
                    }
                }
            }
            window.addOnFrameMetricsAvailableListener(listener, frameHandler)
            frameListener = listener
        }
        setContent {
            val highContrast = remember {
                derivedStateOf { model.highContrastFocus || model.restrictedMode == "elders" }
            }
            val frozen = remember { derivedStateOf { model.frozenBackdrop } }
            MyLauncherTheme(
                colors = model.theme.colors,
                transitioning = model.theme.transitionState,
                highContrastFocus = highContrast,
                frozenBackdrop = frozen,
            ) {
                LauncherRoot(model)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (SystemClock.elapsedRealtime() - createdAt < 2000) return
        if (intent.getBooleanExtra("kids_lock", false)) {
            model.showKidsLock()
            return
        }
        model.onHomeRequested()
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (event.action == android.view.KeyEvent.ACTION_DOWN && model.overlay == "pin") {
            val code = event.keyCode
            if (code in android.view.KeyEvent.KEYCODE_0..android.view.KeyEvent.KEYCODE_9) {
                model.onPinDigit(('0' + (code - android.view.KeyEvent.KEYCODE_0)))
                return true
            }
            if (code == android.view.KeyEvent.KEYCODE_DEL) {
                model.onPinBackspace()
                return true
            }
        }
        if (event.keyCode == android.view.KeyEvent.KEYCODE_TV_INPUT) {
            if (event.action == android.view.KeyEvent.ACTION_UP) model.openInputs()
            return true
        }
        if (event.keyCode == android.view.KeyEvent.KEYCODE_HOME) {
            if (event.action == android.view.KeyEvent.ACTION_UP) model.onHomeRequested()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onResume() {
        super.onResume()
        model.onHostResumed()
        model.recheckTvListings()
        model.refresh()
        if (model.page == "organizer" || model.page == "mine" || model.page.startsWith("harness")) {
            requestLocalNetworkAccess()
        }
    }

    override fun onPause() {
        model.onHostPaused()
        super.onPause()
    }

    override fun onStop() {
        model.onHostStopped()
        super.onStop()
    }

    override fun onDestroy() {
        frameListener?.let { window.removeOnFrameMetricsAvailableListener(it) }
        frameListener = null
        try {
            unregisterReceiver(homeReceiver)
        } catch (_: Throwable) {
        }
        try {
            unregisterReceiver(screenReceiver)
        } catch (_: Throwable) {
        }
        super.onDestroy()
    }
}

private const val PERMISSION_PREFS = "launcher_permissions"
private const val KEY_TV_LISTINGS_ASKED = "tv_listings_asked"
private const val PERMISSION_TV_LISTINGS = "android.permission.READ_TV_LISTINGS"

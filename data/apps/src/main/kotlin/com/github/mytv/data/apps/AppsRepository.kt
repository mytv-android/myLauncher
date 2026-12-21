package com.github.mytv.data.apps

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Process
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class AppsRepository(private val context: Context) {
    private val launcherApps =
        context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
    private val organizerPrefs =
        context.getSharedPreferences("launcher_organizer", Context.MODE_PRIVATE)
    private val labelListener =
        android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> refresh() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _apps = MutableStateFlow<List<AppEntry>>(emptyList())
    val apps: StateFlow<List<AppEntry>> = _apps.asStateFlow()
    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    private val callback = object : LauncherApps.Callback() {
        override fun onPackageRemoved(packageName: String, user: android.os.UserHandle?) = refresh()
        override fun onPackageAdded(packageName: String, user: android.os.UserHandle?) = refresh()
        override fun onPackageChanged(packageName: String, user: android.os.UserHandle?) = refresh()
        override fun onPackagesAvailable(
            packageNames: Array<out String>?,
            user: android.os.UserHandle?,
            replacing: Boolean,
        ) = refresh()

        override fun onPackagesUnavailable(
            packageNames: Array<out String>?,
            user: android.os.UserHandle?,
            replacing: Boolean,
        ) = refresh()
    }

    /**
     * 刷新请求合并后逐个执行：安装回调、改名、换图标与回到前台常在同一刻触发，
     * 并行加载会在多个线程上同时绘制同一个矢量图标（API 23 上会损坏 Skia 路径而崩溃）。
     */
    private val refreshRequests = Channel<Unit>(Channel.CONFLATED)

    init {
        launcherApps.registerCallback(callback)
        organizerPrefs.registerOnSharedPreferenceChangeListener(labelListener)
        scope.launch {
            for (request in refreshRequests) {
                try {
                    _apps.value = load()
                } catch (_: Exception) {
                } finally {
                    _loaded.value = true
                }
            }
        }
        refresh()
    }

    fun refresh() {
        refreshRequests.trySend(Unit)
    }

    private fun load(): List<AppEntry> {
        val user = Process.myUserHandle()
        val seen = HashSet<String>()
        val out = ArrayList<AppEntry>()
        val activities = try {
            launcherApps.getActivityList(null, user)
        } catch (_: Exception) {
            emptyList()
        }
        for (activity in activities) {
            val info = activity.applicationInfo
            val component = activity.componentName
            if (component.packageName == context.packageName) continue
            val key = "${component.packageName}/${component.className}"
            if (!seen.add(key)) continue
            val label = organizerPrefs.getString("label:$key", null) ?: try {
                activity.label.toString()
            } catch (_: Exception) {
                component.packageName
            }
            // 手机网页「更换图标」设置的图标优先；有自定义图标时应用页不用 banner，用图标加名称合成
            val customIcon = CustomIcons.fileFor(context, key)?.let { CustomIcons.load(it, 144) }
            val icon = customIcon ?: try {
                val drawable = if (android.os.Build.VERSION.SDK_INT >= 25) {
                    activity.getBadgedIcon(0)
                } else {
                    activity.getIcon(0)
                }
                drawable.toBitmap(144, 144)
            } catch (_: Exception) {
                null
            }
            val banner = if (customIcon != null) null else try {
                info.loadBanner(context.packageManager)?.toBitmap(480, 270)
            } catch (_: Exception) {
                null
            }
            val packageInfo = try {
                context.packageManager.getPackageInfo(component.packageName, 0)
            } catch (_: Exception) {
                null
            }
            val versionCode = packageInfo?.let {
                if (android.os.Build.VERSION.SDK_INT >= 28) it.longVersionCode else it.versionCode.toLong()
            } ?: 0L
            out += AppEntry(
                component.packageName,
                component.className,
                label,
                icon,
                banner,
                versionCode,
                packageInfo?.lastUpdateTime ?: 0L,
                iconKey = if (customIcon != null) "custom:${CustomIcons.versionOf(context, key)}" else "",
            )
        }
        return out.sortedWith(
            compareByDescending<AppEntry> { it.lastUpdateTime }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.label },
        )
    }

    fun launch(entry: AppEntry): Boolean {
        val component = ComponentName(entry.packageName, entry.className)
        return try {
            val intent = Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(component)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            try {
                launcherApps.startMainActivity(component, Process.myUserHandle(), null, null)
                true
            } catch (_: Exception) {
                false
            }
        }
    }
}

private fun Drawable.toBitmap(width: Int, height: Int): Bitmap {
    if (this is BitmapDrawable && bitmap != null) {
        val source = bitmap
        if (source.width == width && source.height == height) return source
        return Bitmap.createScaledBitmap(source, width, height, true)
    }
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    // mutate() 让绘制不碰资源缓存里共享的状态，别的线程同时绘制同一图标也不互相干扰
    val own = mutate()
    own.setBounds(0, 0, width, height)
    own.draw(canvas)
    return bitmap
}

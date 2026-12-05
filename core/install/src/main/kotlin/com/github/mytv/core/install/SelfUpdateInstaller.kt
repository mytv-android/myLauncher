package com.github.mytv.core.install

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import java.io.File

/** Installs the launcher's own APK through a system PackageInstaller session. */
class SelfUpdateInstaller(
    private val context: Context,
    private val resultIntent: Intent,
) {
    private val installer: PackageInstaller = context.packageManager.packageInstaller
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun abandonStale() {
        val sessionId = prefs.getInt(KEY_SESSION_ID, 0)
        prefs.edit().remove(KEY_SESSION_ID).commit()
        if (sessionId == 0) return
        runCatching { installer.abandonSession(sessionId) }
    }

    /**
     * Writes and commits the APK. The caller must invoke this off the main thread.
     * After a successful commit the session belongs to the system and is not abandoned.
     */
    fun install(apk: File): Int {
        abandonStale()
        val params = PackageInstaller.SessionParams(
            PackageInstaller.SessionParams.MODE_FULL_INSTALL,
        ).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                setInstallReason(PackageManager.INSTALL_REASON_USER)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                setPackageSource(PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE)
            }
        }

        val sessionId = installer.createSession(params)
        prefs.edit().putInt(KEY_SESSION_ID, sessionId).commit()
        try {
            installer.openSession(sessionId).use { session ->
                apk.inputStream().use { input ->
                    session.openWrite("base.apk", 0, apk.length()).use { output ->
                        input.copyTo(output, 64 * 1024)
                        session.fsync(output)
                    }
                }
                val requestCode = sessionId
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        PendingIntent.FLAG_MUTABLE
                    } else {
                        0
                    }
                val pending = PendingIntent.getBroadcast(
                    context,
                    requestCode,
                    Intent(resultIntent),
                    flags,
                )
                session.commit(pending.intentSender)
            }
            clearTrackedSession()
            return sessionId
        } catch (error: Throwable) {
            runCatching { installer.abandonSession(sessionId) }
            prefs.edit().remove(KEY_SESSION_ID).commit()
            throw error
        }
    }

    fun clearTrackedSession() {
        prefs.edit().remove(KEY_SESSION_ID).commit()
    }

    companion object {
        private const val PREFS_NAME = "launcher_self_update"
        private const val KEY_SESSION_ID = "session_id"

        fun clearTrackedSession(context: Context) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_SESSION_ID)
                .commit()
        }
    }
}

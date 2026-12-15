package com.github.mytv.launcher.update

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.widget.Toast
import com.github.mytv.core.install.SelfUpdateInstaller
import com.github.mytv.core.update.UpdateInstallEvents
import com.github.mytv.core.update.UpdateInstallFailure
import com.github.mytv.core.update.UpdateInstallResult
import com.github.mytv.core.update.UpdateInstallStore
import com.github.mytv.core.update.UpdateNotifications
import com.github.mytv.core.update.updateInstallFailureFor
import com.github.mytv.launcher.R

class InstallStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_INSTALL_STATUS) return
        SelfUpdateInstaller.clearTrackedSession(context)
        val status = intent.getIntExtra(
            PackageInstaller.EXTRA_STATUS,
            PackageInstaller.STATUS_FAILURE,
        )
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = confirmIntent(intent)
                if (confirm == null) {
                    publishFailure(context, status)
                    return
                }
                val result = UpdateInstallResult(
                    status = status,
                    failure = UpdateInstallFailure.OTHER,
                )
                UpdateInstallStore.save(context, result)
                UpdateInstallEvents.publish(result)
                val launched = runCatching {
                    context.startActivity(
                        Intent(confirm).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }.isSuccess
                if (!launched) showConfirmNotification(context, confirm)
            }
            PackageInstaller.STATUS_SUCCESS -> {
                val result = UpdateInstallResult(status, null)
                UpdateInstallStore.save(context, result)
                UpdateInstallEvents.publish(result)
            }
            else -> publishFailure(context, status)
        }
    }

    private fun publishFailure(context: Context, status: Int) {
        val failure = updateInstallFailureFor(status)
        val result = UpdateInstallResult(status, failure)
        UpdateInstallStore.save(context, result)
        UpdateInstallEvents.publish(result)
        if (status == PackageInstaller.STATUS_FAILURE_BLOCKED) {
            Toast.makeText(context, R.string.update_unknown_sources, Toast.LENGTH_LONG).show()
        }
    }

    private fun confirmIntent(intent: Intent): Intent? = if (Build.VERSION.SDK_INT >= 33) {
        intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
    } else {
        @Suppress("DEPRECATION")
        intent.getParcelableExtra(Intent.EXTRA_INTENT)
    }

    private fun showConfirmNotification(context: Context, confirm: Intent) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.install_notification_channel),
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = context.getString(R.string.install_notification_text)
                },
            )
        }
        val canNotify = Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!canNotify) {
            Toast.makeText(context, R.string.update_waiting_install, Toast.LENGTH_LONG).show()
            return
        }
        val pending = PendingIntent.getActivity(
            context,
            0,
            Intent(confirm),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(context, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }
        val notification = builder
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(context.getString(R.string.install_notification_title))
            .setContentText(context.getString(R.string.install_notification_text))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setPriority(Notification.PRIORITY_HIGH)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }

    companion object {
        const val ACTION_INSTALL_STATUS = "com.github.mytv.launcher.action.INSTALL_STATUS"
        private const val CHANNEL_ID = "self_update_install"
        private const val NOTIFICATION_ID = UpdateNotifications.NOTIFICATION_ID
    }
}

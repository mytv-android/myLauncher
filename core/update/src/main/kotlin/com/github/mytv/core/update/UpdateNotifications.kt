package com.github.mytv.core.update

import android.app.NotificationManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast

object UpdateNotifications {
    const val NOTIFICATION_ID = 0x55444154

    fun cancelPermissionNotification(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        manager?.cancel(NOTIFICATION_ID)
    }

    fun showFailure(context: Context) {
        val appContext = context.applicationContext
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(
                appContext,
                R.string.update_system_installer_unavailable,
                Toast.LENGTH_LONG,
            ).show()
        }
    }
}

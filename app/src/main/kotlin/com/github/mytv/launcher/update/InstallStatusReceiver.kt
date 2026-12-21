package com.github.mytv.launcher.update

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
                    publishFailure(context, PackageInstaller.STATUS_FAILURE)
                    return
                }
                val launched = runCatching {
                    context.startActivity(
                        Intent(confirm).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }.isSuccess
                if (launched) {
                    val result = UpdateInstallResult(
                        status = status,
                        failure = UpdateInstallFailure.OTHER,
                    )
                    UpdateInstallStore.save(context, result)
                    UpdateInstallEvents.publish(result)
                } else {
                    // No activity handles the confirmation intent on this ROM: report a
                    // generic failure so UpdateManager uses its system-installer fallback.
                    publishFailure(context, PackageInstaller.STATUS_FAILURE)
                }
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

    companion object {
        const val ACTION_INSTALL_STATUS = "com.github.mytv.launcher.action.INSTALL_STATUS"
    }
}

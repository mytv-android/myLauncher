package com.github.mytv.launcher.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.github.mytv.core.install.SelfUpdateInstaller
import java.io.File

class PackageReplacedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        SelfUpdateInstaller.clearTrackedSession(context)
        File(context.filesDir, "updates").deleteRecursively()
    }
}

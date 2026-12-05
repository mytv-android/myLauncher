package com.github.mytv.core.update

import android.content.Context

object UpdateInstallStore {
    private const val PREFS_NAME = "launcher_self_update_result"
    private const val KEY_STATUS = "status"
    private const val KEY_FAILURE = "failure"

    fun save(context: Context, result: UpdateInstallResult) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_STATUS, result.status)
            .putString(KEY_FAILURE, result.failure?.name)
            .commit()
    }

    fun consume(context: Context): UpdateInstallResult? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.contains(KEY_STATUS)) return null
        val status = prefs.getInt(KEY_STATUS, 0)
        val failure = prefs.getString(KEY_FAILURE, null)?.let { name ->
            runCatching { UpdateInstallFailure.valueOf(name) }.getOrNull()
        }
        prefs.edit().remove(KEY_STATUS).remove(KEY_FAILURE).commit()
        return UpdateInstallResult(status, failure)
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_STATUS)
            .remove(KEY_FAILURE)
            .apply()
    }
}

package com.github.mytv.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.tv.TvContract
import android.provider.BaseColumns
import com.github.mytv.data.channels.ChannelStateStore
import com.github.mytv.data.series.SeriesTrust

class ChannelRequestReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            "android.media.tv.action.CHANNEL_BROWSABLE_REQUESTED" -> handleRequest(context, intent)
            "android.media.tv.action.INITIALIZE_PROGRAMS" -> {
                context.getSharedPreferences("channel_state", Context.MODE_PRIVATE)
                    .edit()
                    .putLong("refresh", System.currentTimeMillis())
                    .apply()
            }
        }
    }

    /**
     * 第一次请求批准、之后的请求待处理（v4 §4.2）。桌面进程可能不在，直接写审批表；
     * 审批表的监听会让运行中的桌面刷新。查询不带 selection（无 ACCESS_ALL_EPG_DATA 时会抛异常）。
     */
    private fun handleRequest(context: Context, intent: Intent) {
        val channelId = intent.getLongExtra("android.media.tv.extra.CHANNEL_ID", -1L)
        if (channelId <= 0) return
        var pkg: String? = intent.getStringExtra("android.media.tv.extra.PACKAGE_NAME")
        var key: String? = null
        try {
            context.contentResolver.query(
                TvContract.Channels.CONTENT_URI,
                arrayOf(
                    BaseColumns._ID,
                    TvContract.Channels.COLUMN_PACKAGE_NAME,
                    TvContract.Channels.COLUMN_INTERNAL_PROVIDER_ID,
                ),
                null,
                null,
                null,
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    if (cursor.getLong(0) != channelId) continue
                    pkg = cursor.getString(1) ?: pkg
                    key = cursor.getString(2).orEmpty().ifEmpty { "#$channelId" }
                    break
                }
            }
        } catch (_: Exception) {
        }
        val owner = pkg ?: return
        ChannelStateStore.onBrowsableRequested(
            prefs = ChannelStateStore.prefs(context),
            pkg = owner,
            key = key,
            channelId = channelId,
            cert = SeriesTrust.certDigest(context, owner),
            trusted = SeriesTrust.isTrusted(context, owner),
        )
    }
}

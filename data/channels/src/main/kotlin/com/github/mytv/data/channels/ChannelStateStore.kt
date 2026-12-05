package com.github.mytv.data.channels

import android.content.Context
import android.content.SharedPreferences

/**
 * 审批表（v4 §4.2）。键：
 * - `a|包|频道键`：approved / pending / denied
 * - `w|包|频道键`：原因 series / system / first_request / default / user；自动算出的待处理为 auto
 * - `t|包|频道键`：批准时间，主页按它排序
 * - `c|包|频道键`：批准时应用的证书摘要
 * - `q|包`：该包第一个 CHANNEL_BROWSABLE_REQUESTED 对应的频道 _id（-1 表示未知）
 *
 * 自动规则只写一次：频道第一次被看到时算出初始状态，之后只有用户操作能改它。
 */
object ChannelStateStore {
    const val PREFS = "channel_state"

    const val REASON_SERIES = "series"
    const val REASON_SYSTEM = "system"
    const val REASON_FIRST_REQUEST = "first_request"
    const val REASON_DEFAULT = "default"
    const val REASON_USER = "user"
    const val REASON_AUTO = "auto"

    fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun state(prefs: SharedPreferences, pkg: String, key: String): String? = prefs.getString("a|$pkg|$key", null)

    fun reason(prefs: SharedPreferences, pkg: String, key: String): String? = prefs.getString("w|$pkg|$key", null)

    fun approvedAt(prefs: SharedPreferences, pkg: String, key: String): Long = prefs.getLong("t|$pkg|$key", 0L)

    fun firstRequestChannel(prefs: SharedPreferences, pkg: String): Long? =
        if (prefs.contains("q|$pkg")) prefs.getLong("q|$pkg", -1L) else null

    /** 写入一个状态与原因；批准时记录证书与批准时间。 */
    fun write(
        prefs: SharedPreferences,
        pkg: String,
        key: String,
        state: String,
        reason: String,
        cert: String?,
        now: Long = System.currentTimeMillis(),
    ) {
        val edit = prefs.edit()
            .putString("a|$pkg|$key", state)
            .putString("w|$pkg|$key", reason)
        if (state == "approved") {
            edit.putString("c|$pkg|$key", cert.orEmpty())
            if (!prefs.contains("t|$pkg|$key")) edit.putLong("t|$pkg|$key", now)
        } else {
            edit.remove("c|$pkg|$key").remove("t|$pkg|$key")
        }
        edit.apply()
    }

    /**
     * 频道第一次出现时的初始状态（v4 §4.2）。
     * [firstRequested]：该包的第一个 CHANNEL_BROWSABLE_REQUESTED 就是这个频道；
     * [isDefault]：该包 _id 最小的预览频道。
     */
    fun initialState(
        series: Boolean,
        browsable: Boolean,
        firstRequested: Boolean,
        isDefault: Boolean,
    ): Pair<String, String> = when {
        series -> "approved" to REASON_SERIES
        browsable -> "approved" to REASON_SYSTEM
        firstRequested -> "approved" to REASON_FIRST_REQUEST
        isDefault -> "approved" to REASON_DEFAULT
        else -> "pending" to REASON_AUTO
    }

    /**
     * 收到 CHANNEL_BROWSABLE_REQUESTED：该包的第一次请求批准（用户关掉的除外），
     * 之后的请求只给还没有状态的频道记为待处理，已有状态的频道不改。
     * [key] 为 null 表示频道还没出现在 TvProvider 里，留给初始状态计算时按 `q|包` 判断。
     */
    fun onBrowsableRequested(
        prefs: SharedPreferences,
        pkg: String,
        key: String?,
        channelId: Long,
        cert: String?,
        trusted: Boolean,
    ) {
        val first = !prefs.contains("q|$pkg")
        if (first) prefs.edit().putLong("q|$pkg", channelId).apply()
        if (key == null) return
        val stored = state(prefs, pkg, key)
        val reason = reason(prefs, pkg, key)
        when {
            trusted -> if (stored != "approved") write(prefs, pkg, key, "approved", REASON_SERIES, cert)
            first -> if (reason != REASON_USER && stored != "approved") {
                write(prefs, pkg, key, "approved", REASON_FIRST_REQUEST, cert)
            }
            stored == null -> write(prefs, pkg, key, "pending", REASON_AUTO, cert)
        }
    }
}

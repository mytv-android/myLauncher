package com.github.mytv.feature.home

import com.github.mytv.data.apps.AppEntry
import com.github.mytv.data.apps.Folder
import com.github.mytv.data.channels.WatchNextEntry

sealed interface HomeItem {
    val tag: String

    data class Next(
        val entry: WatchNextEntry,
        val inWatchlist: Boolean = false,
    ) : HomeItem {
        override val tag: String
            get() = if (inWatchlist) entry.watchlistKey else entry.key
    }

    data class App(val app: AppEntry) : HomeItem {
        override val tag: String
            get() = app.tag
    }

    data class FolderTile(
        val folder: Folder,
        val apps: List<AppEntry>,
    ) : HomeItem {
        override val tag: String
            get() = "folder:${folder.id}"
    }

    data class Program(val program: com.github.mytv.data.channels.ChannelProgram) : HomeItem {
        override val tag: String
            get() = program.tag
    }

    data object ManageChannels : HomeItem {
        override val tag: String
            get() = "manage_channels"
    }

    data class Widget(val appWidgetId: Int) : HomeItem {
        override val tag: String
            get() = "widget:$appWidgetId"
    }
}

/**
 * Hero 精选的一项（PLAN 第 3 节第 1 条）：已批准频道各取权重最高的节目，不足时用继续观看补足。
 *
 * [entry] 是可播放、可加入片单的形式；频道节目也转换成它，片单里统一按 `wl:` 键保存。
 */
data class HeroItem(
    /** 状态接口里的 hero.key：频道节目是 `prog:…`，继续观看是 `wn:…`。 */
    val key: String,
    val entry: WatchNextEntry,
    /** 来源：频道名，或继续观看所属应用的名称。 */
    val source: String,
    val badge: android.graphics.Bitmap?,
    val fromChannel: Boolean,
    val genre: String? = null,
    val releaseDate: String? = null,
    val program: com.github.mytv.data.channels.ChannelProgram? = null,
)

data class HomeRowData(
    val id: String,
    val title: String,
    val items: List<HomeItem>,
)

data class MenuAction(
    val tag: String,
    val label: String,
)

/**
 * 「此刻」卡（v4 §3.5）：没有频道节目和继续观看时的 Hero。
 * [openLabel] 为最近打开的应用名；没有时只显示「环境模式」一个按钮。
 */
data class MomentHero(
    val clock: String,
    val dateLine: String,
    val openLabel: String?,
    /** 背景是必应每日一图时的署名（copyright 原文），常显。 */
    val credit: String? = null,
)

/**
 * 主页的模式（v4 §3.6）：焦点在顶栏、Hero、第一行或排第二的应用行时是 Hero 态；
 * 第三行起（或第二行不是应用行时）是浏览态。[lift] 是焦点项下方名称会超出屏幕时，
 * Hero、顶栏与各行一起上移的距离（dp）。
 */
data class HomeLayout(
    val focusedRow: Int,
    val browse: Boolean,
    val lift: Float,
)

/** 行高（dp）：标题 27 + 内容。 */
internal fun rowContentTop(row: HomeRowData): Float = if (row.id == "manage") 0f else 27f

internal fun rowHeight(row: HomeRowData): Float = when (row.id) {
    "apps" -> 27f + 76f + 26f
    "widgets" -> 27f + 146f
    "manage" -> 32f
    else -> 27f + 86f
}

internal const val ROW_GAP = 25f

/** Hero 态第一行标题的 y（官方图 289，取 287）。 */
internal const val HERO_FIRST_ROW_Y = 287f

fun homeLayout(rows: List<HomeRowData>, focusTag: String?, forceHero: Boolean): HomeLayout {
    val fi = if (forceHero) -1 else rows.indexOfFirst { row -> row.items.any { it.tag == focusTag } }
    val browse = fi > 1 || (fi == 1 && rows[1].id != "apps")
    var lift = 0f
    if (!browse && fi >= 0) {
        var y = HERO_FIRST_ROW_Y
        for (i in 0 until fi) y += rowHeight(rows[i]) + ROW_GAP
        lift = maxOf(0f, y + rowHeight(rows[fi]) + 14f - 540f)
    }
    return HomeLayout(fi, browse, lift)
}

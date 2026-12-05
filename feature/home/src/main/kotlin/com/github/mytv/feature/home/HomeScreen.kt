package com.github.mytv.feature.home

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.mytv.core.designsystem.AppIconSize
import com.github.mytv.core.designsystem.CardHeight
import com.github.mytv.core.designsystem.ContinueCardHeight
import com.github.mytv.core.designsystem.ContinueCardWidth
import com.github.mytv.core.designsystem.Glyphs
import com.github.mytv.core.designsystem.LauncherCard
import com.github.mytv.core.designsystem.LauncherColors
import com.github.mytv.core.designsystem.LauncherGlyph
import com.github.mytv.core.designsystem.LauncherSurfaceContainerHigh
import com.github.mytv.core.designsystem.LauncherWavyProgress
import com.github.mytv.core.designsystem.LocalLauncherColors
import com.github.mytv.core.designsystem.LocalRowRecompositionObserver
import com.github.mytv.core.designsystem.LocalThemeTransitioning
import com.github.mytv.core.designsystem.RowLeft
import com.github.mytv.core.designsystem.RowTop
import com.github.mytv.core.designsystem.launcherFocusGlow
import com.github.mytv.core.designsystem.launcherFocusRing
import com.github.mytv.core.designsystem.rememberArtwork
import com.github.mytv.core.designsystem.rememberIconAccent
import com.github.mytv.core.tvfocus.LocalTvFocus
import com.github.mytv.core.tvfocus.TvFocusable
import com.github.mytv.data.apps.AppEntry
import com.github.mytv.data.apps.Folder
import com.github.mytv.data.channels.ChannelProgram
import com.github.mytv.data.channels.WatchNextEntry
import com.github.mytv.core.designsystem.R as DsR

/** 选中与焦点按钮的浅色实心（与顶栏 Tab 一致）。 */
private val ButtonLight = Color(0xFFE6F2FF)
private val ButtonInk = Color(0xFF000005)

/** 行标题的灰色（官方图）。 */
private val RowTitleGray = Color(0xFFB9B7BE)

/** 卡片之间的间距；应用行步长 96 = 76 + 20。 */
private val ItemGap = 20.dp

/**
 * 主页（v4 §03）：
 * - Hero 永不隐藏：有内容时是精选，没有时是「此刻」卡；按钮与页码点只在焦点进入 Hero 时出现；
 * - 第一行标题 y 287，卡片顶 y 314；应用行排第二；
 * - 第三行起是浏览态：焦点行卡片顶 y 236，顶部显示信息头。
 */
@Composable
fun HomeScreen(
    enabled: Boolean,
    heroItems: List<HeroItem>,
    heroIndex: Int,
    heroInWatchlist: Boolean,
    moment: MomentHero?,
    rows: List<HomeRowData>,
    appOf: (String) -> AppEntry?,
    onPlayHero: () -> Unit,
    onToggleWatchlist: () -> Unit,
    onOpenRecent: () -> Unit,
    onAmbient: () -> Unit,
    onNextClick: (WatchNextEntry) -> Unit,
    onAppClick: (AppEntry) -> Unit,
    onAppLongClick: (AppEntry, String) -> Unit,
    onFolderClick: (Folder, List<AppEntry>) -> Unit,
    onFolderLongClick: (Folder) -> Unit,
    onProgramClick: (ChannelProgram) -> Unit,
    onProgramLongClick: (ChannelProgram) -> Unit,
    onManageChannels: () -> Unit,
    forceHero: Boolean = false,
    widgetRow: (@Composable (Modifier) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val focus = LocalTvFocus.current
    val focusTag = focus.current?.tag
    val density = LocalDensity.current
    val layout = homeLayout(rows, focusTag, forceHero)
    // HOME 之后（forceHero）焦点也在 Hero 主按钮上，按钮照常出现
    val heroFocused = focusTag?.startsWith("hero:") == true
    val hasHero = heroItems.isNotEmpty() || moment != null

    // 各行的 y：Hero 态第一行标题在 287；浏览态焦点行卡片顶在 236
    val firstRowY = if (layout.browse) {
        var above = 0f
        for (i in 0 until layout.focusedRow) above += rowHeight(rows[i]) + ROW_GAP
        RowTop.value - rowContentTop(rows[layout.focusedRow]) - above
    } else {
        (if (hasHero) HERO_FIRST_ROW_Y else RowTop.value - rowContentTop(rows.firstOrNull() ?: HomeRowData("", "", emptyList()))) -
            layout.lift
    }
    val rowsY = animateIntAsState(
        targetValue = with(density) { firstRowY.dp.roundToPx() },
        animationSpec = tween(320),
        label = "rowsY",
    )
    val heroAlpha by animateFloatAsState(
        targetValue = if (layout.browse) 0f else 1f,
        animationSpec = tween(320),
        label = "heroAlpha",
    )
    val heroLift by animateFloatAsState(
        targetValue = if (layout.browse) 120f else layout.lift,
        animationSpec = tween(320),
        label = "heroLift",
    )

    Box(modifier = modifier.fillMaxSize()) {
        if (hasHero) {
            HeroPanel(
                items = heroItems,
                index = heroIndex,
                inWatchlist = heroInWatchlist,
                moment = moment,
                focused = heroFocused,
                // 浏览态时 Hero 透明但按钮仍可接收焦点请求：BACK 链 行 → Hero → 顶栏（§09）
                enabled = enabled,
                appOf = appOf,
                onPlay = onPlayHero,
                onToggleWatchlist = onToggleWatchlist,
                onOpenRecent = onOpenRecent,
                onAmbient = onAmbient,
                modifier = Modifier.graphicsLayer {
                    alpha = heroAlpha
                    translationY = -heroLift.dp.toPx()
                },
            )
        }
        if (layout.browse) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(RowTop)
                    .pointerInput(Unit) { detectTapGestures { } },
            )
            InfoHeader(focusTag, rows, appOf)
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .wrapContentHeight(Alignment.Top, unbounded = true)
                .offset { IntOffset(0, rowsY.value) },
        ) {
            rows.forEachIndexed { index, row ->
                // 浏览态里焦点行之上的行淡出
                val rowAlpha by animateFloatAsState(
                    targetValue = if (layout.browse && index < layout.focusedRow) 0f else 1f,
                    animationSpec = tween(260),
                    label = "rowAlpha",
                )
                Box(Modifier.graphicsLayer { alpha = rowAlpha }) {
                    if (row.id == "widgets" && widgetRow != null) {
                        Column(modifier = Modifier.fillMaxWidth().height(rowHeight(row).dp)) {
                            RowTitle(row)
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(146.dp)
                                    .testTag("row:${row.id}"),
                            ) {
                                widgetRow(Modifier.padding(start = RowLeft))
                            }
                        }
                    } else {
                        HomeRow(
                            row = row,
                            enabled = enabled,
                            focusTag = focusTag,
                            appOf = appOf,
                            onNextClick = onNextClick,
                            onAppClick = onAppClick,
                            onAppLongClick = onAppLongClick,
                            onFolderClick = onFolderClick,
                            onFolderLongClick = onFolderLongClick,
                            onProgramClick = onProgramClick,
                            onProgramLongClick = onProgramLongClick,
                            onManageChannels = onManageChannels,
                        )
                    }
                }
                Spacer(Modifier.height(ROW_GAP.dp))
            }
        }
    }
}

@Composable
private fun RowTitle(row: HomeRowData) {
    if (row.id == "manage") return
    val title = when (row.id) {
        "continue" -> stringResource(DsR.string.row_continue)
        "watchlist" -> stringResource(DsR.string.row_watchlist)
        "apps" -> stringResource(DsR.string.row_apps)
        else -> row.title
    }
    Text(
        text = title,
        color = RowTitleGray,
        fontSize = 14.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        modifier = Modifier
            .padding(start = RowLeft)
            .height(27.dp),
    )
}

/** 浏览态的信息头（y 56）：来源、标题、标签与简介。 */
@Composable
private fun InfoHeader(
    focusTag: String?,
    rows: List<HomeRowData>,
    appOf: (String) -> AppEntry?,
) {
    var source: String? = null
    var badgePkg: String? = null
    var title: String? = null
    var meta: String? = null
    var description: String? = null
    for (row in rows) {
        val item = row.items.firstOrNull { it.tag == focusTag } ?: continue
        when (item) {
            is HomeItem.Next -> {
                source = appOf(item.entry.packageName)?.label
                badgePkg = item.entry.packageName
                title = item.entry.title
                meta = watchSubtitle(item.entry)
                description = item.entry.description
            }
            is HomeItem.Program -> {
                source = row.title
                badgePkg = item.program.packageName
                title = item.program.title
                meta = programMeta(item.program.genre, item.program.releaseDate)
                description = item.program.description
            }
            else -> Unit
        }
        break
    }
    val shownTitle = title ?: return
    val colors = LocalLauncherColors.current.value
    Column(
        modifier = Modifier
            .padding(start = RowLeft, top = 56.dp)
            .width(560.dp)
            .testTag("info"),
    ) {
        SourceLine(source, badgePkg?.let { appOf(it)?.icon }, colors)
        Text(
            text = shownTitle,
            color = colors.onSurface,
            fontSize = 34.sp,
            lineHeight = 40.sp,
            fontWeight = FontWeight.Normal,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 8.dp),
        )
        meta?.takeIf { it.isNotBlank() }?.let {
            Text(
                text = it,
                color = colors.onSurfaceVariant,
                fontSize = 14.sp,
                maxLines = 1,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        description?.takeIf { it.isNotBlank() }?.let {
            Text(
                text = it,
                color = colors.onSurfaceVariant,
                fontSize = 14.sp,
                lineHeight = 21.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .padding(top = 8.dp)
                    .width(520.dp),
            )
        }
    }
}

@Composable
private fun SourceLine(text: String?, badge: android.graphics.Bitmap?, colors: LauncherColors) {
    if (text.isNullOrBlank() && badge == null) return
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.height(22.dp),
    ) {
        if (badge != null) {
            Image(
                bitmap = remember(badge) { badge.asImageBitmap() },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(22.dp)
                    .clip(RoundedCornerShape(6.dp)),
            )
        }
        if (!text.isNullOrBlank()) {
            Text(
                text = text,
                color = colors.onSurface,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun programMeta(genre: String?, releaseDate: String?): String =
    listOfNotNull(
        genre?.split(',')?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() },
        releaseDate?.trim()?.takeIf { it.isNotEmpty() },
    ).joinToString(" · ")

/** Hero 文字块的底边（y 265）；按钮行（高 32）出现时文字块上移 46。 */
private const val HERO_TEXT_BOTTOM = 265f
private const val HERO_BUTTON_SHIFT = 46f

@Composable
private fun HeroPanel(
    items: List<HeroItem>,
    index: Int,
    inWatchlist: Boolean,
    moment: MomentHero?,
    focused: Boolean,
    enabled: Boolean,
    appOf: (String) -> AppEntry?,
    onPlay: () -> Unit,
    onToggleWatchlist: () -> Unit,
    onOpenRecent: () -> Unit,
    onAmbient: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hero = items.getOrNull(index)
    val reveal by animateFloatAsState(
        targetValue = if (focused) 1f else 0f,
        animationSpec = tween(400),
        label = "heroReveal",
    )
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(HERO_TEXT_BOTTOM.dp)
            .testTag("hero"),
    ) {
        // 文字块：底边 265，按钮出现时上移 46
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = RowLeft)
                .graphicsLayer { translationY = -HERO_BUTTON_SHIFT.dp.toPx() * reveal },
        ) {
            if (hero != null) {
                Crossfade(targetState = hero, animationSpec = tween(320), label = "heroText") { item ->
                    HeroText(item, appOf)
                }
            } else if (moment != null) {
                MomentText(moment)
            }
        }
        val credit = moment?.credit
        if (hero == null && !credit.isNullOrBlank()) {
            // 必应署名常显：y 266 右对齐（v4 §3.5）
            Text(
                text = credit,
                color = Color.White.copy(alpha = 0.72f),
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .offset(y = 16.dp)
                    .padding(end = RowLeft)
                    .widthIn(max = 360.dp)
                    .testTag("wallpaper:copyright"),
            )
        }
        // 按钮行 y 233–265，页码点在同一行右对齐 x 902；焦点不在 Hero 时透明（仍可接收焦点请求）
        Row(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .height(32.dp)
                .padding(start = RowLeft, end = RowLeft)
                .graphicsLayer { alpha = reveal },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (hero != null) {
                HeroButton(
                    tag = "hero:play",
                    label = stringResource(
                        if (hero.entry.playbackPositionMillis > 0) DsR.string.hero_resume else DsR.string.hero_play,
                    ),
                    glyph = Glyphs.PLAY,
                    enabled = enabled,
                    onClick = onPlay,
                )
                HeroButton(
                    tag = "hero:watchlist",
                    label = stringResource(
                        if (inWatchlist) DsR.string.hero_watchlist_added else DsR.string.hero_watchlist,
                    ),
                    glyph = if (inWatchlist) Glyphs.CHECK else Glyphs.PLUS,
                    enabled = enabled,
                    onClick = onToggleWatchlist,
                )
            } else if (moment != null) {
                val label = moment.openLabel
                if (label != null) {
                    HeroButton(
                        tag = "hero:open",
                        label = stringResource(R.string.hero_open, label),
                        glyph = Glyphs.PLAY,
                        enabled = enabled,
                        onClick = onOpenRecent,
                    )
                }
                HeroButton(
                    tag = "hero:ambient",
                    label = stringResource(R.string.hero_ambient),
                    glyph = Glyphs.AMBIENT,
                    enabled = enabled,
                    onClick = onAmbient,
                )
            }
            Spacer(Modifier.weight(1f))
            if (items.size > 1) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items.forEachIndexed { i, _ ->
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(if (i == index) Color.White else Color.White.copy(alpha = 0.38f)),
                        )
                    }
                }
            }
        }
    }
}

private val HeroShadow = TextStyle(
    shadow = Shadow(color = Color(0x55000000), offset = Offset(0f, 2f), blurRadius = 18f),
)

/** 精选：标志（应用图标 + 名称）→ 44sp 常规字重标题（最多两行）→「标签 | 简介」一行。 */
@Composable
private fun HeroText(item: HeroItem, appOf: (String) -> AppEntry?) {
    val app = appOf(item.entry.packageName)
    val tag = if (item.fromChannel) item.source else stringResource(DsR.string.row_continue)
    val description = item.entry.description?.takeIf { it.isNotBlank() }
        ?: if (item.fromChannel) programMeta(item.genre, item.releaseDate) else watchSubtitle(item.entry)
    Column {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(22.dp)) {
            val icon = app?.icon ?: item.badge
            if (icon != null) {
                Image(
                    bitmap = remember(icon) { icon.asImageBitmap() },
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(22.dp)
                        .clip(RoundedCornerShape(6.dp)),
                )
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text = app?.label ?: item.source,
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                style = HeroShadow,
            )
        }
        Text(
            text = item.entry.title,
            color = Color.White,
            fontSize = 44.sp,
            lineHeight = 49.sp,
            fontWeight = FontWeight.Normal,
            style = HeroShadow,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .padding(top = 10.dp, bottom = 8.dp)
                .width(560.dp),
        )
        HeroLine(tag = tag, description = description)
    }
}

@Composable
private fun HeroLine(tag: String?, description: String?) {
    Row(
        modifier = Modifier
            .widthIn(max = 780.dp)
            .height(24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!tag.isNullOrBlank()) {
            Text(
                text = tag,
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                style = HeroShadow,
            )
        }
        if (!tag.isNullOrBlank() && !description.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .width(1.5.dp)
                    .height(22.dp)
                    .background(Color.White.copy(alpha = 0.7f)),
            )
        }
        if (!description.isNullOrBlank()) {
            Text(
                text = description,
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = HeroShadow,
            )
        }
    }
}

/** 「此刻」卡：64sp 细体时钟，下面一行日期 · 农历 · 天气。 */
@Composable
private fun MomentText(moment: MomentHero) {
    Column {
        Text(
            text = moment.clock,
            color = Color.White,
            fontSize = 64.sp,
            lineHeight = 64.sp,
            fontWeight = FontWeight.Light,
            style = HeroShadow.copy(fontFeatureSettings = "tnum"),
            modifier = Modifier.padding(bottom = 12.dp),
        )
        HeroLine(tag = null, description = moment.dateLine)
    }
}

@Composable
private fun HeroButton(
    tag: String,
    label: String,
    glyph: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    TvFocusable(
        tag = tag,
        enabled = enabled,
        scaleOnFocus = 1.06f,
        shape = shape,
        onClick = onClick,
    ) { focused ->
        val foreground = if (focused) ButtonInk else Color.White
        Row(
            modifier = Modifier
                .height(32.dp)
                .launcherFocusRing(focused, shape)
                .clip(shape)
                .background(if (focused) ButtonLight else Color.White.copy(alpha = 0.18f))
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            LauncherGlyph(path = glyph, color = foreground, size = 16.dp)
            Text(text = label, color = foreground, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

@Composable
private fun HomeRow(
    row: HomeRowData,
    enabled: Boolean,
    focusTag: String?,
    appOf: (String) -> AppEntry?,
    onNextClick: (WatchNextEntry) -> Unit,
    onAppClick: (AppEntry) -> Unit,
    onAppLongClick: (AppEntry, String) -> Unit,
    onFolderClick: (Folder, List<AppEntry>) -> Unit,
    onFolderLongClick: (Folder) -> Unit,
    onProgramClick: (ChannelProgram) -> Unit,
    onProgramLongClick: (ChannelProgram) -> Unit,
    onManageChannels: () -> Unit,
) {
    val density = LocalDensity.current
    val transitioning = LocalThemeTransitioning.current
    val observer = LocalRowRecompositionObserver.current
    SideEffect {
        if (transitioning.value) observer?.invoke()
    }
    val gap = ItemGap
    val focusedIndex = row.items.indexOfFirst { it.tag == focusTag }
    val starts = FloatArray(row.items.size)
    val widths = FloatArray(row.items.size)
    run {
        var acc = 0f
        row.items.forEachIndexed { i, item ->
            starts[i] = acc
            widths[i] = itemWidth(item)
            acc += widths[i] + gap.value
        }
    }
    val before = if (focusedIndex > 0) starts[focusedIndex] else 0f
    val configuration = LocalConfiguration.current
    val isChannelRow = row.id.startsWith("ch:")
    val screenPx = with(density) { configuration.screenWidthDp.dp.roundToPx() }
    val marginPx = with(density) { RowLeft.roundToPx() }
    // 行首对齐左边距；之后焦点项保持在屏内即可
    var channelScroll by remember(row.id) { mutableIntStateOf(marginPx) }
    val target = if (isChannelRow && row.items.isNotEmpty()) {
        // 频道行：焦点项保持在屏内即可，不贴左
        val totalPx = with(density) { (starts.last() + widths.last()).dp.roundToPx() }
        val focusItem = row.items.getOrNull(focusedIndex) ?: row.items.first()
        val itemPx = with(density) { itemWidth(focusItem).dp.roundToPx() }
        val startPx = with(density) { before.dp.roundToPx() }
        val maxScroll = minOf(marginPx, screenPx - marginPx - totalPx)
        var want = channelScroll
        val itemStart = want + startPx
        val itemEnd = itemStart + itemPx
        if (itemStart < marginPx) {
            want = marginPx - startPx
        } else if (itemEnd > screenPx - marginPx) {
            want = screenPx - marginPx - itemPx - startPx
        }
        want.coerceIn(maxScroll, marginPx)
    } else {
        // 其他行：焦点项贴在左边距（D107）
        with(density) { (RowLeft - before.dp).roundToPx() }
    }
    LaunchedEffect(target) {
        if (isChannelRow) channelScroll = target
    }
    val offset = animateIntAsState(targetValue = target, animationSpec = tween(260), label = "rowScroll")
    val contentHeight = (rowHeight(row) - rowContentTop(row)).dp

    Column(modifier = Modifier.fillMaxWidth().height(rowHeight(row).dp)) {
        RowTitle(row)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(contentHeight)
                .testTag("row:${row.id}"),
        ) {
            Row(
                modifier = Modifier
                    .wrapContentWidth(Alignment.Start, unbounded = true)
                    .offset { IntOffset(offset.value, 0) },
                horizontalArrangement = Arrangement.spacedBy(gap),
                verticalAlignment = Alignment.Top,
            ) {
                row.items.forEachIndexed { index, item ->
                    val itemStart = with(density) { starts[index].dp.roundToPx() } + target
                    val itemEnd = itemStart + with(density) { widths[index].dp.roundToPx() }
                    val fullyVisible = item.tag == focusTag || (itemStart >= 0 && itemEnd <= screenPx)
                    Box(Modifier.alpha(if (fullyVisible) 1f else 0f)) {
                        when (item) {
                            is HomeItem.Next -> NextCard(
                                entry = item.entry,
                                tag = item.tag,
                                rowId = row.id,
                                index = index,
                                enabled = enabled,
                                onClick = { onNextClick(item.entry) },
                            )
                            is HomeItem.App -> AppTile(
                                app = item.app,
                                tag = item.tag,
                                rowId = row.id,
                                index = index,
                                enabled = enabled,
                                showLabelWhenFocused = true,
                                onClick = { onAppClick(item.app) },
                                onLongClick = { onAppLongClick(item.app, row.id) },
                            )
                            is HomeItem.FolderTile -> FolderTile(
                                folder = item.folder,
                                apps = item.apps,
                                tag = item.tag,
                                rowId = row.id,
                                index = index,
                                enabled = enabled,
                                onClick = { onFolderClick(item.folder, item.apps) },
                                onLongClick = { onFolderLongClick(item.folder) },
                            )
                            is HomeItem.Program -> ProgramCard(
                                program = item.program,
                                accentPkg = appOf(item.program.packageName)?.icon,
                                rowId = row.id,
                                index = index,
                                enabled = enabled,
                                onClick = { onProgramClick(item.program) },
                                onLongClick = { onProgramLongClick(item.program) },
                            )
                            is HomeItem.ManageChannels -> ManageChannelsPill(
                                rowId = row.id,
                                index = index,
                                enabled = enabled,
                                onClick = onManageChannels,
                            )
                            is HomeItem.Widget -> Unit
                        }
                    }
                }
            }
        }
    }
}

private fun itemWidth(item: HomeItem): Float = when (item) {
    is HomeItem.Next -> ContinueCardWidth.value
    is HomeItem.App, is HomeItem.FolderTile -> AppIconSize.value
    is HomeItem.Program -> CardHeight.value * item.program.widthRatio
    is HomeItem.ManageChannels -> 120f
    is HomeItem.Widget -> 236f
}

/** 宽卡的焦点放大：每边放大 10dp（153 宽为 1.13 倍）。 */
private fun cardScale(width: Float): Float = 1f + 20f / width.coerceAtLeast(40f)

@Composable
private fun ProgramCard(
    program: ChannelProgram,
    accentPkg: android.graphics.Bitmap?,
    rowId: String,
    index: Int,
    enabled: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val colors = LocalLauncherColors.current.value
    val widthValue = CardHeight.value * program.widthRatio
    val shape = RoundedCornerShape(12.dp)
    val glow = rememberIconAccent(accentPkg, colors.primary)
    TvFocusable(
        tag = program.tag,
        rowId = rowId,
        index = index,
        enabled = enabled,
        scaleOnFocus = cardScale(widthValue),
        shape = shape,
        onClick = onClick,
        onLongClick = onLongClick,
    ) { focused ->
        Box(
            modifier = Modifier
                .width(widthValue.dp)
                .height(CardHeight)
                .launcherFocusGlow(focused, shape, glow)
                .launcherFocusRing(focused, shape)
                .clip(shape)
                .background(colors.primaryContainer),
        ) {
            val art = rememberArtwork(program.posterArtUri, 480, 270)
            if (art != null) {
                Image(
                    bitmap = art,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            } else {
                Text(
                    text = program.title,
                    color = colors.onPrimaryContainer,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(10.dp),
                )
            }
            if (program.isChannel) {
                Text(
                    text = stringResource(DsR.string.live_badge),
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(Color(0xCCD32F2F))
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
        }
    }
}

/** 管理频道：所有行之后一个 32dp 高的小胶囊（v4 §03）。 */
@Composable
private fun ManageChannelsPill(
    rowId: String,
    index: Int,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    TvFocusable(
        tag = "manage_channels",
        rowId = rowId,
        index = index,
        enabled = enabled,
        scaleOnFocus = 1.06f,
        shape = shape,
        onClick = onClick,
    ) { focused ->
        Box(
            modifier = Modifier
                .height(32.dp)
                .launcherFocusRing(focused, shape)
                .clip(shape)
                .background(if (focused) ButtonLight else Color.White.copy(alpha = 0.14f))
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(DsR.string.manage_channels),
                color = if (focused) ButtonInk else Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun NextCard(
    entry: WatchNextEntry,
    tag: String,
    rowId: String,
    index: Int,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalLauncherColors.current.value
    val shape = RoundedCornerShape(12.dp)
    TvFocusable(
        tag = tag,
        rowId = rowId,
        index = index,
        enabled = enabled,
        scaleOnFocus = cardScale(ContinueCardWidth.value),
        shape = shape,
        onClick = onClick,
    ) { focused ->
        val art = rememberArtwork(entry.posterArtUri, 400, 225)
        Box(
            modifier = Modifier
                .width(ContinueCardWidth)
                .height(ContinueCardHeight)
                .launcherFocusGlow(focused, shape, colors.primary)
                .launcherFocusRing(focused, shape)
                .clip(shape)
                .background(LauncherCard),
        ) {
            if (art != null) {
                Image(
                    bitmap = art,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to Color(0x99000000))),
                )
            } else {
                Text(
                    text = entry.title,
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(start = 10.dp, end = 10.dp, top = 8.dp),
                )
            }
            val progress = if (entry.durationMillis > 0) {
                (entry.playbackPositionMillis.toFloat() / entry.durationMillis).coerceIn(0f, 1f)
            } else {
                0f
            }
            // 焦点在卡上时写出集数与剩余时间（PLAN 3.2）：第一行是 Hero 态，没有信息头
            val subtitle = watchSubtitle(entry)
            if (focused && subtitle.isNotEmpty()) {
                Text(
                    text = subtitle,
                    color = Color.White,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 10.dp, end = 10.dp, bottom = 14.dp),
                )
            }
            LauncherWavyProgress(
                progress = progress,
                color = colors.primary,
                trackColor = Color(0x55FFFFFF),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(start = 8.dp, end = 8.dp, bottom = 4.dp)
                    .height(8.dp),
            )
        }
    }
}

/**
 * 应用圆形图标（v4 §03）：直径 76，焦点以中心放大 1.16 倍，加浅色描边和应用主色的光晕，
 * 名称写在焦点项下方；保持圆形，不再变形。
 */
@Composable
fun AppTile(
    app: AppEntry,
    tag: String,
    rowId: String?,
    index: Int,
    enabled: Boolean,
    showLabelWhenFocused: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = LocalLauncherColors.current.value
    val glow = rememberIconAccent(app.icon, colors.primary)
    TvFocusable(
        tag = tag,
        rowId = rowId,
        index = index,
        enabled = enabled,
        scaleOnFocus = 1.16f,
        shape = CircleShape,
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier,
    ) { focused ->
        Column(
            modifier = Modifier.width(AppIconSize),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(AppIconSize)
                    .launcherFocusGlow(focused, CircleShape, glow)
                    // 焦点框画在裁剪之外：高对比框的 2dp 黑描边在图标外圈，裁成圆会被切掉（D215）
                    .launcherFocusRing(focused, CircleShape)
                    .clip(CircleShape)
                    .background(LauncherCard),
                contentAlignment = Alignment.Center,
            ) {
                val icon = app.icon
                if (icon != null) {
                    Image(
                        bitmap = remember(icon) { icon.asImageBitmap() },
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    Text(
                        text = app.label.take(1),
                        color = Color.White,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            if (!showLabelWhenFocused || focused) {
                // 名称比图标宽，居中写在下方（放大后图标底边约 +6dp）
                Text(
                    text = app.label,
                    color = Color.White,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .requiredWidth(120.dp)
                        .padding(top = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun FolderTile(
    folder: Folder,
    apps: List<AppEntry>,
    tag: String,
    rowId: String,
    index: Int,
    enabled: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val colors = LocalLauncherColors.current.value
    val shape = RoundedCornerShape(22.dp)
    TvFocusable(
        tag = tag,
        rowId = rowId,
        index = index,
        enabled = enabled,
        scaleOnFocus = 1.16f,
        shape = shape,
        onClick = onClick,
        onLongClick = onLongClick,
    ) { focused ->
        Column(
            modifier = Modifier.width(AppIconSize),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(AppIconSize)
                    .launcherFocusGlow(focused, shape, colors.primary)
                    .launcherFocusRing(focused, shape)
                    .clip(shape)
                    .background(LauncherCard)
                    .padding(8.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    for (r in 0 until 3) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            for (c in 0 until 3) {
                                val app = apps.getOrNull(r * 3 + c)
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(18.dp)
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(LauncherSurfaceContainerHigh),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    val icon = app?.icon
                                    if (icon != null) {
                                        Image(
                                            bitmap = remember(icon) { icon.asImageBitmap() },
                                            contentDescription = null,
                                            modifier = Modifier.fillMaxSize(),
                                            contentScale = ContentScale.Crop,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Text(
                text = folder.name,
                color = Color.White,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .requiredWidth(120.dp)
                    .padding(top = 8.dp),
            )
        }
    }
}

@Composable
fun watchSubtitle(entry: WatchNextEntry): String {
    // 时长未知时算不出剩余时间，不显示「剩 0 分钟」
    val remaining = if (entry.durationMillis > 0) {
        stringResource(R.string.watch_next_remaining, entry.remainingMinutes)
    } else {
        null
    }
    val episode = entry.episodeNumber
    val season = entry.seasonNumber
    val head = when {
        season != null && episode != null -> stringResource(R.string.watch_next_season, season, episode)
        episode != null -> stringResource(R.string.watch_next_episode, episode)
        else -> null
    }
    return listOfNotNull(head, remaining).joinToString(" · ")
}

package dev.waylon.weft.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.ScrollState
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.ButtonTone
import dev.waylon.weft.ui.tv.FocusableSurface
import dev.waylon.weft.ui.tv.InlineHint
import dev.waylon.weft.ui.tv.PosterCard
import dev.waylon.weft.ui.tv.WeftButton
import dev.waylon.weft.ui.tv.HistoryCard
import dev.waylon.weft.ui.tv.KeywordChip
import dev.waylon.weft.tv.download.DownloadEntry
import dev.waylon.weft.tv.download.formatBytes

@Composable
fun MineScreen(
    vm: MineViewModel,
    onOpenLibrary: () -> Unit,
    onOpen: (MediaItem) -> Unit,
    onResume: (MediaItem) -> Unit,
    /** 滚动位置由外层持有：进详情再返回，位置不丢。 */
    scrollState: ScrollState = rememberScrollState(),
    /** 再点一次「我的」= 回顶。 */
    reselectTick: Int = 0,
    /** 第一个支持登录的源名（当前为哔哩哔哩）；没有任何可登录源时为 null，说明文案换成通用版。 */
    cloudSourceName: String? = null,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val downloads by vm.downloads.collectAsStateWithLifecycle()
    val downloadBytes by vm.downloadBytes.collectAsStateWithLifecycle()

    // 收藏管理：管理模式下按确认键即删除；来源筛选只作用于本机收藏这一屏。
    var managing by remember { mutableStateOf(false) }
    var sourceFilter by remember { mutableStateOf<String?>(null) }
    val visibleFavorites = remember(state.favorites, sourceFilter) {
        if (sourceFilter == null) state.favorites
        else state.favorites.filter { it.id.providerId == sourceFilter }
    }
    // 删除后焦点落到同位置的下一张：原卡从树里移除时，Compose 不会自动做空间导航。
    val cardRequesters = remember(visibleFavorites) {
        visibleFavorites.associate { it.id.toString() to FocusRequester() }
    }
    var pendingRestoreIndex by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(visibleFavorites.size) {
        val index = pendingRestoreIndex ?: return@LaunchedEffect
        pendingRestoreIndex = null
        if (visibleFavorites.isEmpty()) return@LaunchedEffect
        val target = visibleFavorites[index.coerceAtMost(visibleFavorites.lastIndex)]
        delay(120)
        runCatching { cardRequesters[target.id.toString()]?.requestFocus() }
    }
    // 收藏删空时退出管理模式并复位筛选，避免下次进来还停在删除态。
    LaunchedEffect(state.favorites.isEmpty()) {
        if (state.favorites.isEmpty()) {
            managing = false
            sourceFilter = null
        }
    }

    LaunchedEffect(reselectTick) {
        if (reselectTick > 0) scrollState.animateScrollTo(0)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(WeftColors.Void)
            .verticalScroll(scrollState)
            .padding(horizontal = WeftDimen.ScreenPadding),
    ) {
        Spacer(Modifier.height(28.dp))
        Text("我的", style = WeftType.Display.copy(fontSize = 40.sp), color = WeftColors.TextPrimary)
        Spacer(Modifier.height(6.dp))
        Text(
            "本机收藏、离线缓存与观看记录都保存在这台设备",
            style = WeftType.Body,
            color = WeftColors.TextSecondary,
        )

        // 云端库入口做成全宽横幅：本机内容为空时，它是这一屏最主要的下一步；
        // 以前一个小按钮加一行灰字会被当成普通说明忽略（真机反馈"我的页空、不知道能点哪"）。
        Spacer(Modifier.height(24.dp))
        // 这一页唯一的"下一次动作"就是「打开我的库」。焦点必须主动要回来：
        // 手指点导航栏进来时，Compose 不会把焦点放到内容区，
        // 空焦点下第一个确认键要么没反应，要么把手势交给导航栏（于是跳回首页）。
        val libraryEntry = remember { FocusRequester() }
        dev.waylon.weft.ui.tv.EntryFocusEffect(libraryEntry)
        CloudLibraryBanner(
            sourceName = cloudSourceName,
            focusRequester = libraryEntry,
            onClick = onOpenLibrary,
        )

        // 三个本地板块全空时，用一行三列说明卡填满首屏，避免标题加三行灰字纵向堆出大片空白；
        // 任一板块有内容，就回到原来的「标题 + 网格」布局。
        val allEmpty = state.favorites.isEmpty() && downloads.isEmpty() && state.history.isEmpty()
        if (allEmpty) {
            Spacer(Modifier.height(22.dp))
            EmptyOverviewCards()
        } else {
        Spacer(Modifier.height(26.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("本机收藏 · ${state.favorites.size}", style = WeftType.Title, color = WeftColors.TextPrimary)
            Spacer(Modifier.width(20.dp))
            if (state.favorites.isNotEmpty()) {
                ArmableButton(
                    text = "清空收藏",
                    armedText = "再按一次确认清空",
                    onConfirm = vm::clearFavorites,
                )
                Spacer(Modifier.width(10.dp))
                WeftButton(
                    text = if (managing) "完成" else "管理",
                    icon = if (managing) Icons.Rounded.Check else Icons.Rounded.Edit,
                    tone = if (managing) ButtonTone.Primary else ButtonTone.Ghost,
                    onClick = { managing = !managing },
                )
            }
        }

        if (managing && state.favorites.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(
                "管理模式：按确认键删除这一项，再按「完成」退出",
                style = WeftType.Body,
                color = WeftColors.TextSecondary,
            )
        }

        // 多源收藏才需要来源筛选；只有一个源时这行只是噪音。
        if (state.sourceOptions.size > 1) {
            Spacer(Modifier.height(14.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    KeywordChip(
                        text = "全部 ${state.favorites.size}",
                        forceFocused = sourceFilter == null,
                        onClick = { sourceFilter = null },
                    )
                }
                items(state.sourceOptions, key = { it.id }) { option ->
                    KeywordChip(
                        text = "${option.label} ${option.count}",
                        forceFocused = sourceFilter == option.id,
                        onClick = { sourceFilter = option.id },
                    )
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        when {
            state.favorites.isEmpty() -> InlineHint(
                text = "还没有本机收藏 · 在详情页按「本地收藏」，这里会按最近收藏排序",
                icon = Icons.Rounded.FavoriteBorder,
            )
            visibleFavorites.isEmpty() -> InlineHint(
                text = "这个来源还没有收藏 · 换个来源看看",
                icon = Icons.Rounded.FavoriteBorder,
            )
            else -> {
                // 一行一张卡时右侧大片留白，看着像没加载完；按可用宽度铺满成网格。
                BoxWithConstraints {
                    val gap = WeftDimen.CardGap
                    // 与首页/搜索共用 WallGrid：同列数、同 16:9 封面、同卡片尺度，
                    // 不再用固定 190dp 竖版位把横图裁成近方形。
                    val compact = LocalConfiguration.current.screenHeightDp < 500
                    val columns = WallGrid.columns(maxWidth, compact)
                    val cellWidth = (maxWidth - gap * (columns - 1)) / columns
                    val coverHeight = WallGrid.coverHeight(cellWidth)
                    Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                        visibleFavorites.chunked(columns).forEach { rowItems ->
                            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                                rowItems.forEach { item ->
                                    PosterCard(
                                        item = if (managing) item.copy(badge = "删除") else item,
                                        badgeDanger = managing,
                                        focusRequester = cardRequesters[item.id.toString()],
                                        width = cellWidth,
                                        coverHeight = coverHeight,
                                        onClick = {
                                            if (managing) {
                                                pendingRestoreIndex =
                                                    visibleFavorites.indexOfFirst { it.id == item.id }
                                                vm.removeFavorite(item)
                                            } else {
                                                onOpen(item)
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(32.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("离线缓存 · ${downloads.size}", style = WeftType.Title, color = WeftColors.TextPrimary)
            if (downloads.isNotEmpty() && downloadBytes > 0L) {
                Spacer(Modifier.width(12.dp))
                Text(formatBytes(downloadBytes), style = WeftType.Body, color = WeftColors.TextDisabled)
            }
            if (downloads.isNotEmpty()) {
                Spacer(Modifier.width(20.dp))
                ArmableButton(
                    text = "清空缓存",
                    armedText = "再按一次确认清空",
                    onConfirm = vm::clearAllDownloads,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        if (downloads.isEmpty()) {
            InlineHint(
                text = "还没有缓存 · 从详情页「缓存」开始，下完断网也能看",
                icon = Icons.Rounded.Download,
            )
        } else {
            BoxWithConstraints {
                val gap = WeftDimen.CardGap
                val compact = LocalConfiguration.current.screenHeightDp < 500
                val columns = WallGrid.columns(maxWidth, compact)
                val cellWidth = (maxWidth - gap * (columns - 1)) / columns
                val coverHeight = WallGrid.coverHeight(cellWidth)
                Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                    downloads.chunked(columns).forEach { rowItems ->
                        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                            rowItems.forEach { entry ->
                                PosterCard(
                                    item = entry.toCardItem(),
                                    width = cellWidth,
                                    coverHeight = coverHeight,
                                    onClick = { onResume(entry.toCardItem()) },
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(32.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("观看记录 · ${state.history.size}", style = WeftType.Title, color = WeftColors.TextPrimary)
            Spacer(Modifier.width(20.dp))
            if (state.history.isNotEmpty()) {
                ArmableButton(
                    text = "清空记录",
                    armedText = "再按一次确认清空",
                    onConfirm = vm::clearHistory,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        if (state.history.isEmpty()) {
            InlineHint(
                text = "还没有观看记录 · 播放任意内容后，这里会出现看到一半的位置",
                icon = Icons.Rounded.History,
            )
        } else {
            // 之前一屏一张卡、右半边全空：宽卡固定 320dp，内容区在电视上约 740dp，
            // 按可用宽度算出每行能放几张，铺满再用到下方滚动。
            BoxWithConstraints {
                val gap = WeftDimen.CardGap
                val perRow = ((maxWidth - gap) / (WeftDimen.WideCardWidth + gap))
                    .toInt().coerceAtLeast(1)
                Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                    state.history.chunked(perRow).forEach { rowItems ->
                        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                            rowItems.forEach { item ->
                                HistoryCard(item = item, onClick = { onResume(item) })
                            }
                        }
                    }
                }
            }
        }
        } // 非全空：本机收藏 / 离线缓存 / 观看记录三个板块
        Spacer(Modifier.height(60.dp))
    }
}


/**
 * 缓存条目 → 卡片。
 *
 * 角标复用 [MediaItem.badge]：PosterCard 已经把左上角留给"这条内容是什么状态"，
 * 缓存列表里最该被看见的正是"下完了没有、下到几成"。
 */
private fun DownloadEntry.toCardItem(): MediaItem = MediaItem(
    id = MediaId.parse(mediaId),
    title = title,
    posterUrl = coverUrl,
    durationMs = durationMs,
    badge = when {
        state == DownloadEntry.DONE -> "已缓存"
        state == DownloadEntry.FAILED -> "缓存失败"
        // 总量还没量出来时进度是 0：写 "0%" 会让人以为卡住了，跟这一屏其余地方
        // 用词也不一致（按钮叫「缓存」，不是「下载」）。
        progress > 0f -> "${(progress * 100).toInt()}%"
        else -> "缓存中"
    },
)

/**
 * 破坏性操作的两步确认：第一次按只进入「再按一次确认」状态，3 秒内再按才执行。
 *
 * 电视上没有鼠标右键/弹窗焦点陷阱，原生 AlertDialog 还要额外处理遥控器焦点链；
 * 同一个按钮原地变文案，焦点不移动，确认成本最低，也不会误清。
 */
@Composable
private fun ArmableButton(
    text: String,
    armedText: String,
    onConfirm: () -> Unit,
) {
    var armed by remember { mutableStateOf(false) }
    LaunchedEffect(armed) {
        if (armed) {
            delay(ARM_AUTO_RESET_MS)
            armed = false
        }
    }
    WeftButton(
        text = if (armed) armedText else text,
        icon = Icons.Rounded.Delete,
        tone = if (armed) ButtonTone.Primary else ButtonTone.Ghost,
        onClick = {
            if (armed) {
                armed = false
                onConfirm()
            } else {
                armed = true
            }
        },
    )
}

private const val ARM_AUTO_RESET_MS = 3_000L

/**
 * 顶部全宽云端入口横幅。
 *
 * 整卡可聚焦、按确认即进「我的库」，右侧「打开我的库」只是视觉引导（不再嵌套一个
 * 可聚焦按钮，避免一张卡里两个焦点）。[sourceName] 为 null 表示当前没有任何源支持登录，
 * 文案退化为通用说明，不给无能力的源造入口。
 */
@Composable
private fun CloudLibraryBanner(
    sourceName: String?,
    focusRequester: FocusRequester,
    onClick: () -> Unit,
) {
    FocusableSurface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(WeftDimen.RadiusPanel),
        focusScale = 1.02f,
        glow = false,
        focusRequester = focusRequester,
        entryFocus = true,
        entryPrimary = true,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(listOf(WeftColors.SurfaceHigh, WeftColors.Surface)),
                    RoundedCornerShape(WeftDimen.RadiusPanel),
                )
                .padding(horizontal = 24.dp, vertical = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(WeftColors.Accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.BookmarkBorder,
                    contentDescription = null,
                    tint = WeftColors.Accent,
                    modifier = Modifier.size(26.dp),
                )
            }
            Spacer(Modifier.width(18.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = sourceName?.let { "$it 云端内容 · 我的库" } ?: "我的库 · 云端内容",
                    style = WeftType.Title.copy(fontSize = 20.sp),
                    color = WeftColors.TextPrimary,
                    maxLines = 1,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = sourceName?.let {
                        "稍后再看、收藏夹、点赞与观看历史，登录后和 $it 账号同步；本机收藏与缓存始终留在这台设备"
                    } ?: "各站点支持的云端能力以「我的库」为准；不登录也能看全部视频，本机收藏与缓存不受影响",
                    style = WeftType.Body.copy(fontSize = 14.sp),
                    color = WeftColors.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "打开我的库",
                    style = WeftType.Label.copy(fontSize = 16.sp, fontWeight = FontWeight.Medium),
                    color = WeftColors.Accent,
                )
                Spacer(Modifier.width(6.dp))
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = WeftColors.Accent,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

/**
 * 三个本地板块全空时的三列说明卡：把「收藏 / 缓存 / 记录」分别能做什么一次讲清，
 * 填满首屏宽度。纯说明、不可点——没有对应页面就不放假入口。
 */
@Composable
private fun EmptyOverviewCards() {
    data class Overview(val icon: ImageVector, val title: String, val desc: String)
    val cards = listOf(
        Overview(Icons.Rounded.FavoriteBorder, "本机收藏", "详情页点「本地收藏」，在这里集中查看"),
        Overview(Icons.Rounded.Download, "离线缓存", "详情页点「缓存」，断网也能继续看"),
        Overview(Icons.Rounded.History, "观看记录", "播放后自动记录进度，从这里接着看"),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        cards.forEach { card ->
            Column(
                modifier = Modifier
                    .weight(1f)
                    .height(172.dp)
                    .clip(RoundedCornerShape(WeftDimen.RadiusPanel))
                    .background(WeftColors.Surface)
                    .border(
                        1.dp,
                        WeftColors.Outline.copy(alpha = 0.5f),
                        RoundedCornerShape(WeftDimen.RadiusPanel),
                    )
                    .padding(horizontal = 22.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(
                    imageVector = card.icon,
                    contentDescription = null,
                    tint = WeftColors.Accent,
                    modifier = Modifier.size(30.dp),
                )
                Spacer(Modifier.height(14.dp))
                Text(
                    text = card.title,
                    style = WeftType.Title.copy(fontSize = 19.sp),
                    color = WeftColors.TextPrimary,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = card.desc,
                    style = WeftType.Body.copy(fontSize = 13.5.sp),
                    color = WeftColors.TextSecondary,
                    maxLines = 3,
                )
            }
        }
    }
}

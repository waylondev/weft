package dev.waylon.weft.tv.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.ButtonTone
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
        Spacer(Modifier.height(30.dp))
        Text("我的", style = WeftType.Display.copy(fontSize = 42.sp), color = WeftColors.TextPrimary)
        Spacer(Modifier.height(6.dp))
        Text(
            "收藏、缓存、观看记录都在本机 · 账号同步的内容在「我的库」",
            style = WeftType.Body,
            color = WeftColors.TextSecondary,
        )

        // 云端库放在最上面：本机收藏是空的，用户进来第一眼只看到空卡片会以为坏了
        Spacer(Modifier.height(26.dp))
        // 这一页唯一的"下一次动作"就是「打开我的库」。焦点必须主动要回来：
        // 手指点导航栏进来时，Compose 不会把焦点放到内容区，
        // 空焦点下第一个确认键要么没反应，要么把手势交给导航栏（于是跳回首页）。
        val libraryEntry = remember { FocusRequester() }
        dev.waylon.weft.ui.tv.EntryFocusEffect(libraryEntry)
        Row(verticalAlignment = Alignment.CenterVertically) {
            WeftButton(
                text = "打开我的库",
                icon = Icons.Rounded.BookmarkBorder,
                onClick = onOpenLibrary,
                focusRequester = libraryEntry,
                entryFocus = true,
                entryPrimary = true,
            )
            Spacer(Modifier.width(14.dp))
            Text(
                "B站云端内容 · 登录后同步，与本机收藏分开存放",
                style = WeftType.Body,
                color = WeftColors.TextDisabled,
            )
        }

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
                    icon = if (managing) Icons.Rounded.Check else Icons.Rounded.Delete,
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
                    val perRow = ((maxWidth + gap) / (WeftDimen.PosterWidth + gap))
                        .toInt().coerceAtLeast(1)
                    Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                        visibleFavorites.chunked(perRow).forEach { rowItems ->
                            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                                rowItems.forEach { item ->
                                    PosterCard(
                                        item = if (managing) item.copy(badge = "删除") else item,
                                        badgeDanger = managing,
                                        focusRequester = cardRequesters[item.id.toString()],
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
                val perRow = ((maxWidth + gap) / (WeftDimen.PosterWidth + gap))
                    .toInt().coerceAtLeast(1)
                Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                    downloads.chunked(perRow).forEach { rowItems ->
                        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                            rowItems.forEach { entry ->
                                PosterCard(
                                    item = entry.toCardItem(),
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

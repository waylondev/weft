package dev.waylon.weft.tv.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Person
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.store.HistoryEntry
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.ArmableButton
import dev.waylon.weft.ui.tv.FocusableSurface
import dev.waylon.weft.ui.tv.formatRemainingLabel
import dev.waylon.weft.ui.tv.InlineHint
import dev.waylon.weft.ui.tv.PosterCard
import dev.waylon.weft.ui.tv.SectionManageActions
import dev.waylon.weft.ui.tv.HistoryCard
import dev.waylon.weft.ui.tv.KeywordChip
import dev.waylon.weft.ui.tv.rememberDeleteFocus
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
    /** 点头像行：未登录去扫码，已登录进账号页（可查看 / 退出）。 */
    onOpenAccount: (providerId: String) -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val downloads by vm.downloads.collectAsStateWithLifecycle()
    val downloadBytes by vm.downloadBytes.collectAsStateWithLifecycle()
    val favoriteNotice by vm.notice.collectAsStateWithLifecycle()
    val cloudFavoriteHint by vm.cloudFavoriteHint.collectAsStateWithLifecycle()
    val failedDownloads = downloads.filter { it.state == DownloadEntry.FAILED }

    // 三个板块各自的管理模式：进入后卡片标「删除」，按确认键单删；批量清空仍走两步确认。
    var managing by remember { mutableStateOf(false) }
    var cacheManaging by remember { mutableStateOf(false) }
    var historyManaging by remember { mutableStateOf(false) }
    var sourceFilter by remember { mutableStateOf<String?>(null) }
    val visibleFavorites = remember(state.favorites, sourceFilter) {
        if (sourceFilter == null) state.favorites
        else state.favorites.filter { it.id.providerId == sourceFilter }
    }
    // 删除后焦点落到同位置的下一张：原卡从树里移除时，Compose 不会自动做空间导航。
    val favoriteFocus = rememberDeleteFocus(visibleFavorites, keyOf = { it.id.toString() })
    val cacheFocus = rememberDeleteFocus(downloads, keyOf = { it.key })
    val historyFocus = rememberDeleteFocus(state.history, keyOf = { it.id.toString() })

    // 管理模式下返回键先退出管理，而不是直接离开「我的」页。
    BackHandler(enabled = managing || cacheManaging || historyManaging) {
        managing = false
        cacheManaging = false
        historyManaging = false
    }

    // 缓存卡点击的就地反馈：下载中点击不跳转（避免误以为在看缓存），失败点击重试。
    // 纯瞬时提示，3 秒自动消失，不进 ViewModel。
    var cacheHint by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(cacheHint) {
        if (cacheHint != null) {
            delay(3000)
            cacheHint = null
        }
    }
    // 收藏单删云端同步失败等提示，3 秒自动消失，和缓存区就地提示同一节奏。
    LaunchedEffect(favoriteNotice) {
        if (favoriteNotice != null) {
            delay(3000)
            vm.clearNotice()
        }
    }
    // 收藏删空时退出管理模式并复位筛选，避免下次进来还停在删除态。
    LaunchedEffect(state.favorites.isEmpty()) {
        if (state.favorites.isEmpty()) {
            managing = false
            sourceFilter = null
        }
    }
    LaunchedEffect(downloads.isEmpty()) {
        if (downloads.isEmpty()) cacheManaging = false
    }
    LaunchedEffect(state.history.isEmpty()) {
        if (state.history.isEmpty()) historyManaging = false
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

        // 账号入口只在头像行：每个已启用且可登录的源一行；未登录是「扫码登录」，
        // 已登录是头像 + 用户名。没有可登录源时整块不出现。
        val accounts by vm.accounts.collectAsStateWithLifecycle()
        val hasCloud = accounts.any { it.loggedIn }
        if (accounts.isNotEmpty()) {
            Spacer(Modifier.height(20.dp))
            accounts.forEachIndexed { index, header ->
                if (index > 0) Spacer(Modifier.height(10.dp))
                val entry = index == 0 && !hasCloud
                AccountHeaderRow(
                    header = header,
                    entryFocus = entry,
                    entryPrimary = entry,
                    onClick = { onOpenAccount(header.providerId) },
                )
            }
        }

        // 「我的库」是已登录源的云端内容入口；未登录不显示，避免点进去又是登录页
        // （登录已由头像行承担）。登录后它是首屏主入口，焦点主动落到这张卡。
        val libraryEntry = remember { FocusRequester() }
        if (hasCloud) {
            Spacer(Modifier.height(14.dp))
            dev.waylon.weft.ui.tv.EntryFocusEffect(libraryEntry)
            CloudLibraryBanner(
                focusRequester = libraryEntry,
                onClick = onOpenLibrary,
            )
        }

        // 收藏 / 缓存 / 记录三个板块始终按同一套「标题 + 内容或极简空态」渲染，
        // 不再为全空状态单独做一套说明卡，避免重复解释和布局跳动。
        Spacer(Modifier.height(26.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("收藏 · ${state.favorites.size}", style = WeftType.Title, color = WeftColors.TextPrimary)
            Spacer(Modifier.width(20.dp))
            if (state.favorites.isNotEmpty()) {
                SectionManageActions(
                    clearText = "清空收藏",
                    armedText = "再按一次确认，仅清本机",
                    onClear = vm::clearFavorites,
                    managing = managing,
                    onToggleManage = { managing = !managing },
                )
            }
        }

        // 已登录云收藏源时，把「单删同步云端 / 清空只清本机」的边界放在清空动作之前，
        // 避免用户以为「清空收藏」会删掉 B站云端收藏夹；未登录不显示这层说明。
        cloudFavoriteHint?.let { hint ->
            Spacer(Modifier.height(8.dp))
            Text(
                hint,
                style = WeftType.Body,
                color = WeftColors.TextDisabled,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // 单条删除同步云端失败的就地反馈（与详情页 notice 同一写法），3 秒自动消失。
        favoriteNotice?.let { notice ->
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Info,
                    contentDescription = null,
                    tint = WeftColors.Accent,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    notice,
                    style = WeftType.Body,
                    color = WeftColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (managing && state.favorites.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(
                "按确认键删除",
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
                text = "还没有收藏",
                icon = Icons.Rounded.FavoriteBorder,
            )
            visibleFavorites.isEmpty() -> InlineHint(
                text = "该来源暂无收藏",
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
                                        focusRequester = favoriteFocus.requesters[item.id.toString()],
                                        width = cellWidth,
                                        coverHeight = coverHeight,
                                        onClick = {
                                            if (managing) {
                                                favoriteFocus.requestRestore(
                                                    visibleFavorites.indexOfFirst { it.id == item.id },
                                                )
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
            Text("缓存 · ${downloads.size}", style = WeftType.Title, color = WeftColors.TextPrimary)
            if (downloads.isNotEmpty() && downloadBytes > 0L) {
                Spacer(Modifier.width(12.dp))
                Text(formatBytes(downloadBytes), style = WeftType.Body, color = WeftColors.TextDisabled)
            }
            if (downloads.isNotEmpty()) {
                Spacer(Modifier.width(20.dp))
                SectionManageActions(
                    clearText = "清空缓存",
                    armedText = "再按一次确认清空",
                    onClear = vm::clearAllDownloads,
                    managing = cacheManaging,
                    onToggleManage = { cacheManaging = !cacheManaging },
                )
            }
        }
        if (cacheManaging || cacheHint != null || failedDownloads.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    if (cacheManaging) {
                        Text(
                            "按确认键删除；下载中删除会停止并清理",
                            style = WeftType.Body,
                            color = WeftColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        cacheHint?.let { hint ->
                            Icon(
                                imageVector = Icons.Rounded.Info,
                                contentDescription = null,
                                tint = WeftColors.Accent,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                hint,
                                style = WeftType.Body,
                                color = WeftColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (failedDownloads.isNotEmpty()) {
                    Spacer(Modifier.width(12.dp))
                    ArmableButton(
                        text = "清理失败/不支持 ${failedDownloads.size} 项",
                        armedText = "再按一次确认清理",
                        onConfirm = vm::clearFailedDownloads,
                    )
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        if (downloads.isEmpty()) {
            InlineHint(
                text = "还没有缓存",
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
                                // 缓存完成卡关联本机观看进度：看过就显示续播条 + 剩余时间，
                                // 与观看记录卡一致；下载中仍只显示下载进度，互不混淆。
                                val watch = state.historyByKey[entry.mediaId]
                                val cardItem = entry.toCardItem(watch)
                                val showRemaining = entry.state == DownloadEntry.DONE &&
                                    watch != null && watch.progress > 0f
                                PosterCard(
                                    item = if (cacheManaging) cardItem.copy(badge = "删除") else cardItem,
                                    width = cellWidth,
                                    coverHeight = coverHeight,
                                    badgeDanger = cacheManaging || entry.state == DownloadEntry.FAILED,
                                    topEndLabel = if (showRemaining) {
                                        formatRemainingLabel(cardItem.durationMs, cardItem.progress ?: 0f)
                                    } else {
                                        null
                                    },
                                    focusRequester = cacheFocus.requesters[entry.key],
                                    onClick = {
                                        if (cacheManaging) {
                                            cacheFocus.requestRestore(
                                                downloads.indexOfFirst { it.key == entry.key },
                                            )
                                            vm.removeDownload(entry)
                                        } else when (entry.state) {
                                            // 只有完整下完的卡片才进播放页走本地文件。
                                            DownloadEntry.DONE -> onResume(cardItem)
                                            DownloadEntry.FAILED -> {
                                                if (entry.unsupported) {
                                                    cacheHint = entry.error
                                                        ?: "该视频为分片流，暂不支持离线缓存"
                                                } else {
                                                    vm.retryDownload(entry)
                                                    cacheHint = "已重新开始缓存"
                                                }
                                            }
                                            // 排队 / 下载中：点进去会变成在线播放，和"我在看缓存"的预期不符，
                                            // 就地说明进度，不跳转。
                                            else -> cacheHint = if (entry.progress > 0f) {
                                                "正在缓存 ${(entry.progress * 100).toInt()}%，完成后可离线播放"
                                            } else {
                                                "正在排队缓存，完成后可离线播放"
                                            }
                                        }
                                    },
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
                SectionManageActions(
                    clearText = "清空记录",
                    armedText = "再按一次确认清空",
                    onClear = vm::clearHistory,
                    managing = historyManaging,
                    onToggleManage = { historyManaging = !historyManaging },
                )
            }
        }
        if (historyManaging && state.history.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text("按确认键删除", style = WeftType.Body, color = WeftColors.TextSecondary)
        }
        Spacer(Modifier.height(14.dp))
        if (state.history.isEmpty()) {
            InlineHint(
                text = "还没有观看记录",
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
                                HistoryCard(
                                    item = item,
                                    manageMode = historyManaging,
                                    focusRequester = historyFocus.requesters[item.id.toString()],
                                    onClick = {
                                        if (historyManaging) {
                                            historyFocus.requestRestore(
                                                state.history.indexOfFirst { it.id == item.id },
                                            )
                                            vm.removeHistory(item)
                                        } else {
                                            onResume(item)
                                        }
                                    },
                                )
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
private fun DownloadEntry.toCardItem(watch: HistoryEntry? = null): MediaItem {
    // 完成后展示的是「观看进度」而非下载进度：没看过（position=0）不给条，
    // 避免刚缓存完就出现一条满条被误读成已看完；下载中则优先显示下载进度。
    val watchProgress = watch?.progress?.takeIf { it > 0f }
    return MediaItem(
        id = MediaId.parse(mediaId),
        title = title,
        posterUrl = coverUrl,
        // 历史里的时长是播放时的真实时长，比下载清单记录的更可信；缺失再回退清单值。
        durationMs = watch?.durationMs?.takeIf { it > 0 } ?: durationMs,
        progress = when {
            state == DownloadEntry.DOWNLOADING && progress > 0f -> progress
            state == DownloadEntry.DONE -> watchProgress
            else -> null
        },
        badge = when {
            state == DownloadEntry.DONE -> "已缓存"
            unsupported -> "不支持离线"
            state == DownloadEntry.FAILED -> "缓存失败"
            // 总量还没量出来时进度是 0：写 "0%" 会让人以为卡住了，跟这一屏其余地方
            // 用词也不一致（按钮叫「缓存」，不是「下载」）。
            progress > 0f -> "${(progress * 100).toInt()}%"
            else -> "缓存中"
        },
    )
}

/**
 * 顶部账号行：头像即登录入口。
 *
 * 未登录显示默认人像 + 「扫码登录」；已登录显示真实头像（取不到时用昵称首字）+ 用户名。
 * 整行可聚焦、按确认进账号页（扫码 / 退出），不再在别处重复放登录按钮与说明长文。
 */
@Composable
private fun AccountHeaderRow(
    header: MineViewModel.AccountHeader,
    onClick: () -> Unit,
    entryFocus: Boolean = false,
    entryPrimary: Boolean = false,
) {
    FocusableSurface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(WeftDimen.RadiusPanel),
        focusScale = 1.02f,
        glow = false,
        entryFocus = entryFocus,
        entryPrimary = entryPrimary,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(listOf(WeftColors.SurfaceHigh, WeftColors.Surface)),
                    RoundedCornerShape(WeftDimen.RadiusPanel),
                )
                .padding(horizontal = 22.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(WeftColors.Accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    header.loggedIn && !header.avatarUrl.isNullOrBlank() ->
                        AsyncImage(
                            model = header.avatarUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(CircleShape),
                        )
                    header.loggedIn && !header.name.isNullOrBlank() ->
                        Text(
                            text = header.name.take(1),
                            style = WeftType.Headline.copy(fontSize = 24.sp),
                            color = WeftColors.Accent,
                        )
                    else ->
                        Icon(
                            imageVector = Icons.Rounded.Person,
                            contentDescription = null,
                            tint = WeftColors.Accent,
                            modifier = Modifier.size(26.dp),
                        )
                }
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = if (!header.loggedIn) "扫码登录" else header.name ?: "已登录",
                    style = WeftType.Title.copy(fontSize = 19.sp),
                    color = WeftColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = if (header.loggedIn) "${header.providerName}账号" else header.providerName,
                    style = WeftType.Body.copy(fontSize = 13.sp),
                    color = WeftColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = WeftColors.Accent,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

/**
 * 「我的库」云端内容入口：整卡可聚焦、按确认进入，不嵌套第二个可聚焦按钮。
 * 只保留标题与箭头，能力说明交给库内页签，不在入口堆长文。
 */
@Composable
private fun CloudLibraryBanner(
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
                .background(WeftColors.Surface, RoundedCornerShape(WeftDimen.RadiusPanel))
                .padding(horizontal = 22.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(WeftColors.Accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.BookmarkBorder,
                    contentDescription = null,
                    tint = WeftColors.Accent,
                    modifier = Modifier.size(22.dp),
                )
            }
            Spacer(Modifier.width(16.dp))
            Text(
                text = "我的库",
                style = WeftType.Title.copy(fontSize = 19.sp),
                color = WeftColors.TextPrimary,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = WeftColors.TextDisabled,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}



package dev.waylon.weft.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.provider.LibraryFolder
import dev.waylon.weft.ui.tokens.LocalCompactUi
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.ButtonTone
import dev.waylon.weft.ui.tv.EmptyPane
import dev.waylon.weft.ui.tv.ErrorPane
import dev.waylon.weft.ui.tv.FocusableSurface
import dev.waylon.weft.ui.tv.KeywordChip
import dev.waylon.weft.ui.tv.LoadingPane
import dev.waylon.weft.ui.tv.PosterCard
import dev.waylon.weft.ui.tv.WeftButton
import dev.waylon.weft.ui.tv.loadMoreNearEnd

/**
 * 我的库：稍后再看 + 收藏夹。
 *
 * 两段共用同一页：它们都是「登录后在云端攒下来的东西」，差别只在有没有一层目录。
 * 未登录时不显示空列表，而是给一枚「扫码登录」，因为空列表会让人以为库是空的。
 */
@Composable
fun LibraryScreen(
    vm: LibraryViewModel,
    onOpen: (MediaItem) -> Unit,
    /**
     * 带进度的卡片（稍后再看 / 观看历史）点下去直接续播。
     * 以前的实现一律先进详情页，用户点「历史」里的东西还得再点一次播放，
     * 在电视上用遥控器来回找按钮是最难受的一段体验。
     */
    onResume: (MediaItem) -> Unit,
    onLogin: () -> Unit,
    onBack: () -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.onEnter() }
    val inFolder = state.tab == LibraryViewModel.Tab.FOLDERS && state.openFolder != null
    val showGrid = when (state.tab) {
        LibraryViewModel.Tab.WATCH_LATER -> true
        LibraryViewModel.Tab.FOLDERS -> inFolder
        LibraryViewModel.Tab.HISTORY -> true
        LibraryViewModel.Tab.LIKES -> true
    }
    // 历史、点赞与稍后再看共用一个网格，只是数据来源不同
    val visibleItems = when (state.tab) {
        LibraryViewModel.Tab.HISTORY -> state.historyItems
        LibraryViewModel.Tab.LIKES -> state.likesItems
        else -> state.items
    }
    val gridMore = when (state.tab) {
        LibraryViewModel.Tab.HISTORY -> state.historyHasMore
        LibraryViewModel.Tab.LIKES -> state.likesHasMore
        else -> state.hasMore
    }
    val gridLoadingMore = state.loadingMore

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(WeftColors.Void)
            .padding(horizontal = WeftDimen.ScreenPadding),
    ) {
        Spacer(Modifier.height(36.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            WeftButton(
                text = "返回",
                icon = Icons.Rounded.ArrowBack,
                tone = ButtonTone.Ghost,
                onClick = onBack,
            )
            Spacer(Modifier.width(18.dp))
            Text(
                text = if (inFolder) state.openFolder?.title.orEmpty() else "我的库",
                style = WeftType.Display.copy(fontSize = 38.sp),
                color = WeftColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = buildString {
                append(state.providerLabel ?: "B站")
                append(" · 稍后再看、收藏夹、点赞、历史都来自 B 站账号，登录后任何设备都能看到")
            },
            style = WeftType.Body,
            color = WeftColors.TextSecondary,
        )

        Spacer(Modifier.height(22.dp))
        // 落点放在页签上（不是"返回"）：进库就是要看内容，返回键本来就能退
        val tabEntry = remember { FocusRequester() }
        dev.waylon.weft.ui.tv.EntryFocusEffect(tabEntry)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            KeywordChip(
                text = "稍后再看 ${if (state.tab == LibraryViewModel.Tab.WATCH_LATER) state.items.size else ""}".trim(),
                onClick = { vm.selectTab(LibraryViewModel.Tab.WATCH_LATER) },
                forceFocused = state.tab == LibraryViewModel.Tab.WATCH_LATER,
                // 进「我的库」把落点放在第一枚页签上：遥控器用户不用先猜焦点在哪
                entryFocus = true,
                focusRequester = tabEntry,
            )
            KeywordChip(
                text = if (state.folders.isEmpty()) "收藏夹" else "收藏夹 ${state.folders.size}",
                onClick = { vm.selectTab(LibraryViewModel.Tab.FOLDERS) },
                forceFocused = state.tab == LibraryViewModel.Tab.FOLDERS,
            )
            if (state.hasHistory) {
                KeywordChip(
                    text = if (state.tab == LibraryViewModel.Tab.HISTORY) {
                        "观看历史 ${state.historyItems.size}".trim()
                    } else {
                        "观看历史"
                    },
                    onClick = { vm.selectTab(LibraryViewModel.Tab.HISTORY) },
                    forceFocused = state.tab == LibraryViewModel.Tab.HISTORY,
                )
            }
            if (state.hasLikes) {
                KeywordChip(
                    text = if (state.tab == LibraryViewModel.Tab.LIKES) {
                        "我点赞的 ${state.likesItems.size}".trim()
                    } else {
                        "我点赞的"
                    },
                    onClick = { vm.selectTab(LibraryViewModel.Tab.LIKES) },
                    forceFocused = state.tab == LibraryViewModel.Tab.LIKES,
                )
            }
            if (inFolder) {
                KeywordChip(text = "回到目录", onClick = { vm.backToFolders() })
            }
        }

        Spacer(Modifier.height(18.dp))

        // 内容区必须吃满剩余高度：空态/登录引导要垂直居中，否则标题和按钮会被顶到屏幕外
        Box(Modifier.weight(1f).fillMaxWidth()) {
        when {
            state.loading -> LoadingPane(label = "正在取我的库…")

            state.needsLogin -> LoginGate(onLogin = onLogin)

            state.error != null -> ErrorPane(
                message = state.error.orEmpty(),
                onRetry = vm::refresh,
            )

            showGrid -> ItemsGrid(
                modifier = Modifier.fillMaxSize(),
                items = visibleItems,
                hasMore = gridMore,
                loadingMore = gridLoadingMore,
                emptyTitle = when {
                    inFolder -> "这个收藏夹是空的"
                    state.tab == LibraryViewModel.Tab.HISTORY -> "还没有观看历史"
                    state.tab == LibraryViewModel.Tab.LIKES -> "还没有点过赞"
                    else -> "稍后再看是空的"
                },
                emptyHint = when {
                    inFolder -> "在 B 站 App 里把视频收进这个收藏夹，这里会出现"
                    state.tab == LibraryViewModel.Tab.HISTORY ->
                        "这是 B 站账号的云端观看历史，登录后手机与电视看到的是同一份"
                    state.tab == LibraryViewModel.Tab.LIKES ->
                        "在详情页按「点赞」，或者手机 B 站里点过赞的视频都会出现在这里"
                    else -> "在 B 站 App 里点「稍后再看」，或者看完一半的内容会留在这里"
                },
                onOpen = onOpen,
                onResume = onResume,
                onLoadMore = vm::loadMore,
            )

            // 收藏夹目录
            state.folders.isEmpty() -> EmptyPane(
                title = "还没有收藏夹",
                hint = "在 B 站 App 或网页里收藏任意视频，这里就会出现「默认收藏夹」。",
                icon = Icons.Rounded.FolderOpen,
            )

            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(state.folders, key = { it.id }) { folder ->
                    FolderRow(folder = folder, onClick = { vm.openFolder(folder) })
                }
            }
        }
        }
    }
}

@Composable
private fun ItemsGrid(
    modifier: Modifier = Modifier,
    items: List<MediaItem>,
    hasMore: Boolean,
    loadingMore: Boolean,
    emptyTitle: String,
    emptyHint: String,
    onOpen: (MediaItem) -> Unit,
    onResume: (MediaItem) -> Unit,
    onLoadMore: () -> Unit,
) {
    if (items.isEmpty()) {
        EmptyPane(title = emptyTitle, hint = emptyHint, icon = Icons.Rounded.BookmarkBorder)
        return
    }
    BoxWithConstraints(modifier) {
        val wallColumns = WallGrid.columns(maxWidth, LocalCompactUi.current)
        val gridState = rememberLazyGridState()
        // 续页跟首页、搜索结果一致：滑到底自己来，不再摆按钮
        gridState.loadMoreNearEnd(enabled = hasMore, onLoadMore = onLoadMore)
        LazyVerticalGrid(
            columns = GridCells.Fixed(wallColumns),
            state = gridState,
            modifier = Modifier.fillMaxSize(),
            // 左右留白由外层的 ScreenPadding 给，这里只管底部（再给一次就是双重缩进）
            contentPadding = PaddingValues(bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(WeftDimen.CardGap),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            gridItems(items, key = { it.id.toString() }) { item ->
                BoxWithConstraints {
                    PosterCard(
                        item = item,
                        onClick = { if ((item.progress ?: 0f) > 0f) onResume(item) else onOpen(item) },
                        width = maxWidth,
                    )
                }
            }
            if (loadingMore) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) {
                        Text("正在加载更多…", style = WeftType.Body, color = WeftColors.TextSecondary)
                    }
                }
            }
        }
    }
}

/**
 * 未登录引导。
 *
 * 不复用 [EmptyPane]：这里必须有一个「去扫码登录」按钮，而 EmptyPane 的 action 是
 * 可选槽位，放在竖向滚动页里容易被挤出可视区——按钮看不见，用户就只能自己去找设置。
 * 自己排版，保证图标、文案、按钮三者一定同屏。
 */
@Composable
private fun LoginGate(onLogin: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                modifier = Modifier
                    .size(78.dp)
                    .clip(CircleShape)
                    .background(WeftColors.Surface)
                    .border(1.dp, WeftColors.Outline, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.BookmarkBorder,
                    contentDescription = null,
                    tint = WeftColors.TextDisabled,
                    modifier = Modifier.size(30.dp),
                )
            }
            Spacer(Modifier.height(20.dp))
            Text(
                "需要登录 B 站账号",
                style = WeftType.Title.copy(fontSize = 24.sp),
                color = WeftColors.TextPrimary,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                "登录后，稍后再看与收藏夹会同步到这里；视频本身不登录也能看。",
                style = WeftType.Body,
                color = WeftColors.TextSecondary,
            )
            Spacer(Modifier.height(24.dp))
            WeftButton(text = "去扫码登录", tone = ButtonTone.Primary, onClick = onLogin)
        }
    }
}

/** 收藏夹一行：名字在左、条数在右，不加封面缩略图——B 站目录接口本身不返回封面。 */
@Composable
private fun FolderRow(folder: LibraryFolder, onClick: () -> Unit) {
    FocusableSurface(onClick = onClick, shape = RoundedCornerShape(WeftDimen.RadiusPanel)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(WeftColors.Surface)
                .padding(horizontal = 22.dp, vertical = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.FolderOpen,
                contentDescription = null,
                tint = WeftColors.Accent,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = folder.title,
                    style = WeftType.Title.copy(fontSize = 20.sp),
                    color = WeftColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text("${folder.count} 个视频", style = WeftType.Body, color = WeftColors.TextSecondary)
            }
        }
    }
}

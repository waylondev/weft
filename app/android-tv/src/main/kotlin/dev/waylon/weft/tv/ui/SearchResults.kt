package dev.waylon.weft.tv.ui

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.ui.tokens.LocalCompactUi
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.FocusMemory
import dev.waylon.weft.ui.tv.PosterCard
import dev.waylon.weft.ui.tv.loadMoreNearEnd

/**
 * 搜索结果墙。
 *
 * 焦点走 Compose 原生机制：每张 [PosterCard] 都是真实可聚焦节点，遥控器方向键由框架在
 * 卡片间做几何导航，聚焦项由 Compose 默认的最小可见滚动自动完整滚入视口
 * （第三排不再停在半个卡片上）。这里不再自持游标、不拦截方向键、不手写几何滚动。
 *
 * 唯一的显式焦点桥是「第一行按上」：用 [focusProperties] 声明式指向排序行 / 搜索框，
 * 替代旧的容器 onPreviewKeyEvent 手动改下标。
 */
@Composable
internal fun ResultsBlock(
    vm: SearchViewModel,
    state: SearchViewModel.UiState,
    onOpen: (MediaItem, Int) -> Unit,
    gridState: LazyGridState,
    /** 绑到第一张卡：提交搜索后 / 从排序行按下时把焦点送进墙。 */
    firstCardRequester: FocusRequester,
    /** 第一行卡片按「上」的落点（排序首项或搜索框壳）。 */
    firstRowUpRequester: FocusRequester,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wallColumns = WallGrid.columns(maxWidth, LocalCompactUi.current)
        // 与首页完全一致的格宽/密度算法：搜索区顶部还压着搜索框与排序行，可用高度更矮，
        // 必须按高度反推封面，保证一屏两整行；否则高卡片会让连续↓贴底、上方行被回收后↑几何导航失败。
        val hPad = 10.dp
        val bottomPad = 24.dp
        val gapH = WeftDimen.CardGap
        val gapV = 20.dp
        val cellWidth = (maxWidth - hPad * 2 - gapH * (wallColumns - 1)) / wallColumns
        val coverHeight = WallGrid.fitCoverHeight(
            cellWidth = cellWidth,
            availableHeight = maxHeight - bottomPad,
            verticalGap = gapV,
        )

        // 续页纯滚动驱动：焦点自动滚动到尾部、visibleItemsInfo 变化即触发，不依赖游标。
        gridState.loadMoreNearEnd(
            enabled = state.hasMore && state.results.isNotEmpty(),
            onLoadMore = vm::loadMore,
        )

        WallFocusScope {
        LazyVerticalGrid(
            columns = GridCells.Fixed(wallColumns),
            state = gridState,
            modifier = Modifier.fillMaxSize(),
            cacheWindow = WallGrid.FocusCacheWindow,
            // 左右各留 10dp：卡片聚焦会放大约 1.04 倍并上浮，不留余量时第一列/最后一列会被屏幕边缘裁掉
            contentPadding = PaddingValues(start = hPad, end = hPad, bottom = bottomPad),
            horizontalArrangement = Arrangement.spacedBy(gapH),
            verticalArrangement = Arrangement.spacedBy(gapV),
        ) {
            gridItems(state.visible, key = { it.id.toString() }) { item ->
                val index = state.visible.indexOf(item)
                PosterCard(
                    item = item,
                    onClick = {
                        // 触摸打开时焦点未必在这张卡上（触摸不移动 Compose 焦点），
                        // 显式记一次 key+位置，保证从详情返回能恢复到它。
                        // 遥控器打开时 onFocusChanged 已记过，这里重复写同值无害。
                        FocusMemory.note(item.id.toString(), index)
                        onOpen(item, index)
                    },
                    width = cellWidth,
                    coverHeight = coverHeight,
                    // 搜索只读当前源，结果卡不再重复挂源名角标（同首页）。
                    showBadge = false,
                    focusIndex = index,
                    // 首卡挂外部 requester，供「提交后焦点进墙 / 排序行 DOWN」主动请求。
                    focusRequester = if (index == 0) firstCardRequester else null,
                    // 第一行按上确定回头部；其余行不设，走框架默认几何导航（同列上一张）。
                    modifier = if (index < wallColumns) {
                        Modifier.focusProperties { up = firstRowUpRequester }
                    } else {
                        Modifier
                    },
                )
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                SearchListFooter(
                    loadingMore = state.loadingMore,
                    loadMoreError = state.loadMoreError,
                    hasMore = state.hasMore,
                    onRetryLoadMore = vm::loadMore,
                )
            }
        }
        }
    }
}

/**
 * 结果墙底部唯一的状态行：加载更多 / 分页失败重试 / 到底提示。
 *
 * 只在对应状态出现，常态不占位；不弹对话框，也不挤占顶部排序行。
 * 排序 / 筛选刷新失败不在此占位：旧结果保留、排序高亮回退，并用瞬时 Toast 说明
 * （见 SearchScreen 的 notice 副作用），避免在列表末尾常驻一行「刷新失败重试」。
 * 分页失败的重试只接触摸手势、不进遥控器焦点链：TV 上滚到底会由 loadMoreNearEnd 自动重试，
 * 焦点始终留在卡片上，不会被一个底部按钮抢走。
 */
@Composable
private fun SearchListFooter(
    loadingMore: Boolean,
    loadMoreError: Boolean,
    hasMore: Boolean,
    onRetryLoadMore: () -> Unit,
) {
    val footer: Triple<String, Boolean, (() -> Unit)?>? = when {
        loadingMore -> Triple("正在加载更多…", false, null)
        loadMoreError -> Triple("加载失败，点此重试", true, onRetryLoadMore)
        // 到底文案全站统一：footer 在列表末尾、滚到底才可见，第一页就到底也明确告知，避免误以为卡住。
        !hasMore -> Triple("已经到底了", false, null)
        else -> null
    }

    footer?.let { (text, isAction, onClick) ->
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 14.dp, bottom = 8.dp)
                .then(
                    if (onClick != null) {
                        Modifier.pointerInput(Unit) { detectTapGestures { onClick.invoke() } }
                    } else {
                        Modifier
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text,
                style = WeftType.Body.copy(fontSize = 13.sp),
                color = if (isAction) WeftColors.Accent else WeftColors.TextDisabled,
            )
        }
    }
}

package dev.waylon.weft.tv.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.ui.tokens.LocalCompactUi
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.PosterCard
import dev.waylon.weft.ui.tv.loadMoreNearEnd

/**
 * 搜索结果墙。
 *
 * 排序 / 分区 / 时长 / 源全部常驻在结果墙上方的 [SearchFilterBar] 与源分段里，
 * 这里只负责卡片网格、自持游标焦点和滚到底自动续页。
 *
 * 焦点走应用自持游标（和首页同一套）：卡片不参与系统焦点，高亮只跟 [cur] 走，
 * 避免系统焦点在筛选行和卡片之间自己乱跳、按确认打开错视频。
 */
@Composable
internal fun ResultsBlock(
    vm: SearchViewModel,
    state: SearchViewModel.UiState,
    onOpen: (MediaItem) -> Unit,
    gridState: androidx.compose.foundation.lazy.grid.LazyGridState,
    gridRequester: FocusRequester,
    /** 第一行按「上」：回到筛选行（不支持筛选的单源则回源分段），由 SearchScreen 决定落点。 */
    onGridUp: () -> Unit,
) {
    var wallActive by remember { mutableStateOf(false) }
    var cur by remember { mutableIntStateOf(0) }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wallColumns = WallGrid.columns(maxWidth, LocalCompactUi.current)
        val last = (state.visible.size - 1).coerceAtLeast(0)
        // 游标不能停在被刷掉的位置上：结果换了一批就夹回最后一张
        LaunchedEffect(state.visible.size) { if (cur > last) cur = last }
        // 游标滚出视野才动滚动：每次按键都 scrollToItem 会让画面一跳一跳
        LaunchedEffect(cur, wallActive) {
            if (!wallActive) return@LaunchedEffect
            val info = gridState.layoutInfo
            val visible = info.visibleItemsInfo.map { it.index }
            if (cur !in visible) runCatching { gridState.scrollToItem(cur) }
        }
        // 续页跟首页一样靠滑到底自动来，不再让人停下来找按钮
        gridState.loadMoreNearEnd(enabled = state.hasMore && state.results.isNotEmpty(), onLoadMore = vm::loadMore)
        // 接近尾部就顺手续一页：自持游标下"滑到底"由我们算，不靠网格的滚动事件
        LaunchedEffect(cur, state.hasMore, state.visible.size) {
            if (state.hasMore && cur >= state.visible.size - wallColumns * 2) vm.loadMore()
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(wallColumns),
            state = gridState,
            modifier = Modifier
                .fillMaxSize()
                .focusRequester(gridRequester)
                .onFocusChanged { wallActive = it.isFocused }
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    // 上键回筛选行是跨行桥：必须放在 wallActive 短路之前。刚 requestFocus 的同一帧
                    // 游标可能还没激活，若在这里放行，系统几何导航会把焦点甩到左上角「返回」。
                    if (event.key == Key.DirectionUp) {
                        if (wallActive && cur >= wallColumns) {
                            cur -= wallColumns
                        } else {
                            wallActive = false
                            onGridUp()
                        }
                        return@onPreviewKeyEvent true
                    }
                    if (!wallActive) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.DirectionLeft -> {
                            if (cur > 0) cur--
                            true
                        }
                        Key.DirectionRight -> {
                            if (cur < last) cur++
                            true
                        }
                        Key.DirectionDown -> {
                            if (cur + wallColumns <= last) cur += wallColumns
                            true
                        }
                        Key.DirectionCenter, Key.Enter -> {
                            state.visible.getOrNull(cur)?.let(onOpen)
                            true
                        }
                        else -> false
                    }
                }
                .focusable(),
            // 左右各留 10dp：卡片聚焦会放大约 1.04 倍并上浮，不留余量时第一列/最后一列会被屏幕边缘裁掉
            contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(WeftDimen.CardGap),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            gridItems(state.visible, key = { it.id.toString() }) { item ->
                val index = state.visible.indexOf(item)
                BoxWithConstraints {
                    PosterCard(
                        item = item,
                        onClick = {
                            // 手指点也算：先把这个位置记成游标，再打开
                            cur = index
                            onOpen(item)
                        },
                        width = maxWidth,
                        // 和首页同一套尺度：16:9 封面、卡片高随格宽算。
                        coverHeight = maxWidth * 9f / 16f,
                        // 高亮由 cur 决定，不靠系统焦点：系统焦点在这一层只会添乱
                        forcedFocus = wallActive && index == cur,
                        active = wallActive,
                    )
                }
            }
            if (state.loadingMore) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) {
                        Text("正在加载更多…", style = WeftType.Body, color = WeftColors.TextSecondary)
                    }
                }
            }
        }
    }
}

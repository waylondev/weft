package dev.waylon.weft.tv.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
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
import androidx.compose.runtime.withFrameNanos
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
 * 排序常驻在结果墙上方、与搜索框同一行，这里只负责卡片网格、自持游标焦点和滚到底自动续页。
 *
 * 焦点走应用自持游标（和首页同一套）：卡片不参与系统焦点，高亮只跟 [cur] 走，
 * 避免系统焦点在排序行和卡片之间自己乱跳、按确认打开错视频。
 */
@Composable
internal fun ResultsBlock(
    vm: SearchViewModel,
    state: SearchViewModel.UiState,
    onOpen: (MediaItem, Int) -> Unit,
    gridState: androidx.compose.foundation.lazy.grid.LazyGridState,
    gridRequester: FocusRequester,
    /** 第一行按「上」：回到排序行（不支持排序的单源则回搜索框），由 SearchScreen 决定落点。 */
    onGridUp: () -> Unit,
    /** 从详情返回的恢复信号：tick 变化时把游标还原到 [restoreIndex]，且本次获焦不滚回顶部。 */
    restoreTick: Int = 0,
    restoreIndex: Int = 0,
) {
    var wallActive by remember { mutableStateOf(false) }
    var cur by remember { mutableIntStateOf(0) }
    // 返回恢复时，grid 获焦触发的「归零滚顶」effect 要让位一次：保留原滚动位置与原卡片。
    var skipResetOnFocus by remember { mutableStateOf(false) }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wallColumns = WallGrid.columns(maxWidth, LocalCompactUi.current)
        val last = (state.visible.size - 1).coerceAtLeast(0)
        // 游标不能停在被刷掉的位置上：结果换了一批就夹回最后一张
        LaunchedEffect(state.visible.size) { if (cur > last) cur = last }
        // 从详情返回：先把游标还原到打开的那张，并标记下一次获焦不要归零滚顶。
        LaunchedEffect(restoreTick) {
            if (restoreTick > 0) {
                skipResetOnFocus = true
                cur = restoreIndex.coerceIn(0, last)
            }
        }
        // 每次从排序 / 搜索框进入结果墙（grid 重新获焦）都落到第一排第一张并滚到顶部。
        // 真机曾稳定落在第二张：容器获焦与系统默认焦点导航同帧竞争。卡片已不参与系统焦点，
        // 这里再显式把游标归零，保证「进墙 = 第一张」。
        // 例外：从详情返回（skipResetOnFocus）保留位置，交给几何跟随把原卡完整露出。
        LaunchedEffect(wallActive) {
            if (wallActive) {
                if (skipResetOnFocus) {
                    skipResetOnFocus = false
                } else {
                    cur = 0
                    runCatching { gridState.scrollToItem(0) }
                }
            }
        }
        // 游标移动后做最小滚动，让目标卡【完整】落在视口内（对齐 Leanback
        // requestRectangleOnScreen 的行为）。旧逻辑只在「完全滚出视野」时才滚，
        // 第三排半露在底边时 visibleItemsInfo 仍算它可见，于是高亮停在半个卡片上。
        LaunchedEffect(cur, wallActive) {
            if (!wallActive) return@LaunchedEffect
            ensureGridItemFullyVisible(gridState, cur)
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
                    // 上键回排序行是跨行桥：必须放在 wallActive 短路之前。刚 requestFocus 的同一帧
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
                            state.visible.getOrNull(cur)?.let { onOpen(it, cur) }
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
                            onOpen(item, index)
                        },
                        width = maxWidth,
                        // 和首页同一套尺度：16:9 封面、卡片高随格宽算。
                        coverHeight = maxWidth * 9f / 16f,
                        // 高亮只跟自持游标：forcedFocus 画当前卡；active 仅对游标卡为 true，
                        // 其余卡即使系统焦点残留在其上，FocusableSurface 也会关掉焦点环与放大，
                        // 杜绝「系统焦点一张 + 游标一张」的双框。grid 容器仍是唯一按键锚点。
                        forcedFocus = wallActive && index == cur,
                        active = wallActive && index == cur,
                        // 搜索只读当前源，结果卡不再重复挂源名角标（同首页）。
                        showBadge = false,
                    )
                }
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

/**
 * 结果墙底部唯一的状态行：加载更多 / 分页失败重试 / 到底提示。
 *
 * 只在对应状态出现，常态不占位；不弹对话框，也不挤占顶部排序行。
 * 排序 / 筛选刷新失败不在此占位：旧结果保留、排序高亮回退，并用瞬时 Toast 说明
 * （见 SearchScreen 的 notice 副作用），避免在列表末尾常驻一行「刷新失败重试」。
 * 分页失败的重试只接触摸手势、不进遥控器焦点链：TV 上滚到底会由 loadMoreNearEnd 自动重试，
 * 焦点始终留在卡片游标上，不会被一个底部按钮抢走。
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

/**
 * 让 [index] 这一格完整落在网格视口内：目标被上/下边缘裁切时，按实测 offset/size 做最小距离
 * 滚动；目标还没组合（刚跨到视口外）时先 [LazyGridState.scrollToItem] 滚到它，下一帧再精修。
 * 与首页内容墙的滚动跟随是同一套算法，避免方向键翻排后选中半个卡片。
 */
private suspend fun ensureGridItemFullyVisible(
    gridState: androidx.compose.foundation.lazy.grid.LazyGridState,
    index: Int,
) {
    var rounds = 0
    while (rounds < 8) {
        rounds++
        val info = gridState.layoutInfo
        val visible = info.visibleItemsInfo
        if (visible.isEmpty()) {
            withFrameNanos { }
            continue
        }
        val target = visible.firstOrNull { it.index == index }
        if (target != null) {
            val below = target.offset.y + target.size.height - info.viewportEndOffset
            val above = target.offset.y - info.viewportStartOffset
            val delta = when {
                above < 0 -> above
                below > 0 -> below
                else -> 0
            }
            if (delta == 0) return
            gridState.scrollBy(delta.toFloat())
        } else {
            gridState.scrollToItem(index)
        }
        withFrameNanos { }
    }
}

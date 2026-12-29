package dev.waylon.weft.tv.ui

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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.provider.SearchSort
import dev.waylon.weft.ui.tokens.LocalCompactUi
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.ButtonTone
import dev.waylon.weft.ui.tv.KeywordChip
import dev.waylon.weft.ui.tv.MetaChip
import dev.waylon.weft.ui.tv.PosterCard
import dev.waylon.weft.ui.tv.WeftButton
import dev.waylon.weft.ui.tv.loadMoreNearEnd
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/**
 * 结果区。
 *
 * 三组筛选曾经常驻在结果上方，把结果墙压成一条缝——用户原话是「这也太难用了」。
 * 电视应用的标准做法是给一个「筛选」入口：默认只占一行，点开才展开条件，收起后结果墙独占整屏。
 * 已生效的条件会写回按钮标题（「筛选 · 番剧 · 最多播放」），用户随时知道自己看的是什么条件下的结果。
 */
@Composable
internal fun ResultsBlock(
    vm: SearchViewModel,
    state: SearchViewModel.UiState,
    onOpen: (MediaItem) -> Unit,
    gridState: androidx.compose.foundation.lazy.grid.LazyGridState,
    gridRequester: FocusRequester,
    filterRequester: FocusRequester,
    catRequester: FocusRequester,
    sortRequester: FocusRequester,
    durationRequester: FocusRequester,
) {
    var focusedIndex by remember { mutableStateOf(-1) }
    val panelOpen = state.filterPanelOpen

    // 摘要由 UiState 统一算：结果头、空态、筛选按钮同一份，改文案不会漏。
    val summary = state.filterSummary

    // 收起只管关；焦点回「筛选」由上层 SearchScreen 统一处理（它比结果区活得久）
    fun closePanel() {
        vm.setFilterPanelOpen(false)
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "${state.results.size} 个结果",
                    style = WeftType.Title.copy(fontSize = 20.sp),
                    color = WeftColors.TextPrimary,
                )
                Spacer(Modifier.width(12.dp))
                MetaChip(text = "来自 ${state.sourceCount} 个源")
                // 关键词不再重复写在结果头上：它就在上面的输入框里，写两遍只是把
                // 「筛选」按钮往右挤。空出来的宽度留给统计和条件摘要。
                Spacer(Modifier.weight(1f))
                if (state.loading) {
                    Spacer(Modifier.width(12.dp))
                    Text("正在刷新…", style = WeftType.Body, color = WeftColors.Accent)
                }
                WeftButton(
                    text = if (summary.isBlank()) "筛选" else "筛选 · $summary",
                    icon = Icons.Rounded.Tune,
                    tone = ButtonTone.Ghost,
                    focusRequester = filterRequester,
                    onClick = { vm.setFilterPanelOpen(true) },
                )
            }

            // 排序常驻一行：用户要的是"最新 / 热度 / 弹幕"这种一眼能选的东西，
            // 而不是藏在「筛选」面板里翻开会话。改一下立刻重搜，选中项亮着。
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "排序",
                    style = WeftType.Label,
                    color = WeftColors.TextDisabled,
                )
                Spacer(Modifier.width(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SearchSort.entries.forEach { sort ->
                        KeywordChip(
                            text = sort.label,
                            onClick = { vm.setSort(sort) },
                            forceFocused = state.filter.sort == sort,
                            // 当前排序那枚就是"结果墙往上"的落点：遥控器从卡片按 ↑
                            // 先回到排序，再 ↑ 才是「筛选」按钮，层级和视觉顺序一致。
                            focusRequester = if (state.filter.sort == sort) sortRequester else null,
                        )
                    }
                }
            }

            // 每个源各命中多少，一眼能看出「这个源到底有没有」；只有多源时才有意义
            if (state.facets.size > 1) {
                Spacer(Modifier.height(10.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    item {
                        KeywordChip(
                            text = "全部 ${state.results.size}",
                            onClick = { vm.setSourceFilter(null) },
                            forceFocused = state.sourceFilter == null,
                        )
                    }
                    items(state.facets, key = { "facet-${it.first}" }) { (providerId, count) ->
                        KeywordChip(
                            text = "${state.sourceNames[providerId] ?: providerId} $count",
                            onClick = { vm.setSourceFilter(providerId) },
                            forceFocused = state.sourceFilter == providerId,
                        )
                    }
                }
            }

            // 只在"筛选没说全"的时候才解释：源不认这个约束时，结果里会混进超长的，
            // 那是用户唯一需要知道的例外。全部命中就不必占一行字。
            val beyond = state.results.size - state.withinDuration
            if (state.filter.maxDurationSec != null && beyond > 0) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "「${summary}」命中 ${state.withinDuration} 条 · 另 $beyond 条超出时长（该源不按时长过滤）",
                    style = WeftType.Body,
                    color = WeftColors.TextDisabled,
                )
            }

            Spacer(Modifier.height(14.dp))
            // 滚到底自动续页：电视上让人为了"看更多"再去按一次按钮是反的，
            BoxWithConstraints(Modifier.weight(1f)) {
                val wallColumns = WallGrid.columns(maxWidth, LocalCompactUi.current)
                // 续页跟首页一样靠滑到底自动来，不再让人停下去找按钮
                gridState.loadMoreNearEnd(enabled = state.hasMore && state.results.isNotEmpty(), onLoadMore = vm::loadMore)
                LazyVerticalGrid(
                    columns = GridCells.Fixed(wallColumns),
                    state = gridState,
                    modifier = Modifier
                        .fillMaxSize()
                        .onPreviewKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            // 第一行按「上」回到结果头，而不是被左侧导航抢走；往下翻过之后应该逐行往回走
                            if (event.key == Key.DirectionUp) {
                                val info = gridState.layoutInfo
                                val rowTop = info.visibleItemsInfo.minByOrNull { it.index }?.offset?.y ?: 0
                                val columns = info.visibleItemsInfo.count { it.offset.y == rowTop }
                                if (gridState.firstVisibleItemIndex == 0 && focusedIndex in 0 until columns) {
                                    // 先回排序行（它在结果头和卡片之间），再往上才是「筛选」
                                    runCatching { sortRequester.requestFocus() }.isSuccess
                                } else {
                                    false
                                }
                            } else {
                                false
                            }
                        },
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
                                onClick = { onOpen(item) },
                                width = maxWidth,
                                // 和首页同一套尺度：16:9 封面、卡片高随格宽算。
                                // 之前这里是默认的 2:3 竖版，一屏只放得下一排半，右边还空一条，
                                // 用户的原话是"简直把屏幕浪费了"。
                                coverHeight = maxWidth * 9f / 16f,
                                onFocused = { if (it) focusedIndex = index },
                                focusRequester = if (index == 0) gridRequester else null,
                                entryFocus = true,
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

        if (panelOpen) {
            FilterPanel(
                state = state,
                vm = vm,
                catRequester = catRequester,
                sortRequester = sortRequester,
                durationRequester = durationRequester,
                onClose = ::closePanel,
            )
        }
    }
}

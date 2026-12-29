package dev.waylon.weft.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import dev.waylon.weft.core.provider.SearchSort
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.KeywordChip

/**
 * 单源搜索的常驻筛选条（目前只有哔哩哔哩这类实现了 [dev.waylon.weft.core.provider.FilterableSearch]
 * 的源才会出现）。
 *
 * 设计上刻意只保留一行、且只放搜索场景真正高频的两项：
 * - 排序：综合 / 最多播放 / 最新发布 / 弹幕最多；
 * - 时长：不限 / 10 分内 / 30 分内 / 60 分内。
 *
 * 不放「分区」：分区是逛分类时的心智（热门页已有），关键词搜索里极少先选分区，
 * 还会白占一整行高度。多源聚合（全部源）时整个筛选条不显示——这些是单源服务端能力，
 * 混在聚合结果里会造成「只有一个源被筛」的不一致。
 *
 * 方向键在行间闭环：↑ 回源分段，↓ 进结果墙；行内左右在同一条横滑行里移动。
 */
@Composable
internal fun SearchFilterBar(
    state: SearchViewModel.UiState,
    vm: SearchViewModel,
    /** 筛选行第一枚 chip（排序「综合」）：源分段 ↓、结果墙 ↑ 都落到这里。 */
    firstRequester: FocusRequester,
    /** 筛选行再按上：回源分段。 */
    onUpToScope: () -> Unit,
    /** 筛选行按下：有结果进结果墙，空/错态落到重试等主动作。 */
    onDown: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionUp -> {
                        onUpToScope()
                        true
                    }
                    Key.DirectionDown -> {
                        onDown()
                        true
                    }
                    else -> false
                }
            },
    ) {
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(end = 8.dp),
            modifier = Modifier.weight(1f),
        ) {
            item { GroupLabel("排序") }
            itemsIndexed(SearchSort.entries) { index, sort ->
                KeywordChip(
                    text = sort.label,
                    forceFocused = state.filter.sort == sort,
                    focusRequester = if (index == 0) firstRequester else null,
                    onClick = { vm.setSort(sort) },
                )
            }
            item { GroupDivider() }
            item { GroupLabel("时长") }
            item {
                KeywordChip(
                    text = "不限",
                    forceFocused = state.filter.maxDurationSec == null,
                    onClick = { vm.setDuration(null) },
                )
            }
            itemsIndexed(DURATION_CHOICES) { _, (sec, label) ->
                KeywordChip(
                    text = label,
                    forceFocused = state.filter.maxDurationSec == sec,
                    onClick = { vm.setDuration(sec) },
                )
            }
        }
        FilterStatus(state = state, onRetry = vm::retryFilter)
    }
}

@Composable
private fun GroupLabel(text: String) {
    Text(
        text = text,
        style = WeftType.Mono,
        color = WeftColors.TextDisabled,
        modifier = Modifier.padding(end = 2.dp),
    )
}

@Composable
private fun GroupDivider() {
    Spacer(Modifier.width(6.dp))
    Box(
        modifier = Modifier
            .padding(horizontal = 6.dp)
            .width(1.dp)
            .height(20.dp)
            .background(WeftColors.Outline),
    )
    Spacer(Modifier.width(6.dp))
}

/** 筛选行右侧的轻状态：后台刷新中 / 有旧结果时刷新失败（可重试）。 */
@Composable
private fun FilterStatus(state: SearchViewModel.UiState, onRetry: () -> Unit) {
    when {
        state.refreshing ->
            Text("正在刷新…", style = WeftType.Body, color = WeftColors.Accent)

        state.error != null && state.results.isNotEmpty() -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "刷新失败：${state.error}",
                style = WeftType.Body,
                color = WeftColors.Danger,
                maxLines = 1,
            )
            Spacer(Modifier.width(8.dp))
            KeywordChip(text = "重试", onClick = onRetry)
        }
    }
}

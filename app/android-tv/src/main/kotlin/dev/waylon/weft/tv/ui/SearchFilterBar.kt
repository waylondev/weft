package dev.waylon.weft.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.remember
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
 * 搜索结果页的常驻筛选条。
 *
 * 旧版把排序收进「排序 · 综合」下拉、把分区 / 时长收进「筛选」弹层，真机上用户根本不会点开，
 * 等于没有筛选。这里把常用条件全部平铺、一眼可见：
 * - 第一行：排序四枚（综合 / 最多播放 / 最新发布 / 弹幕最多），只有四项，直接排开；
 * - 第二行：分区 + 时长合并成一条横向滚动行（分区有几十个，横滑是电视通用动作，不再藏进弹层）。
 *
 * 不支持服务端筛选的单源（目前是 A站）不摆点了没反应的选项，给一句实话，并提供一键切到可用源。
 * 方向键在行间闭环：排序 ↑ 回源分段、↓ 进分区行；分区行 ↑ 回排序、↓ 进结果墙。
 */
@Composable
internal fun SearchFilterBar(
    state: SearchViewModel.UiState,
    vm: SearchViewModel,
    /** 排序行第一枚 chip：源分段 ↓、结果墙 ↑ 都落到这里。 */
    firstRequester: FocusRequester,
    /** 排序行再按上：回源分段。 */
    onUpToScope: () -> Unit,
    /** 分区 / 时长行按下：进结果墙。 */
    onDownToGrid: () -> Unit,
) {
    // 分区行第一枚（「全部分区」）：排序行 ↓ 落到这里。
    val categoryRequester = remember { FocusRequester() }

    Column(modifier = Modifier.fillMaxWidth()) {
        if (state.filterSupported) {
            // 第一行：排序平铺，右侧放后台刷新 / 刷新失败状态。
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
                                runCatching { categoryRequester.requestFocus() }
                                true
                            }
                            else -> false
                        }
                    },
            ) {
                GroupLabel("排序")
                SearchSort.entries.forEachIndexed { index, sort ->
                    KeywordChip(
                        text = sort.label,
                        forceFocused = state.filter.sort == sort,
                        focusRequester = if (index == 0) firstRequester else null,
                        onClick = { vm.setSort(sort) },
                    )
                    if (index != SearchSort.entries.lastIndex) Spacer(Modifier.width(8.dp))
                }
                Spacer(Modifier.weight(1f))
                FilterStatus(state = state, onRetry = vm::retryFilter)
            }

            Spacer(Modifier.height(6.dp))

            // 第二行：分区 + 时长同一条横向滚动，中间竖线分组，避免两条滚动行互相抢焦点。
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (event.key) {
                            Key.DirectionUp -> {
                                runCatching { firstRequester.requestFocus() }
                                true
                            }
                            Key.DirectionDown -> {
                                onDownToGrid()
                                true
                            }
                            else -> false
                        }
                    },
            ) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(end = 8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    item { GroupLabel("分区") }
                    itemsIndexed(CATEGORY_CHOICES) { index, (id, label) ->
                        KeywordChip(
                            text = label,
                            forceFocused = state.filter.categoryId == id,
                            focusRequester = if (index == 0) categoryRequester else null,
                            onClick = { vm.setCategory(id) },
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
            }

            // 全部源模式：分区 / 排序 / 时长只对认它的源生效，必须说明，否则用户以为 A站也被筛了。
            state.filterNote?.let { note ->
                Spacer(Modifier.height(4.dp))
                Text(
                    text = note,
                    style = WeftType.Body,
                    color = WeftColors.TextDisabled,
                    maxLines = 1,
                )
            }
        } else {
            // 单源不支持服务端筛选：不摆点了没反应的选项，给实话 + 一键切到支持筛选的源。
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                val name = state.scopes.firstOrNull { it.id == state.sourceFilter }?.name.orEmpty()
                Text(
                    text = "「$name」仅支持关键词搜索，分区 / 排序 / 时长可在哔哩哔哩使用",
                    style = WeftType.Body,
                    color = WeftColors.TextDisabled,
                    maxLines = 1,
                )
                Spacer(Modifier.weight(1f))
                FilterStatus(state = state, onRetry = vm::retryFilter)
                val filterable = state.scopes.firstOrNull { it.filterable }
                if (filterable != null) {
                    Spacer(Modifier.width(10.dp))
                    KeywordChip(
                        text = "用「${filterable.name}」筛选",
                        onClick = { vm.setScope(filterable.id) },
                    )
                }
            }
        }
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
    Box(
        modifier = Modifier
            .padding(horizontal = 6.dp)
            .width(1.dp)
            .height(20.dp)
            .background(WeftColors.Outline),
    )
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

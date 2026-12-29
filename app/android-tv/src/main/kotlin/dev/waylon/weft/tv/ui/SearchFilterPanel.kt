package dev.waylon.weft.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.waylon.weft.core.provider.SearchSort
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.FocusOnReady
import dev.waylon.weft.ui.tv.GlassPanel
import dev.waylon.weft.ui.tv.KeywordChip

/**
 * 筛选面板：分区 / 排序 / 时长三行，改一项立刻重搜。
 *
 * 方向键在这里是"行间移动"：↑ 回上一行、最后一行 ↓ 收起面板并回到「筛选」按钮。
 * 打开时焦点自动落到第一行第一项，遥控器用户不用再摸方向。
 */
@Composable
internal fun FilterPanel(
    state: SearchViewModel.UiState,
    vm: SearchViewModel,
    catRequester: FocusRequester,
    sortRequester: FocusRequester,
    durationRequester: FocusRequester,
    onClose: () -> Unit,
) {
    val collapseRequester = remember { FocusRequester() }
    // 返回键先收面板，而不是直接退出搜索页
    androidx.activity.compose.BackHandler(enabled = true) { onClose() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(WeftColors.Void.copy(alpha = 0.74f))
            .padding(horizontal = 40.dp, vertical = 12.dp)
            // 只吃触摸：clickable 默认可获焦，遥控器按确认键会落到这层遮罩上把面板关掉。
            .pointerInput(Unit) { detectTapGestures { onClose() } },
        contentAlignment = Alignment.Center,
    ) {
        // 高度写死：真机上"内容自适应"量出的高度会塌成 0，内容向下溢出、被屏幕下沿裁掉
        // （手机横屏可用高度只有 ~300dp，靠 wrap 赌不赢）。给定高度 + 内部滚动最稳。
        GlassPanel(modifier = Modifier.fillMaxWidth(0.88f).height(244.dp)) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 26.dp, vertical = 14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("筛选", style = WeftType.Title.copy(fontSize = 20.sp), color = WeftColors.TextPrimary)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        if (state.filterSupported) "改一项立刻重搜 · ↓ 收起" else "这个源只支持关键词搜索",
                        style = WeftType.Body,
                        color = WeftColors.TextDisabled,
                    )
                    Spacer(Modifier.weight(1f))
                    KeywordChip(
                        text = "收起",
                        onClick = onClose,
                        focusRequester = collapseRequester,
                    )
                }
                Spacer(Modifier.height(8.dp))
                state.filterNote?.let { note ->
                    Text(
                        text = note,
                        style = WeftType.Body,
                        color = WeftColors.TextDisabled,
                    )
                    Spacer(Modifier.height(8.dp))
                }
                if (state.filterSupported) {
                    FilterRow(
                        label = "分区",
                        labels = CATEGORY_CHOICES.map { it.second to (state.filter.categoryId == it.first) },
                        rowRequester = catRequester,
                        onUp = collapseRequester,
                        onDown = { runCatching { sortRequester.requestFocus() } },
                        onPick = { index -> vm.setCategory(CATEGORY_CHOICES[index].first) },
                    )
                    Spacer(Modifier.height(6.dp))
                    FilterRow(
                        label = "排序",
                        labels = SearchSort.entries.map { it.label to (state.filter.sort == it) },
                        rowRequester = sortRequester,
                        onUp = catRequester,
                        onDown = { runCatching { durationRequester.requestFocus() } },
                        onPick = { index -> vm.setSort(SearchSort.entries[index]) },
                    )
                    Spacer(Modifier.height(6.dp))
                    FilterRow(
                        label = "时长",
                        labels = buildList {
                            add("不限" to (state.filter.maxDurationSec == null))
                            DURATION_CHOICES.forEach { add(it.second to (state.filter.maxDurationSec == it.first)) }
                        },
                        rowRequester = durationRequester,
                        onUp = sortRequester,
                        onDown = { onClose() },
                        onPick = { index ->
                            vm.setDuration(if (index == 0) null else DURATION_CHOICES[index - 1].first)
                        },
                    )
                } else {
                    // 单源不支持服务端筛选：不摆三个点了没反应的选项，焦点直接给「收起」。
                    FocusOnReady(requester = collapseRequester, key = Unit)
                }
            }
        }
    }
}

@Composable
internal fun FilterRow(
    label: String,
    labels: List<Pair<String, Boolean>>,
    rowRequester: FocusRequester,
    onUp: FocusRequester?,
    onDown: (() -> Unit)?,
    onPick: (Int) -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (event.key) {
                Key.DirectionUp -> onUp?.let { runCatching { it.requestFocus() }.isSuccess } ?: false
                Key.DirectionDown -> {
                    onDown?.invoke()
                    onDown != null
                }
                else -> false
            }
        },
    ) {
        // 标签放左边而不是上方：三行筛选因此只占三个 chip 的高度，
        // 手机横屏那点垂直空间才够用（这也是电视跟手机同一套布局的代价）。
        Text(
            text = label,
            style = WeftType.Mono,
            color = WeftColors.TextDisabled,
            modifier = Modifier.width(42.dp),
        )
        // 单行横向排列：每一项固定高度，面板高度因此可预测，不会像 FlowRow 那样换行顶出屏幕。
        // end 留 6dp：条目超宽时最后一片贴着面板右缘会被裁成半截，留白让它看得出"还能往右"。
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(end = 6.dp),
        ) {
            itemsIndexed(labels) { index, (text, selected) ->
                KeywordChip(
                    text = text,
                    onClick = { onPick(index) },
                    focusRequester = if (index == 0) rowRequester else null,
                    forceFocused = selected,
                )
            }
        }
    }
}

@Composable
internal fun FilterRowLabel(text: String) {
    Text(
        text = text,
        style = WeftType.Mono,
        color = WeftColors.TextDisabled,
        modifier = Modifier.padding(bottom = 4.dp),
    )
}

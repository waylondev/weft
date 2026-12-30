package dev.waylon.weft.tv.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.waylon.weft.core.provider.SearchSort
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftMotion
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.FocusableSurface
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 排序分段：和搜索框放在同一行右侧，只在当前源支持服务端排序（如哔哩哔哩）且已搜过后出现。
 *
 * 排序是低频次级操作，不单独占一行、也不做 48dp 大胶囊：30dp 高、13sp 的轻文字，
 * 常态透明，选中浮薄荷浅底，遥控器聚焦时薄荷描边 + 轻微放大。
 *
 * 焦点/操作：整组的 ↑ 回搜索框，↓ 进结果墙 / 空错态主动作；首项按 ← 也回搜索框。
 * 与首页分区行一致，**左右移动即切换**（停留 180ms 防抖，快速横扫只发最后一次，
 * [SearchViewModel.setSort] 同值短路且会取消上一次重搜）；确认键按当前游标立即选。
 * 游标由本组件自持，只认真实的左右键，结果墙 ↑ 回到排序时不会因系统焦点落到第一枚
 * 而把用户已选的「最多播放」误重置成「综合」。
 */
@Composable
internal fun SortSegmented(
    state: SearchViewModel.UiState,
    vm: SearchViewModel,
    /** 排序条的焦点锚点：搜索框 →、结果墙/空态 ↑ 都请求它，动态绑在当前游标那一枚上。 */
    firstRequester: FocusRequester,
    onUp: () -> Unit,
    onDown: () -> Unit,
    onLeftBoundary: () -> Unit,
) {
    val entries = SearchSort.entries
    val scope = rememberCoroutineScope()
    var cursor by remember {
        mutableIntStateOf(entries.indexOf(state.filter.sort).coerceAtLeast(0))
    }
    var switchJob by remember { mutableStateOf<Job?>(null) }

    // 外部复位（空态「清除筛选」、切源后档位变化）时，游标跟到当前选中项。
    LaunchedEffect(state.filter.sort) {
        cursor = entries.indexOf(state.filter.sort).coerceAtLeast(0)
    }

    fun scheduleSwitch(index: Int) {
        val sort = entries.getOrNull(index) ?: return
        if (sort == state.filter.sort) return
        switchJob?.cancel()
        switchJob = scope.launch {
            delay(180)
            vm.setSort(sort)
        }
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (event.key) {
                Key.DirectionUp -> {
                    onUp()
                    true
                }
                Key.DirectionDown -> {
                    onDown()
                    true
                }
                Key.DirectionLeft -> {
                    if (cursor == 0) {
                        onLeftBoundary()
                    } else {
                        cursor--
                        scheduleSwitch(cursor)
                    }
                    true
                }
                Key.DirectionRight -> {
                    if (cursor < entries.lastIndex) {
                        cursor++
                        scheduleSwitch(cursor)
                    }
                    true
                }
                // 左右键已被本层消费、系统焦点不会跟着移动，确认必须按自持游标选，
                // 否则会点到系统焦点停留的那一枚。
                Key.DirectionCenter, Key.Enter -> {
                    entries.getOrNull(cursor)?.let { sort ->
                        switchJob?.cancel()
                        vm.setSort(sort)
                    }
                    true
                }
                else -> false
            }
        },
    ) {
        entries.forEachIndexed { index, sort ->
            if (index > 0) Spacer(Modifier.width(6.dp))
            CompactSortChip(
                text = sort.label,
                selected = state.filter.sort == sort,
                focused = index == cursor,
                onClick = {
                    switchJob?.cancel()
                    cursor = index
                    vm.setSort(sort)
                },
                focusRequester = if (index == cursor) firstRequester else null,
                onLeftBoundary = if (index == 0) onLeftBoundary else null,
                onFocused = { if (it) cursor = index },
            )
        }
    }
}

/**
 * 紧凑排序项：30dp 高、13sp，常态是无边纯文字（不制造一排"按钮"噪音），
 * 选中态用薄荷浅底，遥控器聚焦时薄荷描边 + 轻微放大，焦点信号仍然明确。
 */
@Composable
private fun CompactSortChip(
    text: String,
    selected: Boolean,
    /** 自持游标是否停在这一枚（左右移动即跟随，不依赖系统焦点）。 */
    focused: Boolean,
    onClick: () -> Unit,
    focusRequester: FocusRequester? = null,
    onLeftBoundary: (() -> Unit)? = null,
    onFocused: (Boolean) -> Unit = {},
) {
    val active = focused || selected
    val shape = RoundedCornerShape(8.dp)
    val background by animateColorAsState(
        targetValue = when {
            focused -> WeftColors.Accent.copy(alpha = 0.22f)
            selected -> WeftColors.Accent.copy(alpha = 0.14f)
            else -> Color.Transparent
        },
        animationSpec = WeftMotion.enter(),
        label = "sortChipBg",
    )
    val contentColor by animateColorAsState(
        targetValue = if (active) WeftColors.Accent else WeftColors.TextSecondary,
        animationSpec = WeftMotion.enter(),
        label = "sortChipFg",
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            focused -> WeftColors.Accent
            selected -> WeftColors.Accent.copy(alpha = 0.55f)
            else -> Color.Transparent
        },
        animationSpec = WeftMotion.enter(),
        label = "sortChipBorder",
    )
    FocusableSurface(
        onClick = onClick,
        modifier = Modifier
            .height(30.dp)
            .then(
                if (onLeftBoundary != null) {
                    Modifier.onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionLeft) {
                            onLeftBoundary()
                            true
                        } else {
                            false
                        }
                    }
                } else {
                    Modifier
                },
            ),
        shape = shape,
        focusScale = 1.05f,
        glow = false,
        chrome = false,
        focusRequester = focusRequester,
        forceFocused = focused || selected,
        focusBorderColor = WeftColors.Accent,
        onFocused = onFocused,
    ) {
        Row(
            modifier = Modifier
                .background(background, shape)
                .border(1.dp, borderColor, shape)
                .padding(horizontal = 12.dp)
                .height(30.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = text,
                style = WeftType.Label.copy(
                    fontSize = 13.sp,
                    fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                ),
                color = contentColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

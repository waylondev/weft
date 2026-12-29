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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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

/**
 * 排序分段：和搜索框放在同一行右侧，只在当前源支持服务端排序（如哔哩哔哩）且已搜过后出现。
 *
 * 排序是低频次级操作，不单独占一行、也不做 48dp 大胶囊：30dp 高、13sp 的轻文字，
 * 常态透明，选中浮薄荷浅底，遥控器聚焦时薄荷描边 + 轻微放大。
 *
 * 焦点：整组的 ↑ 回搜索框，↓ 进结果墙 / 空错态主动作；首项按 ← 也回搜索框，
 * 其余左右在排序项之间移动。
 */
@Composable
internal fun SortSegmented(
    state: SearchViewModel.UiState,
    vm: SearchViewModel,
    /** 第一枚（综合）：搜索框 → 右键落到这里。 */
    firstRequester: FocusRequester,
    onUp: () -> Unit,
    onDown: () -> Unit,
    onLeftBoundary: () -> Unit,
) {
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
                else -> false
            }
        },
    ) {
        SearchSort.entries.forEachIndexed { index, sort ->
            if (index > 0) Spacer(Modifier.width(6.dp))
            CompactSortChip(
                text = sort.label,
                selected = state.filter.sort == sort,
                onClick = { vm.setSort(sort) },
                focusRequester = if (index == 0) firstRequester else null,
                onLeftBoundary = if (index == 0) onLeftBoundary else null,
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
    onClick: () -> Unit,
    focusRequester: FocusRequester? = null,
    onLeftBoundary: (() -> Unit)? = null,
) {
    var focused by remember { mutableStateOf(false) }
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
        forceFocused = selected,
        focusBorderColor = WeftColors.Accent,
        onFocused = { focused = it },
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


package dev.waylon.weft.ui.tv

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import dev.waylon.weft.core.model.PagedState
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftType

/**
 * 列表 / 横条「加载更多」的统一尾部状态（首页内容墙、搜索结果等共用）。
 *
 * - [PagedState.Loading]：小转圈 + 文案；
 * - [PagedState.Error]：加载失败重试。默认是可被遥控器聚焦的按钮；
 *   [errorFocusable] = false 时渲染为**不可聚焦**的触摸文本（搜索墙尾的刻意选择：
 *   焦点始终留在卡片上，TV 滚到底由 `loadMoreNearEnd` 自动重试，不把焦点抢到底部）；
 * - [PagedState.End]：可选的「已经到底了」淡字（首页另有浮动胶囊，可传 null 不重复渲染）；
 * - [PagedState.Idle]：什么都不画。
 *
 * 触底检测仍用 [loadMoreNearEnd]；这里只负责尾部展示，分页数据合并 / 去重 / 游标由各页状态机负责。
 */
@Composable
fun PagedFooter(
    state: PagedState,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    endText: String? = null,
    errorFocusable: Boolean = true,
) {
    when (state) {
        PagedState.Idle -> Unit

        PagedState.Loading -> Row(
            modifier = modifier
                .fillMaxWidth()
                .padding(vertical = 14.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(
                color = WeftColors.Accent,
                strokeWidth = 2.dp,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = "正在加载更多…",
                style = WeftType.Body,
                color = WeftColors.TextSecondary,
            )
        }

        is PagedState.Error -> if (errorFocusable) {
            Box(
                modifier = modifier
                    .fillMaxWidth()
                    .padding(vertical = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                WeftButton(
                    text = "加载失败，点此重试",
                    icon = Icons.Rounded.Refresh,
                    onClick = onRetry,
                    tone = ButtonTone.Ghost,
                    focusRequester = focusRequester,
                )
            }
        } else {
            // 不挂 focusable 节点、不进遥控器焦点链：只响应触摸重试；TV 端靠触底自动重试。
            Box(
                modifier = modifier
                    .fillMaxWidth()
                    .padding(vertical = 14.dp)
                    .pointerInput(Unit) { detectTapGestures { onRetry() } },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "加载失败，点此重试",
                    style = WeftType.Mono,
                    color = WeftColors.Accent,
                )
            }
        }

        PagedState.End -> if (endText != null) {
            Box(
                modifier = modifier
                    .fillMaxWidth()
                    .padding(vertical = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(text = endText, style = WeftType.Mono, color = WeftColors.TextDisabled)
            }
        }
    }
}

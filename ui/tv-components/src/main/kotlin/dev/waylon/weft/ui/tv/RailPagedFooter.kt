package dev.waylon.weft.ui.tv

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.waylon.weft.core.model.PagedState
import dev.waylon.weft.ui.tokens.WeftColors

/**
 * 横向内容行（相关推荐、继续观看等）触底加载的尾部状态，与纵向列表的 [PagedFooter] 共用同一套
 * [PagedState] 语义与视觉：加载中转圈；失败给可被遥控器聚焦的「重试」；[PagedState.Idle] /
 * [PagedState.End] 不占位（横条到底不摆"已经到底了"，避免挤占卡片）。
 *
 * 宽高与是否对齐卡片由调用方通过 [modifier] 决定，组件不绑定具体卡片尺寸，
 * 因此任何横向行都能复用，新增视频源也不需要改这里（AGENTS.md §4.1 公共交互内核）。
 */
@Composable
fun RailPagedFooter(
    state: PagedState,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (state) {
        PagedState.Loading -> Box(modifier, contentAlignment = Alignment.Center) {
            CircularProgressIndicator(
                color = WeftColors.Accent,
                strokeWidth = 2.dp,
                modifier = Modifier.size(20.dp),
            )
        }

        is PagedState.Error -> Box(modifier, contentAlignment = Alignment.Center) {
            WeftButton(
                text = "重试",
                icon = Icons.Rounded.Refresh,
                onClick = onRetry,
                tone = ButtonTone.Ghost,
            )
        }

        PagedState.Idle, PagedState.End -> Unit
    }
}

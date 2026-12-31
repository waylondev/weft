package dev.waylon.weft.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.ButtonTone
import dev.waylon.weft.ui.tv.WeftButton

/**
 * 源级健康弱提示。
 *
 * 只在「墙上已经有内容、只是某个源这轮没给数据」时出现：不盖内容、不抢整页错误态，
 * 用一行交代"谁没来"并给一个重试。整页都空时由 [dev.waylon.weft.ui.tv.ErrorPane] 唯一承接，
 * 不再叠加本条，避免同一轮失败出现两个重试入口（见 [shouldShowSourceHealthBar]）。
 */
@Composable
internal fun SourceHealthBar(
    names: List<String>,
    onRetry: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(6.dp)
                .background(WeftColors.Amber, CircleShape),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = "${names.joinToString("、")} 暂时没有响应，墙上的内容可正常观看",
            style = WeftType.Label,
            color = WeftColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Spacer(Modifier.width(14.dp))
        WeftButton(
            text = "重试",
            onClick = onRetry,
            tone = ButtonTone.Ghost,
        )
    }
}

/**
 * 内容墙尾部的分页状态：加载中给小转圈，失败给可聚焦的重试按钮。
 *
 * 替代过去不可聚焦的裸 Text「加载失败，点此重试」，遥控器能明确把焦点落到按钮上，
 * 也和首页/搜索的主加载、错误组件保持同一套视觉语言。
 */
@Composable
internal fun LoadMoreFooter(
    loading: Boolean,
    failed: Boolean,
    onRetry: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        when {
            loading -> Row(verticalAlignment = Alignment.CenterVertically) {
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

            failed -> WeftButton(
                text = "加载失败，点此重试",
                icon = Icons.Rounded.Refresh,
                onClick = onRetry,
                tone = ButtonTone.Ghost,
            )
        }
    }
}

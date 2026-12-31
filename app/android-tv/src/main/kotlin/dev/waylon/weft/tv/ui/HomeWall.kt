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
 * 用一行交代"谁没来"并给一个重试。整页都空 / 失败时由公共
 * [dev.waylon.weft.ui.tv.StateHost] 唯一承接，不再叠加本条，避免同一轮失败出现两个重试入口。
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

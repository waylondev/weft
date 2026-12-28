package dev.waylon.weft.ui.tv

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType

/**
 * 长文本块：默认压到 [collapsedLines] 行，被压住时在末尾补一句提示。
 *
 * 为什么不是"直接不截断"：评论正文和视频简介都可能是整段长文，铺开会把下面的
 * 评论、选集、相关推荐挤出屏幕——版面先乱了，读得到也没意义。折中是折叠 + 可展开：
 * 高度可预期，内容也不丢。
 *
 * 两种用法，差别只在"谁接住确认键"：
 * - 传 [onToggle]：这一块自己成为一个焦点位，且**只在自己真被截断时**才抢焦点。
 *   短简介不该多出一个按下去没反应的空框，也不该多占一次方向键。
 * - 不传：只做折叠/展开的渲染，点击由外层负责（评论区就是一整张卡可聚焦）。
 */
@Composable
fun ExpandableText(
    text: String,
    expanded: Boolean,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    collapsedLines: Int = 4,
    onToggle: (() -> Unit)? = null,
    hintCollapsed: String = "确认键看全文",
    hintExpanded: String = "确认键收起",
) {
    // 只在"真的溢出过"时置真，展开后不再翻回 false：否则一展开提示语就消失，
    // 用户再也看不到"确认键收起"。短文本第一次测量就不会置真，也就永远不出提示。
    var truncated by remember(text) { mutableStateOf(false) }
    val interactive = onToggle != null && (truncated || expanded)

    val body: @Composable () -> Unit = {
        Column {
            Text(
                text = text,
                style = style,
                color = color,
                maxLines = if (expanded) Int.MAX_VALUE else collapsedLines,
                overflow = TextOverflow.Ellipsis,
                onTextLayout = { if (it.hasVisualOverflow) truncated = true },
            )
            if (truncated && onToggle != null) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = if (expanded) hintExpanded else hintCollapsed,
                    style = WeftType.Label,
                    color = WeftColors.Accent,
                )
            }
        }
    }

    if (interactive) {
        FocusableSurface(
            onClick = onToggle!!,
            modifier = modifier,
            shape = RoundedCornerShape(WeftDimen.RadiusCard),
        ) {
            Box(Modifier.padding(vertical = 4.dp)) { body() }
        }
    } else {
        Box(modifier) { body() }
    }
}

package dev.waylon.weft.ui.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftType

enum class ButtonTone { Primary, Ghost }

@Composable
fun WeftButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    tone: ButtonTone = ButtonTone.Primary,
    focusRequester: FocusRequester? = null,
) {
    val shape = RoundedCornerShape(50)
    FocusableSurface(
        onClick = onClick,
        modifier = modifier.height(52.dp),
        shape = shape,
        focusScale = 1.04f,
        glow = false,
        focusRequester = focusRequester,
        focusBorderColor = if (tone == ButtonTone.Primary) Color.White else WeftColors.Accent,
    ) {
        Row(
            modifier = Modifier
                .background(
                    if (tone == ButtonTone.Primary) WeftColors.Accent else Color.White.copy(alpha = 0.10f),
                )
                .padding(horizontal = 26.dp)
                .height(52.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            icon?.let {
                Icon(
                    imageVector = it,
                    contentDescription = null,
                    tint = if (tone == ButtonTone.Primary) WeftColors.Void else WeftColors.TextPrimary,
                    modifier = Modifier.size(20.dp),
                )
            }
            // TV 按钮永远单行：一旦换行（如「返回」拆成两行）整行高度会塌，很难看
            Text(
                text = text,
                style = WeftType.Label.copy(fontSize = 16.sp),
                color = if (tone == ButtonTone.Primary) WeftColors.Void else WeftColors.TextPrimary,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
fun MetaChip(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .border(1.dp, WeftColors.Outline, RoundedCornerShape(6.dp))
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(text = text, style = WeftType.Mono, color = WeftColors.TextSecondary)
    }
}

/**
 * 关键词胶囊：搜索页的热搜词、最近搜索都用它。
 *
 * 独立于 [WeftButton] 的原因：胶囊是「一堆同级候选」，需要更小的体积、
 * 更轻的底色，而且必须允许横向滚动时保持视觉连续；WeftButton 是「唯一的下一步」，
 * 语义完全不同，混用一个组件迟早要加一堆 condition。
 */
@Composable
fun KeywordChip(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    focusRequester: FocusRequester? = null,
    /** 选中态由应用自己的筛选状态驱动，不依赖系统焦点（遥控器上焦点只有一个）。 */
    forceFocused: Boolean = false,
) {
    val shape = RoundedCornerShape(24.dp)
    FocusableSurface(
        onClick = onClick,
        modifier = modifier.height(48.dp),
        shape = shape,
        focusScale = 1.06f,
        glow = false,
        focusRequester = focusRequester,
        focusBorderColor = WeftColors.Accent,
        forceFocused = forceFocused,
    ) {
        Row(
            modifier = Modifier
                .background(if (forceFocused) WeftColors.AccentDeep else WeftColors.SurfaceHigh, shape)
                .border(
                    width = 1.dp,
                    color = if (forceFocused) WeftColors.Accent else WeftColors.OutlineSoft.copy(alpha = 0.22f),
                    shape = shape,
                )
                .padding(horizontal = 22.dp)
                .height(48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            icon?.let {
                Icon(
                    imageVector = it,
                    contentDescription = null,
                    tint = WeftColors.TextSecondary,
                    modifier = Modifier.size(17.dp),
                )
            }
            Text(
                text = text,
                style = WeftType.Label.copy(fontSize = 16.sp),
                color = WeftColors.TextPrimary,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

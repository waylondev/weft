package dev.waylon.weft.ui.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftType

/**
 * 播放缓冲 / 轻量等待的统一胶囊：转圈 + 明确文案。
 *
 * 与全屏 [LoadingPane] 使用同一套强调色与转圈语言，但只占画面一角、不挡内容：
 * 首帧之前用居中的 [LoadingPane]，首帧之后（拖进度、慢源续流）用本组件，
 * 避免「一个小点一直闪、用户不知道是在加载还是卡死」。
 *
 * 全源播放共用，Provider 与具体视频源不参与渲染；需要更久等待提示时由调用方换文案。
 */
@Composable
fun BufferingIndicator(
    modifier: Modifier = Modifier,
    label: String = "缓冲中…",
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(WeftColors.SurfaceGlass)
            .border(1.dp, WeftColors.OutlineSoft, RoundedCornerShape(50))
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CircularProgressIndicator(
            color = WeftColors.Accent,
            strokeWidth = 2.dp,
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = label,
            style = WeftType.Label,
            color = WeftColors.TextPrimary,
        )
    }
}

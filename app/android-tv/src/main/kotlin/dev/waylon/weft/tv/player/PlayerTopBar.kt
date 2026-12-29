package dev.waylon.weft.tv.player

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.GlassPanel

@Composable
internal fun TopBar(
    title: String,
    qualityLabel: String,
    isLive: Boolean,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            // 播放页不设屏幕内返回钮（统一用遥控器/系统 BACK，控制条末格另有「退出」），
            // 左右边距对称，不再为已删除的返回胶囊预留 92dp 空位。
            .background(
                Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = 0.55f),
                    1f to Color.Transparent,
                ),
            )
            .padding(start = 48.dp, end = 48.dp, top = 26.dp, bottom = 34.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
// 标题承载在一枚玻璃胶囊里，画面再亮也不会糊字
        GlassPanel(shape = RoundedCornerShape(50), tint = Color(0x99080A0E)) {
            Row(
                modifier = Modifier.padding(horizontal = 22.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // 标题为空时不画那根分隔线：只剩「| 720p」比什么都不显示更难看
                if (title.isNotBlank()) {
                    Text(
                        text = title,
                        style = WeftType.Title.copy(fontSize = 20.sp),
                        color = WeftColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        // 上限按"十来个汉字"给：以前 720dp 在手机横屏上等于没限制，
                        // 长标题会一路顶到画面正中间，把清晰度那枚小标签挤出胶囊。
                        modifier = Modifier.widthIn(max = 380.dp),
                    )
                    Box(
                        Modifier
                            .width(1.dp)
                            .height(16.dp)
                            .background(Color.White.copy(alpha = 0.16f)),
                    )
                }
                Text(
                    text = qualityLabel,
                    style = WeftType.Mono.copy(fontSize = 12.sp, letterSpacing = 0.8.sp),
                    color = WeftColors.Accent,
                )
                if (isLive) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(
                            Modifier
                                .size(5.dp)
                                .clip(RoundedCornerShape(50))
                                .background(WeftColors.Danger),
                        )
                        Text(
                            text = "LIVE",
                            style = WeftType.Mono.copy(fontSize = 11.sp, letterSpacing = 1.2.sp),
                            color = WeftColors.Danger,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.weight(1f))
    }
}

/** 首帧之后的缓冲提示：一枚小胶囊，不遮挡画面中心。 */
@Composable
internal fun BufferingPill(modifier: Modifier = Modifier) {
    val pulse = rememberInfiniteTransition(label = "buffering")
    val dotAlpha by pulse.animateFloat(
        initialValue = 0.30f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(680), RepeatMode.Reverse),
        label = "bufferingDot",
    )
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(Color(0xCC0B0E13))
            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(50))
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Box(
            Modifier
                .size(6.dp)
                .clip(RoundedCornerShape(50))
                .background(WeftColors.Accent.copy(alpha = dotAlpha)),
        )
        Text(
            text = "缓冲中",
            style = WeftType.Mono.copy(fontSize = 12.sp, letterSpacing = 1.2.sp),
            color = Color.White.copy(alpha = 0.72f),
        )
    }
}

// 播放页的覆盖层：中央 HUD、播完/直播结束的落点、弹幕层。
// 它们都只是"画"，不碰播放器；状态在 PlayerScreen 里，动作由回调带回去。
package dev.waylon.weft.tv.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.waylon.weft.core.model.DanmakuComment
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.ButtonTone
import dev.waylon.weft.ui.tv.WeftButton

/**
 * 中央提示胶囊：快进/快退、调亮度/音量、换视频、跳到高能处都走这一个。
 *
 * @param headline 左侧大字（`+15 秒` / `68%` / 片名 / `高能 · 00:57`）
 * @param detail 右侧小字（时间码 / `音量` / `下一个`）
 * @param delta 只用来决定左侧那枚小圆点是青还是紫（加 / 减）
 */
@Composable
internal fun PlayerHud(
    headline: String,
    detail: String,
    delta: Int,
    visible: Boolean,
    modifier: Modifier = Modifier,
) {
    val hudAlpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(160),
        label = "hudAlpha",
    )
    val hudScale by animateFloatAsState(
        targetValue = if (visible) 1f else 0.93f,
        animationSpec = tween(180),
        label = "hudScale",
    )
    if (hudAlpha > 0.01f) {
        Box(
            modifier = modifier.graphicsLayer {
                alpha = hudAlpha
                scaleX = hudScale
                scaleY = hudScale
            },
        ) {
            Row(
                modifier = Modifier
                    .shadow(18.dp, RoundedCornerShape(50))
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xF0111419))
                    .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(50))
                    .padding(start = 30.dp, end = 26.dp, top = 15.dp, bottom = 15.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Box(
                    Modifier
                        .size(6.dp)
                        .clip(RoundedCornerShape(50))
                        .background(if (delta >= 0) WeftColors.Accent else WeftColors.Violet),
                )
                Text(
                    text = headline,
                    style = WeftType.Title.copy(fontSize = 26.sp, letterSpacing = 0.sp),
                    color = WeftColors.TextPrimary,
                )
                Box(
                    Modifier
                        .width(1.dp)
                        .height(18.dp)
                        .background(Color.White.copy(alpha = 0.16f)),
                )
                Text(
                    text = detail,
                    style = WeftType.Mono.copy(fontSize = 16.sp),
                    color = WeftColors.TextSecondary,
                )
            }
        }
    }
}

/**
 * 播完且没有可接的下一条时的落点。黑屏停住是最糟的观感——用户不知道是卡死还是结束了。
 *
 * @param isLive 直播没有"播完"，走到这里只有一种可能：主播下播了，所以文案与动作都不同。
 */
@Composable
internal fun EndedOverlay(
    isLive: Boolean,
    onReplay: () -> Unit,
    onExit: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.78f)),
    ) {
        Column(
            modifier = Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Text(
                text = if (isLive) "直播已结束" else "播放结束",
                color = WeftColors.TextPrimary,
                fontSize = 26.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                WeftButton(
                    text = if (isLive) "重新连接" else "重新播放",
                    icon = Icons.Rounded.Refresh,
                    onClick = onReplay,
                    tone = ButtonTone.Primary,
                )
                WeftButton(
                    text = "返回",
                    icon = Icons.AutoMirrored.Rounded.ArrowBack,
                    onClick = onExit,
                    tone = ButtonTone.Ghost,
                )
            }
        }
    }
}

/**
 * 弹幕叠在画面之上、控制层之下：开控制条时它不该被挡住，也不该挡住按钮。
 *
 * 还要限制在**画面**里：手机是 19.5:9、片源多是 16:9，左右各有黑边，
 * 弹幕跑到黑边上会显得像是渲染越界（实际观感很差）。
 *
 * @param fit 只有「适应」模式需要内缩；拉伸/裁切已经铺满，内缩就是白留。
 */
@Composable
internal fun DanmakuOverlay(
    comments: List<DanmakuComment>,
    positionProvider: () -> Long,
    fontScale: Float,
    opacity: Float,
    areaRatio: Float,
    videoWidth: Int,
    videoHeight: Int,
    fit: Boolean,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val containerW = constraints.maxWidth.toFloat()
        val containerH = constraints.maxHeight.toFloat()
        val (sideInsetPx, verticalInsetPx) = displayInsets(
            containerW = containerW,
            containerH = containerH,
            videoW = videoWidth,
            videoH = videoHeight,
            fit = fit,
        )
        DanmakuLayer(
            comments = comments,
            positionProvider = positionProvider,
            fontScale = fontScale,
            opacity = opacity,
            areaRatio = areaRatio,
            // 用显式内缩而不是 Modifier.padding：绘制范围由这一层自己裁，
            // 不依赖外部布局是否按预期收缩
            sideInsetPx = sideInsetPx,
            // 弹幕别顶到最上面那一条：控制条一出来，标题和"720p"就压在第一行弹幕上，
            // 两边都看不清。留一成高度的固定天头，控制条进出也不会让弹幕跳一下。
            topInsetPx = verticalInsetPx + containerH * 0.11f,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

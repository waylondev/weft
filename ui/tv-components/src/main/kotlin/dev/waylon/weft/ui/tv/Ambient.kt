package dev.waylon.weft.ui.tv

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import dev.waylon.weft.ui.tokens.WeftColors

/**
 * 环境光背景：三团极光色以不同周期缓慢漂移，叠在纯黑之上。
 * 周期刻意拉到 40s+，目的是「静止时感觉不到动，切页面后才发现背景有生命」。
 */
@Composable
fun AmbientBackdrop(
    modifier: Modifier = Modifier,
    intensity: Float = 1f,
    content: @Composable BoxScope.() -> Unit = {},
) {
    val transition = rememberInfiniteTransition(label = "ambient")
    val drift by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(52_000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "drift",
    )
    val breathe by transition.animateFloat(
        initialValue = 0.82f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(9_000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "breathe",
    )

    Box(modifier = modifier.background(WeftColors.Void)) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val k = intensity * breathe

            // 顶部偏左：薄荷绿，最亮的一团
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        WeftColors.AccentDeep.copy(alpha = 0.42f * k),
                        Color.Transparent,
                    ),
                    center = Offset(w * (0.18f + 0.10f * drift), h * (0.02f + 0.06f * drift)),
                    radius = w * 0.62f,
                ),
            )
            // 右侧：靛蓝，负责冷暖对撞
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        WeftColors.Violet.copy(alpha = 0.24f * k),
                        Color.Transparent,
                    ),
                    center = Offset(w * (0.92f - 0.08f * drift), h * (0.30f + 0.10f * drift)),
                    radius = w * 0.55f,
                ),
            )
            // 底部：暖玫瑰，压住画面下沿，避免上亮下死
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF4A1F33).copy(alpha = 0.30f * k),
                        Color.Transparent,
                    ),
                    center = Offset(w * (0.55f + 0.12f * drift), h * 1.02f),
                    radius = w * 0.7f,
                ),
            )
            // 四角压暗，把注意力收回中心
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(Color.Transparent, WeftColors.Void.copy(alpha = 0.75f)),
                    center = Offset(w / 2f, h / 2f),
                    radius = w * 0.78f,
                ),
            )
        }
        content()
    }
}

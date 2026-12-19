package dev.waylon.weft.ui.tv

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer

/**
 * 横向列表右缘渐隐。
 *
 * 电视上的横向卡片行永远"切一半"——如果直接硬切，屏幕右边缘会出现一道笔直的断口，
 * 看起来像布局没算完。让它顺势虚化进背景，观感上就是"这边还有，可以继续按右键"。
 * 用 DstIn 擦除而不是盖一层底色：页面背景本身是渐变，盖色块一定会露馅。
 */
fun Modifier.edgeFadeRight(fadeStart: Float = 0.90f): Modifier =
    this.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            drawRect(
                brush = Brush.horizontalGradient(
                    0f to Color.White,
                    fadeStart.coerceIn(0.5f, 0.99f) to Color.White,
                    1f to Color.Transparent,
                ),
                blendMode = BlendMode.DstIn,
            )
        }

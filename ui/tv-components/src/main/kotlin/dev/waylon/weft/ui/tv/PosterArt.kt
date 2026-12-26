package dev.waylon.weft.ui.tv

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import dev.waylon.weft.ui.tokens.WeftColors

/**
 * 封面。没有图时不放占位灰块，而是按标题哈希生成一张「字体海报」：
 * 同一内容永远同一配色，视觉上像设计过的封面，而不是加载失败。
 *
 * 字体海报常驻底层、网络图叠在上面淡入：
 * 之前是「有 url 就只画 AsyncImage」，一旦这张图下载失败（B 站图床对部分 UA/Referer
 * 会 403）或首屏还没解码完，整块区域就是纯黑——首页 Hero 上表现为右侧一大片空洞。
 * 现在最差情况也只是先看到设计过的底图，图到了再盖上去。
 */
@Composable
fun PosterArt(
    title: String,
    imageUrl: String?,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        TypographicArt(title = title, modifier = Modifier.fillMaxSize())
        if (!imageUrl.isNullOrBlank()) {
            var landed by remember(imageUrl) { mutableStateOf(false) }
            val fade by animateFloatAsState(
                targetValue = if (landed) 1f else 0f,
                animationSpec = tween(320),
                label = "posterFade",
            )
            AsyncImage(
                model = imageUrl,
                contentDescription = title,
                contentScale = ContentScale.Crop,
                onSuccess = { landed = true },
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = fade },
            )
        }
    }
}

@Composable
private fun TypographicArt(title: String, modifier: Modifier = Modifier) {
    val (top, bottom) = paletteFor(title)
    val initial = title.trim().take(1).ifBlank { "W" }

    BoxWithConstraints(modifier = modifier) {
        // 字号跟着卡片宽度走：写死 168sp 在 190dp 的竖版海报上会顶出边界、
        // 只露出半个字，看起来像图裂了；宽卡（330dp）上又小得没气势。
        val glyphSize = (maxWidth.value * 0.62f).coerceIn(56f, 260f).sp
        Canvas(Modifier.fillMaxSize()) {
            // 1. 双色底
            drawRect(
                brush = Brush.linearGradient(
                    colors = listOf(top, bottom),
                    start = Offset.Zero,
                    end = Offset(size.width, size.height),
                ),
            )
            // 2. 斜向织纹：呼应 weft（纬线）的斜纹布质感
            rotate(degrees = -20f, pivot = Offset(size.width / 2f, size.height / 2f)) {
                val bandWidth = size.width * 0.09f
                val gap = bandWidth * 1.35f
                var x = -size.width
                var i = 0
                while (x < size.width * 2f) {
                    drawRect(
                        color = Color.White.copy(alpha = if (i % 2 == 0) 0.045f else 0.018f),
                        topLeft = Offset(x, -size.height),
                        size = Size(bandWidth, size.height * 3f),
                    )
                    x += gap
                    i++
                }
            }
            // 3. 主光斑，制造纵深
            val glowCenter = Offset(size.width * 0.78f, size.height * 0.16f)
            val glowRadius = size.maxDimension * 0.8f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color.White.copy(alpha = 0.18f), Color.Transparent),
                    center = glowCenter,
                    radius = glowRadius,
                ),
                radius = glowRadius,
                center = glowCenter,
            )
            // 4. 底部压暗，保证叠加文字可读
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.5f)),
                    startY = size.height * 0.4f,
                ),
            )
        }

        // 首字压在右下、只露一半——像排版过的书籍封面留白，
        // 而不是「一个巨大的淡字糊在角上」。
        Text(
            text = initial,
            color = Color.White.copy(alpha = 0.10f),
            fontSize = glyphSize,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-8).sp,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                // 不能写负 padding：Compose 直接抛 IllegalArgumentException（0.51.0 就闪退在这）。
                // 让字露出一半，用 offset 往画面外推。
                .offset(x = 10.dp, y = (glyphSize.value * 0.26f).dp),
        )
        // 一道细高光，收住画面，避免整块纯色显得像占位图
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 22.dp, top = 150.dp)
                .width(46.dp)
                .height(2.dp)
                .background(Color.White.copy(alpha = 0.35f)),
        )
        // 角标：告诉人「这是没拿到封面」，而不是加载出错
        Text(
            text = "WEFT",
            color = Color.White.copy(alpha = 0.22f),
            fontSize = 8.sp,
            letterSpacing = 2.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.align(Alignment.TopStart).padding(start = 14.dp, top = 12.dp),
        )
    }
}

internal fun paletteFor(seed: String): Pair<Color, Color> {
    val palette = WeftColors.PosterPalette
    val index = ((seed.hashCode() % palette.size) + palette.size) % palette.size
    return palette[index]
}

/** 底部渐变遮罩，保证任何封面上的文字都可读。 */
internal fun bottomScrim(alphaTop: Float = 0f, alphaBottom: Float = 0.92f): Brush =
    Brush.verticalGradient(
        colors = listOf(
            Color.Transparent.copy(alpha = alphaTop),
            Color.Black.copy(alpha = alphaBottom),
        ),
        startY = 0f,
    )

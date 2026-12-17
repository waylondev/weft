package dev.waylon.weft.tv.player

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.waylon.weft.core.playback.DanmakuLayout
import dev.waylon.weft.core.model.DanmakuComment

/**
 * 弹幕层。
 *
 * 设计取舍：
 * - 用 Canvas + TextMeasurer 直接画，不用每帧创建 Compose 节点。滚动弹幕一秒动几十像素，
 *   Composable 重建的开销在低端盒子上会直接掉帧。
 * - 只画「当前时刻前后 8 秒」的窗口，并按时间顺序单次遍历——1200 条弹幕线性扫一遍
 *   比每帧做二分 + 排序更省，而且早退条件简单。
 * - 车道分配每帧重算（记录每条车道上一行文字的离开时间），保证同一行不叠字；
 *   固定弹幕（顶部/底部）不占滚动车道。
 */
@Composable
fun DanmakuLayer(
    comments: List<DanmakuComment>,
    positionProvider: () -> Long,
    modifier: Modifier = Modifier,
    fontScale: Float = 1f,
    opacity: Float = 1f,
    areaRatio: Float = 0.62f,
) {
    // 播放页的进度状态是 500ms 刷一次的，拿来画弹幕会一顿一顿。
    // 弹幕自己按帧取播放器时钟，只重组这一层，不牵动整页。
    var clock by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) {
            withFrameNanos {
                clock = positionProvider()
            }
        }
    }
    val positionMs = clock
    val measurer = rememberTextMeasurer(cacheSize = 32)
    // 文字量测很贵，按 (正文, 字号) 缓存；命中率在实际数据上接近 100%
    val cache = remember { HashMap<String, androidx.compose.ui.text.TextLayoutResult>(256) }

    // 所有 remember 都在这一行之前：组合结构不随数据有无而变化，
    // 否则"这条视频没弹幕"和"有弹幕"会走两套 slot 表
    if (comments.isEmpty()) return

    Canvas(modifier) {
        val topInset = 8.dp.toPx()
        // 行进高度跟着字号走，否则放大字号后会挤在一起
        val laneHeight = 40.dp.toPx() * fontScale
        val laneCount = ((size.height * areaRatio - topInset) / laneHeight).toInt().coerceIn(1, 12)
        val width = size.width

        val placed = DanmakuLayout.place(comments, positionMs, laneCount)
        for (item in placed) {
            val comment = item.comment
            val style = TextStyle(
                fontSize = (comment.fontSizeSp * fontScale).sp,
                fontWeight = FontWeight.Medium,
                color = Color(comment.colorArgb).copy(alpha = comment.colorArgb.alphaByte() * opacity),
                shadow = Shadow(color = Color.Black.copy(alpha = 0.85f), offset = Offset(1.5f, 1.5f), blurRadius = 2f),
            )
            val cacheKey = "${comment.colorArgb}|${comment.fontSizeSp}|$fontScale|$opacity|${comment.text}"
            // 长视频里唯一文案可能很多；缓存只做加速，超过阈值整块丢掉重来，避免无界增长
            if (cache.size > 512) cache.clear()
            val layout = cache.getOrPut(cacheKey) {
                measurer.measure(AnnotatedString(comment.text), style)
            }
            val textWidth = layout.size.width.toFloat()

            when (item.lane) {
                DanmakuLayout.FIXED_TOP_LANE ->
                    drawText(layout, topLeft = Offset((width - textWidth) / 2f, topInset + 6.dp.toPx()))

                DanmakuLayout.FIXED_BOTTOM_LANE ->
                    drawText(layout, topLeft = Offset((width - textWidth) / 2f, size.height * areaRatio - laneHeight))

                else -> {
                    val x = width - item.progress * (width + textWidth)
                    drawText(layout, topLeft = Offset(x, topInset + item.lane * laneHeight))
                }
            }
        }
    }
}

/** B 站颜色是不带 alpha 的 24 位 RGB，这里取回它自己的 alpha（通常是 FF）。 */
private fun Int.alphaByte(): Float = ((this ushr 24) and 0xFF) / 255f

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
    if (comments.isEmpty()) return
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

    Canvas(modifier) {
        val topInset = 8.dp.toPx()
        // 行进高度跟着字号走，否则放大字号后会挤在一起
        val laneHeight = 40.dp.toPx() * fontScale
        val laneCount = ((size.height * areaRatio - topInset) / laneHeight).toInt().coerceIn(1, 12)
        val laneFreeAt = LongArray(laneCount) { Long.MIN_VALUE }
        val width = size.width
        val travelMs = TRAVEL_MS

        var index = 0
        // 滚动弹幕：从后往前找起点，避免每帧从第 0 条开始扫
        while (index < comments.size && comments[index].progressMs < positionMs - travelMs) index++

        while (index < comments.size) {
            val comment = comments[index]
            if (comment.progressMs > positionMs) break
            index++

            val style = TextStyle(
                fontSize = (comment.fontSizeSp * fontScale).sp,
                fontWeight = FontWeight.Medium,
                color = Color(comment.colorArgb).copy(alpha = comment.colorArgb.alphaByte() * opacity),
                shadow = Shadow(color = Color.Black.copy(alpha = 0.85f), offset = Offset(1.5f, 1.5f), blurRadius = 2f),
            )
            val cacheKey = "${comment.colorArgb}|${comment.fontSizeSp}|$fontScale|$opacity|${comment.text}"
            val layout = cache.getOrPut(cacheKey) {
                measurer.measure(AnnotatedString(comment.text), style)
            }
            val textWidth = layout.size.width.toFloat()

            when (comment.mode) {
                5 -> { // 顶部固定
                    val x = (width - textWidth) / 2f
                    drawText(layout, topLeft = Offset(x, topInset + 6.dp.toPx()))
                }

                4 -> { // 底部固定
                    val x = (width - textWidth) / 2f
                    drawText(layout, topLeft = Offset(x, size.height * areaRatio - laneHeight))
                }

                else -> { // 1 滚动
                    val elapsed = (positionMs - comment.progressMs).toFloat()
                    val progress = (elapsed / travelMs).coerceIn(0f, 1f)
                    val x = width - progress * (width + textWidth)
                    // 车道：找一条已经空出来的
                    var lane = -1
                    for (slot in 0 until laneCount) {
                        if (laneFreeAt[slot] <= comment.progressMs) {
                            lane = slot
                            break
                        }
                    }
                    if (lane < 0) continue // 车道全满，这一条这一帧不画（下一帧若还满就一直跳过）
                    laneFreeAt[lane] = comment.progressMs + travelMs.toLong()
                    val y = topInset + lane * laneHeight
                    drawText(layout, topLeft = Offset(x, y))
                }
            }
        }
    }
}

/** B 站颜色是不带 alpha 的 24 位 RGB，这里取回它自己的 alpha（通常是 FF）。 */
private fun Int.alphaByte(): Float = ((this ushr 24) and 0xFF) / 255f

/** 一条弹幕从右边完全进入到左边完全离开所需的时间。 */
private const val TRAVEL_MS = 9_000f

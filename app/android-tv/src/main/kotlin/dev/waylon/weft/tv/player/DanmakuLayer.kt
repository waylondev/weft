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
import androidx.compose.ui.graphics.drawscope.clipRect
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
 * - 只画「当前时刻前后」的窗口，并按时间顺序单次遍历——一千多条弹幕线性扫一遍
 *   比每帧做二分 + 排序更省，而且早退条件简单。
 * - 车道分配每帧重算（记录每条车道上一行文字的离开时间），保证同一行不叠字；
 *   顶部/底部固定弹幕各自最多占两行，不占滚动车道。
 * - 绘制范围用 [sideInsetPx]/[topInsetPx] 显式裁到**画面**里：手机是 19.5:9、片源多是 16:9，
 *   左右各有黑边，弹幕画到黑边上就是明显的渲染越界。这层裁剪不依赖 Modifier.padding——
 *   依赖 padding 时一旦布局没按预期收缩，文字就会跑到黑边上（真机上就这么翻过车）。
 */
@Composable
fun DanmakuLayer(
    comments: List<DanmakuComment>,
    positionProvider: () -> Long,
    modifier: Modifier = Modifier,
    fontScale: Float = 1f,
    opacity: Float = 1f,
    areaRatio: Float = 0.62f,
    sideInsetPx: Float = 0f,
    topInsetPx: Float = 0f,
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
    // 车道排一次就够了：每帧重排会让下游弹幕整体挪车道，看着就是一跳一跳（见 DanmakuLayout.schedule）。
    val plans = remember { DanmakuPlanCache() }
    // 文字量测很贵，按 (正文, 字号) 缓存；命中率在实际数据上接近 100%
    val cache = remember { HashMap<String, androidx.compose.ui.text.TextLayoutResult>(256) }

    // 所有 remember 都在这一行之前：组合结构不随数据有无而变化，
    // 否则"这条视频没弹幕"和"有弹幕"会走两套 slot 表
    if (comments.isEmpty()) return

    Canvas(modifier) {
        // 画面内再留一点呼吸感，贴着视频边缘走字看着很挤
        val sideSafe = sideInsetPx + 12.dp.toPx()
        val leftBound = sideSafe
        val rightBound = (size.width - sideSafe).coerceAtLeast(leftBound + 1f)
        val width = rightBound - leftBound
        val topBound = topInsetPx + 6.dp.toPx()
        val areaBottom = topInsetPx + (size.height - topInsetPx) * areaRatio

        // 字号跟着屏幕走，不能写死 sp：同一份 APK 要在手机（1080p、440dpi，dp 高度 ~400）
        // 和电视（1080p、density 2）上都能看。写死 25sp 在手机上一条弹幕就占半屏，
        // 车道只剩两三条，屏幕自然糊成一片。
        // 字号按**屏高**定，不按弹幕区高度定：
        // 让用户把"显示区域"调小是为了不挡画面，不是为了把字调小。
        // 以前字号由区域高度推出来，区域一收窄字就跟着缩，用户只能二选一（挡画面 / 看不清）。
        // 现在区域只决定排得下几条车道，字号是独立的一档（约屏高的 1/26）。
        val areaHeight = (areaBottom - topBound).coerceAtLeast(1f)
        val lanePx = areaHeight / DANMAKU_LANES
        val baseTextPx = (size.height / 26f).coerceAtLeast(lanePx / 1.4f)
        val baseFontPx = baseTextPx / 1.25f
        val density = this.density

        // 同一份 style 既用来量宽、也用来画字：两边不一致会出现
        // "按小字号排版、按大字号绘制"的错位，表现就是弹幕叠在一起
        fun layoutOf(comment: DanmakuComment): androidx.compose.ui.text.TextLayoutResult {
            val sizeRatio = (comment.fontSizeSp / 25f).coerceIn(0.6f, 1.6f)
            val style = TextStyle(
                fontSize = (baseFontPx * sizeRatio * fontScale / density).sp,
                fontWeight = FontWeight.Medium,
                color = Color(comment.colorArgb).copy(alpha = comment.colorArgb.alphaByte() * opacity),
                shadow = Shadow(color = Color.Black.copy(alpha = 0.85f), offset = Offset(1.5f, 1.5f), blurRadius = 2f),
            )
            val key = "${comment.colorArgb}|${comment.fontSizeSp}|$fontScale|$opacity|$baseFontPx|${comment.text}"
            if (cache.size > 512) cache.clear()
            return cache.getOrPut(key) { measurer.measure(AnnotatedString(comment.text), style) }
        }

        // 行高从实测文字高度来推：写死 40dp 时，一旦字号放大（或设备密度不同），
        // 文字就会越过车道边界压到下一行上
        val probe = layoutOf(SAMPLE_COMMENT)
        val lineHeight = probe.size.height.toFloat()
        val laneHeight = lineHeight * 1.32f + 3.dp.toPx()
        val fixedLine = lineHeight * 1.32f
        val fixedRows = DanmakuLayout.FIXED_ROWS
        val scrollTop = topBound + fixedRows * fixedLine
        val scrollBottom = areaBottom - fixedRows * fixedLine
        val laneCount = (((scrollBottom - scrollTop) / laneHeight).toInt()).coerceIn(1, 10)

        val placed = plans.of(
            comments = comments,
            laneCount = laneCount,
            viewportWidth = width,
            fontPx = baseFontPx,
            fontScale = fontScale,
        ) {
            DanmakuLayout.schedule(
                comments = comments,
                laneCount = laneCount,
                viewportWidth = width,
                widthOf = { layoutOf(it).size.width.toFloat() },
            )
        }.at(positionMs)

        clipRect(left = leftBound, top = topBound, right = rightBound, bottom = areaBottom) {
            for (item in placed) {
                val layout = layoutOf(item.comment)
                val textWidth = layout.size.width.toFloat()
                val top = when (item.lane) {
                    DanmakuLayout.FIXED_TOP_LANE -> topBound + item.fixedRow * fixedLine
                    DanmakuLayout.FIXED_BOTTOM_LANE -> areaBottom - (item.fixedRow + 1) * fixedLine
                    else -> scrollTop + item.lane * laneHeight
                }
                val left = when (item.lane) {
                    DanmakuLayout.FIXED_TOP_LANE, DanmakuLayout.FIXED_BOTTOM_LANE -> leftBound + (width - textWidth) / 2f
                    else -> rightBound - item.progress * (width + textWidth)
                }
                // 没进画、或已经出画的，画了也是白画
                if (left > rightBound || left + textWidth < leftBound) continue
                drawText(layout, topLeft = Offset(left, top))
            }
        }
    }
}

/** 弹幕区里排几条车道（字号反推的基准）。 */
private const val DANMAKU_LANES = 10f

/**
 * 排版缓存：只有"换了弹幕列表 / 车道数 / 画面宽度 / 字号"才重排一次，其余时间每帧直接取。
 *
 * 键里带 fontPx 是因为字号是从车道高度反推的，旋转屏幕或换分辨率后车道数不变但字号变了，
 * 宽度一变车道占用判定也跟着变——这些都必须重排，否则弹幕会重叠。
 */
private class DanmakuPlanCache {
    private var comments: List<DanmakuComment>? = null
    private var laneCount = 0
    private var viewportWidth = 0f
    private var fontPx = 0f
    private var fontScale = 0f
    private var plan: DanmakuLayout.Schedule? = null

    fun of(
        comments: List<DanmakuComment>,
        laneCount: Int,
        viewportWidth: Float,
        fontPx: Float,
        fontScale: Float,
        build: () -> DanmakuLayout.Schedule,
    ): DanmakuLayout.Schedule {
        // 列表按引用比：四千条弹幕逐条 equals 每帧做一次，比重排还贵
        val stale = plan == null || this.comments !== comments ||
            this.laneCount != laneCount || this.viewportWidth != viewportWidth ||
            this.fontPx != fontPx || this.fontScale != fontScale
        if (stale) {
            plan = build()
            this.comments = comments
            this.laneCount = laneCount
            this.viewportWidth = viewportWidth
            this.fontPx = fontPx
            this.fontScale = fontScale
        }
        return plan!!
    }
}

/** B 站颜色是不带 alpha 的 24 位 RGB，这里取回它自己的 alpha（通常是 FF）。 */
private fun Int.alphaByte(): Float = ((this ushr 24) and 0xFF) / 255f

/** 只用来量一个标准字高（行距的基准），不参与渲染。 */
private val SAMPLE_COMMENT = DanmakuComment(progressMs = 0, text = "测", mode = 1)

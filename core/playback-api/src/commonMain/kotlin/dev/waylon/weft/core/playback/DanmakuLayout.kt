package dev.waylon.weft.core.playback

import dev.waylon.weft.core.model.DanmakuComment

/**
 * 一条被排好位置的弹幕：落在第几车道、滚动进度（0 = 刚进右边缘，1 = 完全离开左边缘）。
 *
 * 固定弹幕（顶部/底部）的 [lane] 是 [DanmakuLayout.FIXED_TOP_LANE] /
 * [DanmakuLayout.FIXED_BOTTOM_LANE]，具体第几行在 [fixedRow] 里。
 */
data class PlacedDanmaku(
    val comment: DanmakuComment,
    val lane: Int,
    val progress: Float,
    val fixedRow: Int = 0,
)

/**
 * 弹幕排版。
 *
 * 从渲染层里抽出来的原因很实在：车道分配、时间窗、固定弹幕这三件事全是纯计算，
 * 但一旦和 Canvas 绑在一起，就只能靠眼睛看屏幕验证。
 *
 * 规则：
 * - 只处理出现时间在 [positionMs] 之前、且不早于 [TRAVEL_MS] 的弹幕；
 * - 滚动弹幕按"车道上一行何时离开"贪心分配，同一车道不叠字；满了就不画（宁可少一条，不要糊一屏）；
 * - 顶部/底部固定弹幕不占滚动车道，而是各自最多占 [FIXED_ROWS] 行、每行占用 [FIXED_HOLD_MS]；
 *   行数满了同样丢弃——之前所有固定弹幕都画在同一行，屏幕顶部就糊成一团彩色叠字。
 */
object DanmakuLayout {

    const val TRAVEL_MS = 9_000L

    /** 固定弹幕在屏时间：B 站也是 4~5 秒，超过就该让位给下一条。 */
    const val FIXED_HOLD_MS = 4_000L

    /** 顶部/底部固定弹幕各占几行。 */
    const val FIXED_ROWS = 2

    /** 同一车道里上一条的右边缘与入场点之间留出的空隙（像素，只在几何模式下生效）。 */
    const val LANE_GAP = 24f

    const val FIXED_TOP_LANE = -1
    const val FIXED_BOTTOM_LANE = -2

    /** 第一个"出现时间不早于 [windowStart]"的下标：窗口之前的弹幕这时已经出画。 */
    private fun windowStartIndex(comments: List<DanmakuComment>, windowStart: Long): Int {
        var low = 0
        var high = comments.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (comments[mid].progressMs < windowStart) low = mid + 1 else high = mid
        }
        return low
    }

    /**
     * 全片一次算好的弹幕落位。
     *
     * 为什么要把"排版"和"取帧"拆开：车道是贪心分配的，从窗口起点开始扫——窗口起点每
     * 前进一步，下游所有弹幕的车道都可能整体挪一格，用户看到的就是弹幕"一跳一跳"。
     * 改成对整条视频只排一次，每条弹幕的车道就固定下来，之后每帧只是按时间窗取出来画。
     */
    class Schedule internal constructor(
        private val comments: List<DanmakuComment>,
        private val lane: IntArray,
        private val row: IntArray,
    ) {
        /** 当前时刻该画哪些、画在哪。 */
        fun at(positionMs: Long): List<PlacedDanmaku> {
            if (comments.isEmpty()) return emptyList()
            val placed = ArrayList<PlacedDanmaku>(16)
            for (i in windowStartIndex(comments, positionMs - TRAVEL_MS) until comments.size) {
                val comment = comments[i]
                if (comment.progressMs > positionMs) break
                val slot = lane[i]
                if (slot == SKIP) continue
                val fixed = slot == FIXED_TOP_LANE || slot == FIXED_BOTTOM_LANE
                val age = positionMs - comment.progressMs
                if (fixed) {
                    if (age >= FIXED_HOLD_MS) continue
                    placed += PlacedDanmaku(comment, slot, 0f, row[i])
                } else {
                    if (age >= TRAVEL_MS) continue
                    placed += PlacedDanmaku(comment, slot, (age.toFloat() / TRAVEL_MS).coerceIn(0f, 1f))
                }
            }
            return placed
        }
    }

    /** 排不上（车道满/固定行满）就是这条不上屏，用哨兵记住，之后每帧直接跳过。 */
    const val SKIP = Int.MIN_VALUE

    /**
     * 给整条弹幕列表排一次车道。返回的 [Schedule] 每帧都能直接取用。
     */
    fun schedule(
        comments: List<DanmakuComment>,
        laneCount: Int,
        viewportWidth: Float = 0f,
        widthOf: ((DanmakuComment) -> Float)? = null,
        fixedRows: Int = FIXED_ROWS,
    ): Schedule {
        if (comments.isEmpty() || laneCount <= 0) {
            return Schedule(comments, IntArray(comments.size) { SKIP }, IntArray(comments.size))
        }
        val lane = IntArray(comments.size) { SKIP }
        val row = IntArray(comments.size)
        val laneStartMs = LongArray(laneCount) { Long.MIN_VALUE }
        val laneWidth = FloatArray(laneCount)
        val topFreeAt = LongArray(fixedRows) { Long.MIN_VALUE }
        val bottomFreeAt = LongArray(fixedRows) { Long.MIN_VALUE }
        // 有真实宽度时按几何判占用，否则退回纯时间判占用（测试与无宽度信息的调用方用这条）
        val geometric = widthOf != null && viewportWidth > 0f

        fun freeRow(freeAt: LongArray, startMs: Long): Int {
            for (i in freeAt.indices) {
                if (freeAt[i] == Long.MIN_VALUE || freeAt[i] <= startMs) return i
            }
            return -1
        }

        for (i in comments.indices) {
            val comment = comments[i]
            when (comment.mode) {
                5, 4 -> {
                    val top = comment.mode == 5
                    val freeAt = if (top) topFreeAt else bottomFreeAt
                    val slot = freeRow(freeAt, comment.progressMs)
                    if (slot < 0) continue
                    freeAt[slot] = comment.progressMs + FIXED_HOLD_MS
                    lane[i] = if (top) FIXED_TOP_LANE else FIXED_BOTTOM_LANE
                    row[i] = slot
                }
                else -> {
                    val newWidth = if (geometric) widthOf(comment) else 0f
                    var slot = -1
                    for (candidate in 0 until laneCount) {
                        val start = laneStartMs[candidate]
                        if (start == Long.MIN_VALUE) {
                            slot = candidate
                            break
                        }
                        if (!geometric) {
                            if (start + TRAVEL_MS <= comment.progressMs) {
                                slot = candidate
                                break
                            }
                            continue
                        }
                        val elapsed = comment.progressMs - start
                        if (elapsed <= 0) continue
                        val prevProgress = elapsed.toFloat() / TRAVEL_MS
                        if (prevProgress >= 1f) {
                            slot = candidate
                            break
                        }
                        val prevWidth = laneWidth[candidate]
                        // 上一条此刻左边缘的位置（与新弹幕同时刻）
                        val prevX = viewportWidth - prevProgress * (viewportWidth + prevWidth)
                        // 两条不重叠的两个条件：
                        // 1) 上一条的右边缘已经离开入场点（新弹幕不会撞上它的尾巴）
                        // 2) 上一条不比新弹幕窄——同样 9 秒跑完全程，越宽越快，
                        //    上一条更快就会越跑越远；比新弹幕慢则一定会追尾
                        if (prevX + prevWidth <= viewportWidth - LANE_GAP && prevWidth >= newWidth) {
                            slot = candidate
                            break
                        }
                    }
                    if (slot < 0) continue
                    laneStartMs[slot] = comment.progressMs
                    laneWidth[slot] = newWidth
                    lane[i] = slot
                }
            }
        }
        return Schedule(comments, lane, row)
    }

    /**
     * 一次性排版并取当前时刻（测试与无状态调用方用；渲染层应缓存 [schedule]）。
     */
    fun place(
        comments: List<DanmakuComment>,
        positionMs: Long,
        laneCount: Int,
        viewportWidth: Float = 0f,
        widthOf: ((DanmakuComment) -> Float)? = null,
        fixedRows: Int = FIXED_ROWS,
    ): List<PlacedDanmaku> = schedule(comments, laneCount, viewportWidth, widthOf, fixedRows).at(positionMs)
}

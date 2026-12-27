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

    fun place(
        comments: List<DanmakuComment>,
        positionMs: Long,
        laneCount: Int,
        viewportWidth: Float = 0f,
        widthOf: ((DanmakuComment) -> Float)? = null,
        fixedRows: Int = FIXED_ROWS,
    ): List<PlacedDanmaku> {
        if (comments.isEmpty() || laneCount <= 0) return emptyList()
        val windowStart = positionMs - TRAVEL_MS
        val placed = ArrayList<PlacedDanmaku>(16)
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

        // 每帧只扫"这一屏还可能有的"那一小段。
        //
        // 以前是从第一条开始线性扫到当前时刻：一条 10 分钟、四千条弹幕的视频，播到一半时
        // 每帧都要空转四千次再画十几条，真机上帧率被这层吃掉一半，观感就是弹幕一跳一跳。
        // 注释里那句"线性扫比二分更省"在几十条的短片成立，在真实弹幕量下正好相反。
        // 列表按 timeMs 升序（各源都保证），所以可以二分出窗口起点。
        for (i in windowStartIndex(comments, windowStart) until comments.size) {
            val comment = comments[i]
            if (comment.progressMs > positionMs) break // 已按时间排序，后面都还没到

            when (comment.mode) {
                5, 4 -> {
                    val top = comment.mode == 5
                    val freeAt = if (top) topFreeAt else bottomFreeAt
                    // 已经到点下屏的不画，也不必占行
                    if (positionMs - comment.progressMs >= FIXED_HOLD_MS) continue
                    val row = freeRow(freeAt, comment.progressMs)
                    if (row < 0) continue
                    freeAt[row] = comment.progressMs + FIXED_HOLD_MS
                    placed += PlacedDanmaku(
                        comment = comment,
                        lane = if (top) FIXED_TOP_LANE else FIXED_BOTTOM_LANE,
                        progress = 0f,
                        fixedRow = row,
                    )
                }
                else -> {
                    // 已经走到左边缘外的不画：它此刻不可见，占着车道反而挡住别的弹幕
                    if (positionMs - comment.progressMs >= TRAVEL_MS) continue
                    val newWidth = if (geometric) widthOf(comment) else 0f
                    var lane = -1
                    for (slot in 0 until laneCount) {
                        val start = laneStartMs[slot]
                        if (start == Long.MIN_VALUE) {
                            lane = slot
                            break
                        }
                        if (!geometric) {
                            if (start + TRAVEL_MS <= comment.progressMs) {
                                lane = slot
                                break
                            }
                            continue
                        }
                        val elapsed = comment.progressMs - start
                        if (elapsed <= 0) continue
                        val prevProgress = elapsed.toFloat() / TRAVEL_MS
                        if (prevProgress >= 1f) {
                            lane = slot
                            break
                        }
                        val prevWidth = laneWidth[slot]
                        // 上一条此刻左边缘的位置（与新弹幕同时刻）
                        val prevX = viewportWidth - prevProgress * (viewportWidth + prevWidth)
                        // 两条不重叠的两个条件：
                        // 1) 上一条的右边缘已经离开入场点（新弹幕不会撞上它的尾巴）
                        // 2) 上一条不比新弹幕窄——同样 9 秒跑完全程，越宽越快，
                        //    上一条更快就会越跑越远；比新弹幕慢则一定会追尾
                        if (prevX + prevWidth <= viewportWidth - LANE_GAP && prevWidth >= newWidth) {
                            lane = slot
                            break
                        }
                    }
                    if (lane < 0) continue
                    laneStartMs[lane] = comment.progressMs
                    laneWidth[lane] = newWidth
                    val progress = ((positionMs - comment.progressMs).toFloat() / TRAVEL_MS)
                        .coerceIn(0f, 1f)
                    placed += PlacedDanmaku(comment, lane, progress)
                }
            }
        }
        return placed
    }
}

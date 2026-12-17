package dev.waylon.weft.core.playback

import dev.waylon.weft.core.model.DanmakuComment

/** 一条被排好位置的弹幕：落在第几车道、滚动进度（0 = 刚进右边缘，1 = 完全离开左边缘）。 */
data class PlacedDanmaku(
    val comment: DanmakuComment,
    val lane: Int,
    val progress: Float,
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
 * - 顶部/底部固定弹幕不占滚动车道，固定车道索引分别为 [FIXED_TOP_LANE]/[FIXED_BOTTOM_LANE]。
 */
object DanmakuLayout {

    const val TRAVEL_MS = 9_000L

    const val FIXED_TOP_LANE = -1
    const val FIXED_BOTTOM_LANE = -2

    fun place(
        comments: List<DanmakuComment>,
        positionMs: Long,
        laneCount: Int,
    ): List<PlacedDanmaku> {
        if (comments.isEmpty() || laneCount <= 0) return emptyList()
        val windowStart = positionMs - TRAVEL_MS
        val placed = ArrayList<PlacedDanmaku>(16)
        val laneFreeAt = LongArray(laneCount) { Long.MIN_VALUE }

        for (comment in comments) {
            if (comment.progressMs > positionMs) break // 已按时间排序，后面都还没到
            if (comment.progressMs < windowStart) continue

            when (comment.mode) {
                5 -> placed += PlacedDanmaku(comment, FIXED_TOP_LANE, 0f)
                4 -> placed += PlacedDanmaku(comment, FIXED_BOTTOM_LANE, 0f)
                else -> {
                    // 已经走到左边缘外的不画：它此刻不可见，占着车道反而挡住别的弹幕
                    if (positionMs - comment.progressMs >= TRAVEL_MS) continue
                    var lane = -1
                    for (slot in 0 until laneCount) {
                        if (laneFreeAt[slot] <= comment.progressMs) {
                            lane = slot
                            break
                        }
                    }
                    if (lane < 0) continue
                    laneFreeAt[lane] = comment.progressMs + TRAVEL_MS
                    val progress = ((positionMs - comment.progressMs).toFloat() / TRAVEL_MS)
                        .coerceIn(0f, 1f)
                    placed += PlacedDanmaku(comment, lane, progress)
                }
            }
        }
        return placed
    }
}

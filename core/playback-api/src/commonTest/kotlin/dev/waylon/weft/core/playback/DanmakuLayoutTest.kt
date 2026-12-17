package dev.waylon.weft.core.playback

import dev.waylon.weft.core.model.DanmakuComment
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DanmakuLayoutTest {

    private fun scroll(at: Long, text: String) = DanmakuComment(progressMs = at, text = text, mode = 1)

    @Test
    fun onlyCommentsInsideWindowArePlaced() {
        val comments = listOf(scroll(1_000, "过去的"), scroll(20_000, "当前"), scroll(30_000, "未来"))
        val placed = DanmakuLayout.place(comments, positionMs = 20_500, laneCount = 8)

        assertEquals(listOf("当前"), placed.map { it.comment.text })
    }

    @Test
    fun twoCommentsAtSameInstantTakeDifferentLanes() {
        val comments = listOf(scroll(5_000, "a"), scroll(5_000, "b"), scroll(5_000, "c"))
        val placed = DanmakuLayout.place(comments, positionMs = 5_100, laneCount = 8)

        val lanes = placed.map { it.lane }
        assertEquals(lanes.size, lanes.toSet().size)
    }

    @Test
    fun singleLaneDropsRatherThanOverlaps() {
        val comments = listOf(scroll(0, "先"), scroll(1_000, "后"))
        // 单车道时第一条要占满 9 秒，第二条只能被丢弃——宁可少一条，不要叠字
        assertEquals(listOf("先"), DanmakuLayout.place(comments, positionMs = 1_000, laneCount = 1).map { it.comment.text })
        // 车道多了，两条都能上屏
        assertEquals(2, DanmakuLayout.place(comments, positionMs = 1_000, laneCount = 2).size)
    }

    @Test
    fun laneFreesUpExactlyAfterTravelTime() {
        // 单车道、同一秒的第一条在 9 秒后离开；此时一条新弹幕（出现在 9 秒）可以直接占用
        val comments = listOf(scroll(0, "先"), scroll(9_000, "后"))
        val placed = DanmakuLayout.place(comments, positionMs = 9_000, laneCount = 1)
        assertEquals(listOf("后"), placed.map { it.comment.text })
    }

    @Test
    fun fixedDanmakuDoNotTakeScrollLanes() {
        val top = DanmakuComment(progressMs = 2_000, text = "顶部", mode = 5)
        val bottom = DanmakuComment(progressMs = 2_000, text = "底部", mode = 4)
        val placed = DanmakuLayout.place(listOf(top, bottom), positionMs = 2_100, laneCount = 6)

        assertEquals(DanmakuLayout.FIXED_TOP_LANE, placed[0].lane)
        assertEquals(DanmakuLayout.FIXED_BOTTOM_LANE, placed[1].lane)
    }

    @Test
    fun progressRunsFromZeroToOne() {
        val placed = DanmakuLayout.place(listOf(scroll(0, "x")), positionMs = 0, laneCount = 4).single()
        assertEquals(0f, placed.progress)

        val midway = DanmakuLayout.place(listOf(scroll(0, "x")), positionMs = 4_500, laneCount = 4).single()
        assertEquals(0.5f, midway.progress)

        val gone = DanmakuLayout.place(listOf(scroll(0, "x")), positionMs = 8_999, laneCount = 4).single()
        assertTrue(gone.progress > 0.99f)
    }

    @Test
    fun zeroLanesIsSafe() {
        assertTrue(DanmakuLayout.place(listOf(scroll(1_000, "x")), 1_000, 0).isEmpty())
    }
}

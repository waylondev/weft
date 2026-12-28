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
    fun fixedCommentsStackIntoDifferentRowsInsteadOfOverlapping() {
        val top = (1..3).map { DanmakuComment(progressMs = 1_000, text = "顶$it", mode = 5) }
        val placed = DanmakuLayout.place(top, positionMs = 1_100, laneCount = 6)

        // 行数有限：宁可不画，也不要三条顶部弹幕叠在同一行上
        assertEquals(DanmakuLayout.FIXED_ROWS, placed.size)
        assertEquals(DanmakuLayout.FIXED_ROWS, placed.map { it.fixedRow }.toSet().size)
    }

    @Test
    fun fixedRowIsReusedAfterHold() {
        val top = (1..2).map { DanmakuComment(progressMs = 1_000, text = "顶$it", mode = 5) }
        val later = DanmakuComment(progressMs = 1_000 + DanmakuLayout.FIXED_HOLD_MS, text = "后来的", mode = 5)
        val placed = DanmakuLayout.place(
            comments = top + later,
            positionMs = 1_000 + DanmakuLayout.FIXED_HOLD_MS,
            laneCount = 6,
        )
        assertEquals(listOf("后来的"), placed.map { it.comment.text })
    }

    @Test
    fun expiredFixedCommentIsNotDrawn() {
        val top = DanmakuComment(progressMs = 1_000, text = "顶部", mode = 5)
        val placed = DanmakuLayout.place(
            comments = listOf(top),
            positionMs = 1_000 + DanmakuLayout.FIXED_HOLD_MS,
            laneCount = 6,
        )
        assertTrue(placed.isEmpty())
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

    @Test
    fun wideCommentsDoNotOverlapInTheSameLane() {
        // 有真实宽度时：前一条很宽，刚入场 0.2 秒就再塞一条同样宽的进来，
        // 两条会叠字——几何判定必须拒绝第二条，而不是把它放到同一车道
        val comments = listOf(scroll(0, "很宽的弹幕"), scroll(200, "很宽的弹幕"))
        val placed = DanmakuLayout.place(
            comments = comments,
            positionMs = 400,
            laneCount = 1,
            viewportWidth = 1_000f,
            widthOf = { 400f },
        )
        assertEquals(1, placed.size)
    }

    @Test
    fun laneIsReusableOnceThePreviousRightEdgeHasClearedTheEntry() {
        val comments = listOf(scroll(0, "前"), scroll(3_000, "后"))
        val placed = DanmakuLayout.place(
            comments = comments,
            positionMs = 3_100,
            laneCount = 1,
            viewportWidth = 1_000f,
            widthOf = { 100f },
        )
        assertEquals(listOf("前", "后"), placed.map { it.comment.text }.sorted())
    }

    @Test
    fun bigListStillPlacesEveryCommentInsideTheWindow() {
        // 3 千条弹幕、播到第 5 分钟：窗口内的每一条都必须上屏。
        // 以前这里每帧从第 0 条开始线性扫（四千条的视频播到一半每帧空转四千次），
        // 真机表现是掉帧、弹幕一跳一跳——改成二分之后这条用来保证"没有因为跳过而丢弹幕"。
        val comments = (0 until 3_000).map { scroll(it * 300L, "c$it") }
        val positionMs = 300_000L
        val inWindow = comments.count { it.progressMs in (positionMs - DanmakuLayout.TRAVEL_MS + 1)..positionMs }
        val placed = DanmakuLayout.place(comments, positionMs = positionMs, laneCount = 4_000)

        assertEquals(inWindow, placed.size)
        assertTrue(placed.all { positionMs - it.comment.progressMs in 0..DanmakuLayout.TRAVEL_MS })
    }

    @Test
    fun laneStaysPutWhileTheWindowSlides() {
        // 车道是贪心排的：如果每帧从窗口起点重排，窗口一前移，后面所有弹幕就会整体换道，
        // 用户看到的就是弹幕"一跳一跳"。排一次之后，同一条弹幕在任何时刻都该在同一条车道上。
        val comments = (0 until 200).map { scroll(it * 400L, "第${it}条弹幕") }
        val schedule = DanmakuLayout.schedule(
            comments = comments,
            laneCount = 6,
            viewportWidth = 1_000f,
            widthOf = { 120f + (it.text.length % 5) * 20f },
        )
        val laneAt = { ms: Long ->
            schedule.at(ms).associate { it.comment.text to it.lane }
        }
        var previous = laneAt(40_000)
        var jumps = 0
        for (t in 40_000L..60_000L step 250) {
            val current = laneAt(t)
            current.forEach { (text, lane) ->
                val before = previous[text]
                if (before != null && before != lane) jumps++
            }
            previous = current
        }
        assertEquals(0, jumps)
    }
}

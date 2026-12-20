package dev.waylon.weft.core.playback

import kotlin.test.Test
import kotlin.test.assertEquals

class PlayerMathTest {

    @Test
    fun seekClampsToBounds() {
        assertEquals(0L, PlayerMath.seekTarget(3_000, -10_000, 600_000))
        assertEquals(600_000L, PlayerMath.seekTarget(595_000, 10_000, 600_000))
        assertEquals(20_000L, PlayerMath.seekTarget(10_000, 10_000, 600_000))
    }

    @Test
    fun unknownDurationOnlyGuardsNegative() {
        assertEquals(50_000L, PlayerMath.seekTarget(40_000, 10_000, 0))
        assertEquals(0L, PlayerMath.seekTarget(1_000, -9_000, 0))
    }

    @Test
    fun dragAcrossFullWidthIsTwoMinutes() {
        assertEquals(120_000L, PlayerMath.dragSeekMs(1_000f, 1_000f))
        assertEquals(60_000L, PlayerMath.dragSeekMs(500f, 1_000f))
        assertEquals(-60_000L, PlayerMath.dragSeekMs(-500f, 1_000f))
    }

    @Test
    fun dragScalesWithDuration() {
        // 2 分钟的片子：整屏宽 ≈ 43 秒（片长 35%），不再是固定 2 分钟
        assertEquals(PlayerMath.dragSpanMs(124_000).toLong(), PlayerMath.dragSeekMs(1_000f, 1_000f, 124_000))
        // 十分之一的屏宽 ≈ 4 秒
        assertEquals(4_340L, PlayerMath.dragSeekMs(100f, 1_000f, 124_000))
        // 长片封顶 4 分钟，短视频保底 20 秒
        assertEquals(240_000L, PlayerMath.dragSpanMs(7_200_000).toLong())
        assertEquals(20_000L, PlayerMath.dragSpanMs(10_000).toLong())
        // 时长未知时退回固定 2 分钟
        assertEquals(120_000L, PlayerMath.dragSpanMs(0).toLong())
    }

    @Test
    fun dragWithZeroWidthIsSafe() {
        assertEquals(0L, PlayerMath.dragSeekMs(500f, 0f))
        assertEquals(0L, PlayerMath.dragSeekMs(0f, 1_000f))
    }
}

class TimeFormatTest {

    @Test
    fun underOneHourShowsMinutesAndSeconds() {
        assertEquals("00:00", PlayerMath.formatTime(0))
        assertEquals("00:09", PlayerMath.formatTime(9_400))
        assertEquals("01:02", PlayerMath.formatTime(62_000))
        assertEquals("59:59", PlayerMath.formatTime(3_599_000))
    }

    @Test
    fun overOneHourAddsHourPart() {
        assertEquals("1:00:00", PlayerMath.formatTime(3_600_000))
        assertEquals("2:03:04", PlayerMath.formatTime(7_384_000))
    }

    @Test
    fun negativeAndGarbageFallBackToZero() {
        assertEquals("00:00", PlayerMath.formatTime(-1))
    }
}

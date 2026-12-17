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
    fun dragWithZeroWidthIsSafe() {
        assertEquals(0L, PlayerMath.dragSeekMs(500f, 0f))
        assertEquals(0L, PlayerMath.dragSeekMs(0f, 1_000f))
    }
}

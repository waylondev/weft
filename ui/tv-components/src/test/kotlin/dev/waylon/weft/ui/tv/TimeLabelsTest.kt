package dev.waylon.weft.ui.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TimeLabelsTest {

    @Test
    fun formatsMinutesAndSeconds() {
        // 总时长 600_000ms，看了 25%，剩 450s = 7:30
        assertEquals("剩余 7:30", formatRemainingLabel(600_000L, 0.25f))
    }

    @Test
    fun formatsHours() {
        // 1 小时整、一点没看：剩 1:00:00
        assertEquals("剩余 1:00:00", formatRemainingLabel(3_600_000L, 0f))
    }

    @Test
    fun returnsNullWithoutValidDuration() {
        assertNull(formatRemainingLabel(null, 0.5f))
        assertNull(formatRemainingLabel(0L, 0.5f))
        assertNull(formatRemainingLabel(-1L, 0.5f))
    }

    @Test
    fun returnsNullWhenFinishedOrLessThanOneSecondLeft() {
        assertNull(formatRemainingLabel(600_000L, 1f))
        // 剩余恰好 1000ms 也不显示（与观看记录卡历史口径一致，避免「剩余 0:01」一闪而过）
        assertNull(formatRemainingLabel(600_000L, 1f - 1_000f / 600_000f))
    }

    @Test
    fun clampsOutOfRangeProgress() {
        // progress 越界按看完处理
        assertNull(formatRemainingLabel(20_000L, 1.5f))
        // 20s 看了 90%，剩 2s
        assertEquals("剩余 0:02", formatRemainingLabel(20_000L, 0.9f))
    }
}

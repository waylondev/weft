package dev.waylon.weft.core.model

import kotlin.test.Test
import kotlin.test.assertEquals

class CountsTest {

    @Test
    fun `small numbers are shown as they are`() {
        assertEquals("0", Counts.short(0))
        assertEquals("6431", Counts.short(6431))
        assertEquals("9999", Counts.short(9999))
    }

    @Test
    fun `ten thousands truncate instead of rounding up`() {
        // 12800 是 1.28 万：平台上写 1.2 万，不四舍五入成 1.3 万把数字说大。
        assertEquals("1.2 万", Counts.short(12_800))
        assertEquals("527.4 万", Counts.short(5_274_000))
        assertEquals("9999.9 万", Counts.short(99_999_999))
    }

    @Test
    fun `a clean unit does not grow a decimal place`() {
        // 10.0 次的浮点除法定点后，这里会变成「1.0 万」。
        assertEquals("1 万", Counts.short(10_000))
        assertEquals("1 亿", Counts.short(100_000_000))
        assertEquals("10 亿", Counts.short(1_000_000_000))
    }

    @Test
    fun `hundred millions keep one decimal place`() {
        assertEquals("2.4 亿", Counts.short(240_000_000))
        assertEquals("1.9 亿", Counts.short(199_999_999))
    }
}

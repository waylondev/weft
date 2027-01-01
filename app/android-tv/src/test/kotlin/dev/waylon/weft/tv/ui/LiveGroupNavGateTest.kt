package dev.waylon.weft.tv.ui

import org.junit.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertEquals

/**
 * 左栏「焦点即选组」的用户导航门控。
 *
 * 返回播放页时 Compose 会程序化把焦点回填到左栏第一项，这种获焦不能覆盖用户离开时的分组；
 * 只有用户刚按过方向键的焦点移动才允许选组，BACK / 确认会解除武装。
 */
class LiveGroupNavGateTest {

    @Test
    fun `方向键武装当前时间`() {
        assertEquals(
            1_000L,
            updateGroupNavStamp(currentMs = 0L, isDirectionKey = true, isDismissKey = false, nowMs = 1_000L),
        )
    }

    @Test
    fun `返回和确认键解除武装`() {
        assertEquals(
            0L,
            updateGroupNavStamp(1_000L, isDirectionKey = false, isDismissKey = true, nowMs = 1_200L),
        )
    }

    @Test
    fun `其他按键保持原武装时间`() {
        assertEquals(
            1_000L,
            updateGroupNavStamp(1_000L, isDirectionKey = false, isDismissKey = false, nowMs = 1_200L),
        )
    }

    @Test
    fun `时间窗内的获焦算用户导航`() {
        assertTrue(isUserGroupNavFocus(lastDirectionMs = 1_000L, nowMs = 1_300L))
        assertTrue(isUserGroupNavFocus(lastDirectionMs = 1_000L, nowMs = 1_450L))
    }

    @Test
    fun `超过时间窗的程序化获焦不算`() {
        assertFalse(isUserGroupNavFocus(lastDirectionMs = 1_000L, nowMs = 1_501L))
    }

    @Test
    fun `从未武装或时钟回拨都不算`() {
        assertFalse(isUserGroupNavFocus(lastDirectionMs = 0L, nowMs = 1_000_000L))
        assertFalse(isUserGroupNavFocus(lastDirectionMs = 2_000L, nowMs = 1_000L))
    }
}

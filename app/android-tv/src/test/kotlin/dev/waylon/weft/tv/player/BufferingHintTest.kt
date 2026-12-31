package dev.waylon.weft.tv.player

import org.junit.Test
import kotlin.test.assertEquals

/**
 * 首帧前缓冲文案分级：慢源（如国外联邦实例）不能只转一个圈，
 * 要在 8s / 20s 两个阈值给出「网络慢」与「可返回重试」的明确预期。
 */
class BufferingHintTest {

    @Test
    fun `labels escalate with continuous wait duration`() {
        assertEquals("正在缓冲…", BufferingHint.firstFrameLabel(0L))
        assertEquals("正在缓冲…", BufferingHint.firstFrameLabel(BufferingHint.SLOW_MS - 1))

        assertEquals("网络较慢，正在努力加载…", BufferingHint.firstFrameLabel(BufferingHint.SLOW_MS))
        assertEquals(
            "网络较慢，正在努力加载…",
            BufferingHint.firstFrameLabel(BufferingHint.LONG_MS - 1),
        )

        assertEquals(
            "加载时间较长，可按返回退出后重试",
            BufferingHint.firstFrameLabel(BufferingHint.LONG_MS),
        )
        assertEquals(
            "加载时间较长，可按返回退出后重试",
            BufferingHint.firstFrameLabel(BufferingHint.LONG_MS + 5_000),
        )
    }
}

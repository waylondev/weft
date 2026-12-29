package dev.waylon.weft.core.playback

import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StallWatchdogTest {

    private val watchdog = StallWatchdog(stallMs = 12_000L)

    /** 模拟一个节拍；默认"已出画、播放中、非暂停/seek"。 */
    private fun tick(
        now: Long,
        buffering: Boolean = false,
        position: Long = 1_000L,
        userPaused: Boolean = false,
        seeking: Boolean = false,
        hasFrame: Boolean = true,
    ) = watchdog.update(
        buffering = buffering,
        positionMs = position,
        nowMs = now,
        userPaused = userPaused,
        seeking = seeking,
        hasFrame = hasFrame,
    )

    @Test
    fun bufferingFrozenForThresholdFiresOnce() {
        // 先有一个非缓冲节拍建立时钟。
        assertNull(tick(0L, buffering = false, position = 1_000L))

        // 缓冲但未满 12s：不触发。
        assertNull(tick(5_000L, buffering = true, position = 1_000L))
        assertNull(tick(11_999L, buffering = true, position = 1_000L))

        // 到点触发一次。
        assertTrue(tick(12_000L, buffering = true, position = 1_000L) is StallWatchdog.Event.StallDetected)

        // 同一卡顿片段继续冻住：不重复触发（恢复链路只应被驱动一次）。
        assertNull(tick(13_000L, buffering = true, position = 1_000L))
        assertNull(tick(20_000L, buffering = true, position = 1_000L))
    }

    @Test
    fun positionProgressResetsTimer() {
        assertNull(tick(0L, buffering = false, position = 1_000L))

        // 缓冲 10s 还没到阈值，随后恢复播放、位置前进。
        assertNull(tick(10_000L, buffering = true, position = 1_000L))
        assertNull(tick(10_500L, buffering = false, position = 1_100L))

        // 新的卡顿从恢复时刻重新计时，旧账不算。
        assertNull(tick(22_499L, buffering = true, position = 1_100L))
        assertTrue(tick(22_500L, buffering = true, position = 1_100L) is StallWatchdog.Event.StallDetected)
    }

    @Test
    fun playingWithoutBufferingNeverFires() {
        // 非缓冲态即使位置长时间不动（如暂停前的 READY 瞬间）也不判卡。
        for (t in 0L..30_000L step 500L) {
            assertNull(tick(t, buffering = false, position = 1_000L))
        }
    }

    @Test
    fun userPausedDoesNotFire() {
        assertNull(tick(0L, buffering = false, position = 1_000L))
        // 用户手动暂停期间，位置不动是正常的。
        assertNull(tick(20_000L, buffering = true, position = 1_000L, userPaused = true))

        // 恢复播放后时钟重新起算，不会因为暂停了 20s 立刻误判。
        assertNull(tick(20_500L, buffering = false, position = 1_000L, userPaused = false))
        assertNull(tick(32_499L, buffering = true, position = 1_000L))
        assertTrue(tick(32_500L, buffering = true, position = 1_000L) is StallWatchdog.Event.StallDetected)
    }

    @Test
    fun seekingDoesNotFire() {
        assertNull(tick(0L, buffering = false, position = 1_000L))
        assertNull(tick(20_000L, buffering = true, position = 5_000L, seeking = true))

        // seek 落地、继续缓冲：从落地后重新计时。
        assertNull(tick(20_500L, buffering = false, position = 5_000L, seeking = false))
        assertNull(tick(32_499L, buffering = true, position = 5_000L))
        assertTrue(tick(32_500L, buffering = true, position = 5_000L) is StallWatchdog.Event.StallDetected)
    }

    @Test
    fun beforeFirstFrameDoesNotFire() {
        // 起播首包阶段（hasFrame=false）的慢缓冲交给加载/连接超时，看门狗不抢。
        for (t in 0L..40_000L step 1_000L) {
            assertNull(tick(t, buffering = true, position = 0L, hasFrame = false))
        }
    }

    @Test
    fun resetRearmsForNewCandidate() {
        assertNull(tick(0L, buffering = false, position = 1_000L))
        assertTrue(tick(12_000L, buffering = true, position = 1_000L) is StallWatchdog.Event.StallDetected)

        // 候选/播放器重建：reset 后同一位置再次卡死应能再次触发。
        watchdog.reset()
        assertNull(tick(13_000L, buffering = false, position = 1_000L))
        assertTrue(tick(25_000L, buffering = true, position = 1_000L) is StallWatchdog.Event.StallDetected)
    }

    @Test
    fun resumeAfterFireClearsLatchAndCanFireAgain() {
        assertNull(tick(0L, buffering = false, position = 1_000L))
        assertTrue(tick(12_000L, buffering = true, position = 1_000L) is StallWatchdog.Event.StallDetected)

        // 恢复播放、位置前进，触发锁解除（不依赖 reset）。
        assertNull(tick(13_000L, buffering = false, position = 1_500L))
        assertNull(tick(24_999L, buffering = true, position = 1_500L))
        assertTrue(tick(25_000L, buffering = true, position = 1_500L) is StallWatchdog.Event.StallDetected)
    }
}

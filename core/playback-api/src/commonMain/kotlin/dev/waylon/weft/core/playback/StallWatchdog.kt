package dev.waylon.weft.core.playback

/**
 * 播放卡顿看门狗（纯判定，不碰播放器）。
 *
 * 背景：ExoPlayer 的网络超时只覆盖连接/读超时；分片 HLS 卡在某个切片、连接半挂时，
 * 播放器会一直停在 STATE_BUFFERING 且不抛 onPlayerError，用户只能盯着转圈。
 *
 * 判定口径：**已经出过画面**之后，处于缓冲态、播放位置连续 [stallMs] 不前进，
 * 就输出一次 [Event.StallDetected]。调用方拿到后走既有的失败恢复链路
 * （[PlaybackSession.onFailure] 传 [PlaybackFailure.NETWORK]：同候选自愈一次 →
 * 切下一候选 → 全部失败出错误页），不另起一套重试逻辑。
 *
 * 每个卡顿片段最多触发一次；位置恢复前进后自动重新武装，候选/播放器重建时由调用方
 * 调 [reset]。时间与位置全部注入，单测可固定时钟。
 */
class StallWatchdog(
    private val stallMs: Long = DEFAULT_STALL_MS,
) {

    sealed interface Event {
        /** 判定卡死，调用方应执行一次恢复（重试同候选 / 切下一候选）。 */
        data object StallDetected : Event
    }

    private var lastPositionMs: Long = -1L
    /** 最近一次"非缓冲"节拍的时间；缓冲开始后用它计算持续时长，READY 闪烁会重置。null=未武装。 */
    private var progressClockMs: Long? = null
    private var firedForEpisode = false

    /** 新候选 / 新播放器实例：清空进度基线与触发锁，重新给一次机会。 */
    fun reset() {
        lastPositionMs = -1L
        progressClockMs = null
        firedForEpisode = false
    }

    /**
     * 喂入一次播放快照（建议每 500ms 一次）。
     *
     * @param buffering 播放器是否处于 STATE_BUFFERING
     * @param positionMs 当前播放位置
     * @param nowMs 当前时间，与 [stallMs] 同一时钟（调用方传墙钟即可）
     * @param userPaused 用户手动暂停：暂停时位置不动是预期，不判卡
     * @param seeking 正在 seek：跳转中的位置变化不算播放进展，也不判卡
     * @param hasFrame 已经渲染出画面；起播首包阶段的慢缓冲交给加载与连接超时，不在此误判
     */
    fun update(
        buffering: Boolean,
        positionMs: Long,
        nowMs: Long,
        userPaused: Boolean,
        seeking: Boolean,
        hasFrame: Boolean,
    ): Event? {
        if (userPaused || seeking || !hasFrame) {
            // 这些状态下位置不动是正常的：停掉计时，恢复后从当前位置重新起算。
            progressClockMs = null
            lastPositionMs = positionMs
            return null
        }

        // 位置真实前进（含 seek 落地后的推进）：解除本片段的触发锁。
        if (lastPositionMs >= 0 && positionMs > lastPositionMs + PROGRESS_EPSILON_MS) {
            firedForEpisode = false
        }
        lastPositionMs = positionMs

        if (!buffering) {
            // 非缓冲态（READY/PLAYING）说明播放器在推进或空闲，不把这段时间计入卡顿。
            progressClockMs = nowMs
            return null
        }

        // 缓冲开始：沿用最近一次非缓冲节拍的时间，让"缓冲时长"从进入缓冲算起；
        // 若此前没有基线（例如起播即缓冲），以当前节拍为起点，避免用时间戳 0 误算。
        val startMs = progressClockMs ?: nowMs
        progressClockMs = startMs
        if (firedForEpisode) return null

        return if (nowMs - startMs >= stallMs) {
            firedForEpisode = true
            Event.StallDetected
        } else {
            null
        }
    }

    companion object {
        /** 缓冲且位置无进展多久判定卡死。 */
        const val DEFAULT_STALL_MS = 12_000L

        /** 位置前进超过该值才算"有进展"，过滤毫秒级抖动。 */
        private const val PROGRESS_EPSILON_MS = 250L
    }
}

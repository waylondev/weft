package dev.waylon.weft.core.playback

/**
 * 播放器的时间换算。看起来是小学算术，但它是"用户按了快进却没动"这类体感的源头，
 * 值得单独测：越界钳制、时长未知、负值都得有明确行为。
 */
object PlayerMath {

    /** 快进/快退落点。时长未知（直播、尚未解析）时只保证不为负。 */
    fun seekTarget(positionMs: Long, deltaMs: Long, durationMs: Long): Long {
        val raw = (positionMs + deltaMs).coerceAtLeast(0L)
        return if (durationMs > 0) raw.coerceAtMost(durationMs) else raw
    }

    /**
     * 触屏横拖换算成时间：横扫整屏宽 = [DRAG_FULL_WIDTH_MS]。
     * 与电视端"连按快进每次 10 秒"保持同一量级，避免两种输入手感差太多。
     */
    fun dragSeekMs(accumulatedPx: Float, widthPx: Float): Long {
        if (widthPx <= 0f || accumulatedPx == 0f) return 0
        return (accumulatedPx / widthPx * DRAG_FULL_WIDTH_MS).toLong()
    }

    const val DRAG_FULL_WIDTH_MS: Float = 120_000f
}

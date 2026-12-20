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
     * 触屏横拖换算成时间。
     *
     * 以前是固定「横扫整屏 = 2 分钟」，在 2 分钟的短视频上等于一滑就到底（真机实测
     * 600ms 的一次滑动直接跳了 +63 秒，整段片子只差 20 秒就结束了）。
     * 现在按片长缩放：整屏宽 = 片长的 35%，并夹在 20 秒到 4 分钟之间——
     * 短视频不会一滑到底，长片也不用滑十几次。片长未知（直播）才退回固定值。
     */
    fun dragSeekMs(accumulatedPx: Float, widthPx: Float, durationMs: Long = 0L): Long {
        if (widthPx <= 0f || accumulatedPx == 0f) return 0
        return (accumulatedPx / widthPx * dragSpanMs(durationMs)).toLong()
    }

    /** 横扫整屏对应的时长跨度，带上下限；时长未知时用固定值。 */
    fun dragSpanMs(durationMs: Long): Float {
        if (durationMs <= 0L) return DRAG_FULL_WIDTH_MS
        return (durationMs * 0.35f).coerceIn(DRAG_MIN_SPAN_MS, DRAG_MAX_SPAN_MS)
    }

    const val DRAG_FULL_WIDTH_MS: Float = 120_000f
    const val DRAG_MIN_SPAN_MS: Float = 20_000f
    const val DRAG_MAX_SPAN_MS: Float = 240_000f

    /**
     * 播放时间格式化。放在 core 里是因为它出现在控制条、HUD、历史卡片三处，
     * 一旦各写一份，迟早出现"控制条 1:02:03、HUD 62:03"这种不一致。
     */
    fun formatTime(ms: Long): String {
        if (ms <= 0) return "00:00"
        val totalSeconds = ms / 1000
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        val mm = if (minutes < 10) "0$minutes" else "$minutes"
        val ss = if (seconds < 10) "0$seconds" else "$seconds"
        return if (hours > 0) "$hours:$mm:$ss" else "$mm:$ss"
    }
}

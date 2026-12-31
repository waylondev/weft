package dev.waylon.weft.tv.player

/**
 * 首帧前缓冲的文案分级（纯逻辑，可单测）。
 *
 * 慢源（如国外联邦视频实例）首包可能要十几秒，只转一个圈会让用户以为卡死、反复退出。
 * 按连续等待时长给明确预期：先说明「网络慢、还在努力」，更久则给出可执行的退出重试建议。
 *
 * 这里只负责「等待中」的反馈，**不自动重试、不切换线路**：真正的播放失败仍由
 * ExoPlayer `onPlayerError` 与卡顿看门狗走既有的失败恢复 / 错误页链路，避免弱网下误打断。
 * 全源共用，Provider 与具体视频源不参与判断。
 */
internal object BufferingHint {

    /** 超过该时长仍无首帧：提示网络较慢。 */
    const val SLOW_MS = 8_000L

    /** 超过该时长：提示可返回后重试。 */
    const val LONG_MS = 20_000L

    fun firstFrameLabel(waitMs: Long): String = when {
        waitMs >= LONG_MS -> "加载时间较长，可按返回退出后重试"
        waitMs >= SLOW_MS -> "网络较慢，正在努力加载…"
        else -> "正在缓冲…"
    }
}

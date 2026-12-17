package dev.waylon.weft.core.model

/**
 * 清晰度上限的统一策略：所有 provider 必须走这里，不许各自 filter。
 *
 * 之前只有 B 站实现了"按用户设定砍掉过高档位"，其余源都直接把上游候选原样返回——
 * 用户在设置里选 480p，Arch/PeerTube 依旧会先拉 1080p，弱网电视上表现为「起播很慢」，
 * 而用户以为自己选过清晰度。
 *
 * 规则：
 * - [Quality.AUTO] 不设上限，只按高度降序（播放器从最高档开始尝试）。
 * - 有上限时保留 `1..上限` 的候选；高度未知（null）的候选不参与判断，
 *   与"筛完一个都不剩"一样退回全量——宁可多给，也不能让片子点不开。
 */
object QualityPolicy {

    fun apply(candidates: List<PlaybackCandidate>, quality: Quality): List<PlaybackCandidate> =
        if (quality == Quality.AUTO) {
            candidates.sortedByDescending { it.height ?: 0 }
        } else {
            applyCeiling(candidates, quality.maxHeight)
        }

    /**
     * 按像素高度上限筛选并降序排列。
     *
     * [ceiling] 为 null 或缺省值（[Int.MAX_VALUE]）时视为不限制。
     * 播放编排层用的是 `min(用户偏好, 设备能力)`，和这里共用同一套语义。
     */
    fun applyCeiling(
        candidates: List<PlaybackCandidate>,
        ceiling: Int? = null,
    ): List<PlaybackCandidate> {
        val sorted = candidates.sortedByDescending { it.height ?: 0 }
        if (ceiling == null || ceiling == Int.MAX_VALUE) return sorted
        val withinCeiling = sorted.filter { candidate ->
            val height = candidate.height ?: return@filter false
            height in 1..ceiling
        }
        // 筛完一个都不剩时退回全量：宁可多给一次尝试，也不能让片子点不开
        return withinCeiling.ifEmpty { sorted }
    }
}

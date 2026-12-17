package dev.waylon.weft.core.playback

import dev.waylon.weft.core.model.PlaybackCandidate

/**
 * 一次播放会话的纯状态机。
 *
 * 为什么把它从 UI 里拿出来：播放页最贵的逻辑不是画界面，是"失败了怎么办"——
 * 重试同一条、换下一条、还是认输。这套判定原先写在 Compose 的 ViewModel 里，
 * 只能靠跑真机验证，改一个分支就要重新装包。抽成纯函数后，这里的每条规则都能单测。
 */
data class PlaybackSession(
    val candidates: List<PlaybackCandidate> = emptyList(),
    val index: Int = 0,
    val attempt: Int = 0,
    val phase: Phase = Phase.Resolving,
    val failure: PlaybackFailure? = null,
) {

    enum class Phase {
        /** 正在解析播放地址。 */
        Resolving,

        /** 有可用候选，可以起播。 */
        Ready,

        /** 全部候选都试过了。 */
        Failed,
    }

    val current: PlaybackCandidate? get() = candidates.getOrNull(index)

    /** 同一条候选最多自愈一次：再失败就是这条线路本身不行，换码率比原地重试有用。 */
    val canRetryCurrent: Boolean get() = attempt < MAX_SAME_CANDIDATE_RETRIES

    val hasNextCandidate: Boolean get() = index + 1 < candidates.size

    fun ready(candidates: List<PlaybackCandidate>): PlaybackSession = copy(
        candidates = candidates,
        index = 0,
        attempt = 0,
        phase = if (candidates.isEmpty()) Phase.Failed else Phase.Ready,
        failure = null,
    )

    fun select(index: Int): PlaybackSession {
        if (index !in candidates.indices) return this
        return copy(index = index, attempt = 0, phase = Phase.Ready, failure = null)
    }

    /** 失败后的下一步。返回值就是新的会话状态，调用方只负责按它重新起播或显示错误。 */
    fun onFailure(failure: PlaybackFailure): PlaybackSession = when (PlaybackPlanner.classify(failure)) {
        Recovery.FATAL -> copy(phase = Phase.Failed, failure = failure)

        Recovery.RETRY_SAME -> if (canRetryCurrent) {
            copy(attempt = attempt + 1, failure = failure)
        } else {
            advance(failure)
        }

        Recovery.NEXT_CANDIDATE -> advance(failure)
    }

    private fun advance(failure: PlaybackFailure): PlaybackSession =
        if (hasNextCandidate) {
            copy(index = index + 1, attempt = 0, phase = Phase.Ready, failure = failure)
        } else {
            copy(phase = Phase.Failed, failure = failure)
        }

    /** 播完了：该自动下一集，还是给用户一个结束画面。 */
    fun onEnded(autoplayEnabled: Boolean, hasNextEpisode: Boolean): EndDecision = when {
        autoplayEnabled && hasNextEpisode -> EndDecision.Next
        else -> EndDecision.ShowEnded
    }

    companion object {
        const val MAX_SAME_CANDIDATE_RETRIES = 1
    }
}

/** 播完之后该做什么。 */
sealed interface EndDecision {
    /** 自动切下一集。 */
    data object Next : EndDecision

    /** 停在这里，显示"播放结束"。 */
    data object ShowEnded : EndDecision
}

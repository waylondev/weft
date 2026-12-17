package dev.waylon.weft.core.playback

import dev.waylon.weft.core.model.Container
import dev.waylon.weft.core.model.PlaybackCandidate
import dev.waylon.weft.core.model.PlaybackPrefs
import dev.waylon.weft.core.model.PlaybackSpec
import dev.waylon.weft.core.model.QualityPolicy

/** 播放失败的粗分类，只保留能改变恢复策略的维度。 */
enum class PlaybackFailure {
    DECODER_INIT,
    CODEC_UNSUPPORTED,
    NETWORK,
    HTTP_CLIENT_ERROR,
    SOURCE_UNSUPPORTED,
    DRM,
    UNKNOWN,
}

enum class Recovery {
    /** 换下一条候选（降码率/换容器）。 */
    NEXT_CANDIDATE,

    /** 同一候选重试，通常用于瞬时网络问题。 */
    RETRY_SAME,

    /** 停止降级，直接给用户错误页。 */
    FATAL,
}

/**
 * 候选编排与失败恢复。纯函数，便于单测，也保证各端行为一致。
 */
object PlaybackPlanner {

    fun plan(
        spec: PlaybackSpec,
        prefs: PlaybackPrefs,
        deviceMaxHeight: Int? = null,
    ): List<PlaybackCandidate> {
        val ceiling = minOf(
            prefs.maxQuality.maxHeight,
            deviceMaxHeight ?: Int.MAX_VALUE,
        )
        val usable = spec.candidates
            .filter { prefs.allowAv1 || it.videoCodec?.contains("av01", ignoreCase = true) != true }
            .distinctBy { it.url }

        // 高度筛选与 provider 侧共用 QualityPolicy：一边筛一边不筛会让"设置里选 480p"时灵时不灵
        val pool = QualityPolicy.applyCeiling(usable, ceiling)
        return pool.sortedWith(
            compareByDescending<PlaybackCandidate> { it.height ?: 0 }
                .thenByDescending { if (prefs.preferHls && it.container == Container.HLS) 1 else 0 }
                .thenByDescending { it.bandwidth ?: 0 },
        )
    }

    fun classify(failure: PlaybackFailure): Recovery = when (failure) {
        PlaybackFailure.DECODER_INIT,
        PlaybackFailure.CODEC_UNSUPPORTED,
        PlaybackFailure.SOURCE_UNSUPPORTED -> Recovery.NEXT_CANDIDATE

        PlaybackFailure.NETWORK -> Recovery.RETRY_SAME
        PlaybackFailure.HTTP_CLIENT_ERROR -> Recovery.NEXT_CANDIDATE
        PlaybackFailure.DRM -> Recovery.FATAL
        PlaybackFailure.UNKNOWN -> Recovery.NEXT_CANDIDATE
    }
}

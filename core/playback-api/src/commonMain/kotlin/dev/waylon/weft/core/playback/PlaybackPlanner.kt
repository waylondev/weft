package dev.waylon.weft.core.playback

import dev.waylon.weft.core.model.Container
import dev.waylon.weft.core.model.PlaybackCandidate
import dev.waylon.weft.core.model.PlaybackPrefs
import dev.waylon.weft.core.model.PlaybackSpec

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

        val withinCeiling = usable.filter { (it.height ?: 0) <= ceiling }
        // 过滤后不能为空：宁可让用户看到一次失败，也不要因为偏好设置而无片可放。
        val pool = withinCeiling.ifEmpty { usable }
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

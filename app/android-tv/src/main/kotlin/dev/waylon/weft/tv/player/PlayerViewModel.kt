package dev.waylon.weft.tv.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.waylon.weft.core.model.DanmakuComment
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.PlaybackCandidate
import dev.waylon.weft.core.model.PlaybackPrefs
import dev.waylon.weft.core.model.Quality
import dev.waylon.weft.core.model.SubtitleTrack
import dev.waylon.weft.core.playback.PlaybackFailure
import dev.waylon.weft.core.playback.PlaybackPlanner
import dev.waylon.weft.core.playback.Recovery
import dev.waylon.weft.core.provider.ProviderHub
import dev.waylon.weft.core.store.HistoryEntry
import dev.waylon.weft.core.store.WeftStore
import dev.waylon.weft.tv.di.PlayerRequest
import dev.waylon.weft.tv.ui.toUserMessage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 播放页状态机：解析 → 候选编排 → 失败降级 → 进度落盘。
 * 播放器实例由 UI 持有，ViewModel 只负责「该放哪一条、失败了怎么办」。
 */
class PlayerViewModel(
    private val hub: ProviderHub,
    private val store: WeftStore,
    private val request: PlayerRequest,
) : ViewModel() {

    data class UiState(
        val loading: Boolean = true,
        val candidates: List<PlaybackCandidate> = emptyList(),
        val index: Int = 0,
        val attempt: Int = 0,
        val subtitles: List<SubtitleTrack> = emptyList(),
        val startPositionMs: Long = 0,
        val isLive: Boolean = false,
        val title: String = "",
        /** 弹幕；空表示这个源/这个视频没有。 */
        val danmaku: List<DanmakuComment> = emptyList(),
        /** 开关的持久化值，进页面时从设置里读。 */
        val danmakuEnabled: Boolean = true,
        val danmakuFontScale: Float = 1f,
        val danmakuOpacity: Float = 1f,
        val danmakuAreaRatio: Float = 0.62f,
        val error: String? = null,
    ) {
        val candidate: PlaybackCandidate? get() = candidates.getOrNull(index)
        val qualityLabel: String
            get() = candidate?.height?.let { "${it}p" } ?: candidate?.container?.name ?: "自动"
    }

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    /** 播放中的真实位置，切候选时用它续播，避免每次降级都从头开始。 */
    private var livePositionMs: Long = request.positionMs
    private var savedPositionMs: Long = -1

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            val target = request.episodeId?.let { MediaId(request.mediaId.providerId, it) } ?: request.mediaId
            runCatching { hub.resolve(target, Quality.AUTO) }
                .onSuccess { spec ->
                    loadDanmaku(target)
                    val plan = PlaybackPlanner.plan(spec, PlaybackPrefs())
                    _state.update {
                        it.copy(
                            loading = false,
                            candidates = plan,
                            index = 0,
                            attempt = 0,
                            subtitles = spec.subtitles,
                            isLive = spec.isLive,
                            startPositionMs = livePositionMs,
                            error = null,
                        )
                    }
                }
                .onFailure { error ->
                    _state.update { it.copy(loading = false, error = error.toUserMessage()) }
                }
        }
    }

    /**
     * 弹幕单独拉，不阻塞起播：拿不到就是没有，播放照常。
     * 用户关掉弹幕时不请求——不是每次都要为看不见的东西付流量。
     */
    private fun loadDanmaku(target: MediaId) {
        viewModelScope.launch {
            store.load()
            val settings = store.settings.value
            val enabled = settings.danmakuEnabled
            _state.update {
                it.copy(
                    danmakuEnabled = enabled,
                    danmakuFontScale = settings.danmakuFontScale,
                    danmakuOpacity = settings.danmakuOpacity,
                    danmakuAreaRatio = settings.danmakuAreaRatio,
                )
            }
            if (!enabled) return@launch
            val comments = hub.danmaku(target)
            _state.update { it.copy(danmaku = comments) }
        }
    }

    fun onFailure(failure: PlaybackFailure) {
        when (PlaybackPlanner.classify(failure)) {
            Recovery.RETRY_SAME -> {
                if (_state.value.attempt < 1) {
                    _state.update { it.copy(attempt = it.attempt + 1, startPositionMs = livePositionMs) }
                } else {
                    nextCandidate()
                }
            }

            Recovery.NEXT_CANDIDATE -> nextCandidate()

            Recovery.FATAL -> _state.update {
                it.copy(error = "该内容受 DRM 保护，当前设备无法播放。")
            }
        }
    }

    fun selectCandidate(index: Int) {
        val size = _state.value.candidates.size
        if (index !in 0 until size) return
        _state.update { it.copy(index = index, attempt = 0, startPositionMs = livePositionMs) }
    }

    private fun nextCandidate() {
        val current = _state.value
        if (current.index + 1 < current.candidates.size) {
            _state.update { it.copy(index = it.index + 1, attempt = 0, startPositionMs = livePositionMs) }
        } else {
            _state.update {
                it.copy(error = "所有播放地址都失败了。可能是网络问题，或这个源已经失效。")
            }
        }
    }

    /** 弹幕开关落盘：下次进任何视频都沿用这个选择。 */
    fun setDanmakuEnabled(enabled: Boolean) {
        _state.update { it.copy(danmakuEnabled = enabled) }
        viewModelScope.launch { store.setDanmakuEnabled(enabled) }
    }

    fun setDanmakuFontScale(scale: Float) {
        _state.update { it.copy(danmakuFontScale = scale) }
        viewModelScope.launch { store.setDanmakuFontScale(scale) }
    }

    fun setDanmakuOpacity(opacity: Float) {
        _state.update { it.copy(danmakuOpacity = opacity) }
        viewModelScope.launch { store.setDanmakuOpacity(opacity) }
    }

    fun setDanmakuAreaRatio(ratio: Float) {
        _state.update { it.copy(danmakuAreaRatio = ratio) }
        viewModelScope.launch { store.setDanmakuAreaRatio(ratio) }
    }

    fun updatePosition(positionMs: Long) {
        if (positionMs > 0) livePositionMs = positionMs
    }

    /** 每 10 秒与退出时各落一次，避免频繁写盘。 */
    fun saveProgress(positionMs: Long, durationMs: Long) {
        if (_state.value.isLive) return
        if (positionMs <= 0 || durationMs <= 0) return
        if (kotlin.math.abs(positionMs - savedPositionMs) < 3_000) return
        savedPositionMs = positionMs
        val episodeTitle = request.title
        viewModelScope.launch {
            store.recordProgress(
                HistoryEntry(
                    providerId = request.mediaId.providerId,
                    mediaId = request.mediaId.value,
                    title = request.title,
                    episodeId = request.episodeId,
                    episodeTitle = episodeTitle,
                    positionMs = positionMs,
                    durationMs = durationMs,
                ),
            )
        }
    }
}

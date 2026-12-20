package dev.waylon.weft.tv.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.waylon.weft.core.model.DanmakuComment
import dev.waylon.weft.core.playback.DanmakuHeat
import dev.waylon.weft.core.playback.HotMoment
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.PlaybackCandidate
import dev.waylon.weft.core.model.PlaybackPrefs
import dev.waylon.weft.core.model.Quality
import dev.waylon.weft.core.model.SubtitleTrack
import dev.waylon.weft.core.playback.PlaybackFailure
import dev.waylon.weft.core.playback.PlaybackPlanner
import dev.waylon.weft.core.playback.PlaybackSession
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
        /** 自绘字幕（B 站 AI 字幕等）。空表示这个视频没有可用的字幕正文。 */
        val subtitleDocuments: List<dev.waylon.weft.core.model.SubtitleDocument> = emptyList(),
        /** 弹幕；空表示这个源/这个视频没有。 */
        val danmaku: List<DanmakuComment> = emptyList(),
        /** 由弹幕密度算出的"高能时刻"（端侧，纯本地）。空表示没有明显热点。 */
        val hotMoments: List<HotMoment> = emptyList(),
        /** resolve 给出的时长；弹幕热点分窗口时用它裁掉尾部。 */
        val specDurationMs: Long = 0,
        /** 开关的持久化值，进页面时从设置里读。 */
        val danmakuEnabled: Boolean = true,
        val danmakuFontScale: Float = 1f,
        val danmakuOpacity: Float = 1f,
        val danmakuAreaRatio: Float = 0.62f,
        /** 设置里的"自动播放下一集"，播放结束时用它决定要不要切。 */
        val autoplayNext: Boolean = true,
        val hasNext: Boolean = false,
        val error: String? = null,
    ) {
        val candidate: PlaybackCandidate? get() = candidates.getOrNull(index)
        val qualityLabel: String
            get() = candidate?.height?.let { "${it}p" } ?: candidate?.container?.name ?: "自动"
    }

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    /** 纯状态机：失败了换谁、试几次、播完了怎么办，全在这里决定，UI 只负责画。 */
    private var session = PlaybackSession()

    /** 播放中的真实位置，切候选时用它续播，避免每次降级都从头开始。 */
    private var livePositionMs: Long = request.positionMs
    private var savedPositionMs: Long = -1

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            // 设置里的"最大清晰度"以前没生效——解析永远按 AUTO 走，用户在设置里选的档位是摆设。
            store.load()
            val settings = store.settings.value
            _state.update {
                it.copy(autoplayNext = settings.autoplayNext, hasNext = request.next() != null)
            }
            val target = request.episodeId?.let { MediaId(request.mediaId.providerId, it) } ?: request.mediaId
            runCatching { hub.resolve(target, settings.maxQuality) }
                .onSuccess { spec ->
                    val plan = PlaybackPlanner.plan(spec, PlaybackPrefs(maxQuality = settings.maxQuality))
                    session = PlaybackSession().ready(plan)
                    _state.update {
                        it.copy(
                            // 片名以解析结果为准：外部直达（--es dest play:...）这类入口
                            // 传不进来标题，落库若还用占位串，历史里就写进一条"调试直达"。
                            title = spec.title?.takeIf { t -> t.isNotBlank() } ?: request.title,
                            loading = false,
                            candidates = plan,
                            index = 0,
                            attempt = 0,
                            subtitles = spec.subtitles,
                            isLive = spec.isLive,
                            specDurationMs = spec.durationMs ?: 0,
                            startPositionMs = livePositionMs,
                            error = null,
                        )
                    }
                    // 播放地址解析结果里通常没有片名（B 站的 playurl 只有流），
                    // 从「继续观看」进有标题，但外部直达（--es dest play:BVxxx）没有，
                    // 顶栏就只剩一个「720p」。这种情况回查一次详情，把标题补上。
                    if (_state.value.title.isBlank()) backfillTitle(target)
                    // 弹幕与字幕要在 spec 落地之后再拉：热点分窗要用到真实时长
                    loadDanmaku(target)
                    loadSubtitles(target)
                }
                .onFailure { error ->
                    _state.update { it.copy(loading = false, error = error.toUserMessage()) }
                }
        }
    }

    /** 没有标题时回查详情；失败就算了，顶栏退化成一枚质量标签也不影响播放。 */
    private fun backfillTitle(target: MediaId) {
        viewModelScope.launch {
            runCatching { hub.detail(target) }
                .onSuccess { detail ->
                    detail.title.takeIf { it.isNotBlank() }?.let { found ->
                        _state.update { if (it.title.isBlank()) it.copy(title = found) else it }
                    }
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
            // 高能时刻在弹幕到手的这一刻顺手算掉：没有额外请求，列表也只遍历一次
            val hot = DanmakuHeat.peaks(comments, durationMs = _state.value.specDurationMs)
            _state.update { it.copy(danmaku = comments, hotMoments = hot) }
        }
    }

    /**
     * 字幕正文：需要登录才有内容，未登录返回空列表，属于正常情况。
     * 与弹幕并行拉取，谁慢都不挡谁，更不挡起播。
     */
    private fun loadSubtitles(target: MediaId) {
        viewModelScope.launch {
            val documents = hub.subtitles(target)
            _state.update { it.copy(subtitleDocuments = documents) }
        }
    }

    fun onFailure(failure: PlaybackFailure) {
        session = session.onFailure(failure)
        _state.update {
            it.copy(
                index = session.index,
                attempt = session.attempt,
                startPositionMs = livePositionMs,
                error = when {
                    session.phase != PlaybackSession.Phase.Failed -> null
                    session.failure == PlaybackFailure.DRM -> "该内容受 DRM 保护，当前设备无法播放。"
                    else -> "所有播放地址都失败了。可能是网络问题，或这个源已经失效。"
                },
            )
        }
    }

    fun selectCandidate(index: Int) {
        session = session.select(index)
        _state.update {
            it.copy(index = session.index, attempt = session.attempt, startPositionMs = livePositionMs, error = null)
        }
    }

    /** 播完该不该自动切下一集：设置允许且有下一集。 */
    /**
     * 播完之后写历史。
     *
     * 这里**不能**用当前位置（= 时长）落盘：那样下次从首页/详情页点进来，
     * 续播位置就是片尾，播放器一开就直接结束，等于把这条内容变成了"看不了"。
     * 正确语义是"看完了，下次从头"。
     */
    fun markFinished(durationMs: Long) {
        if (_state.value.isLive) return
        savedPositionMs = 0
        val entry = HistoryEntry(
            providerId = request.mediaId.providerId,
            mediaId = request.mediaId.value,
            title = historyTitle(),
            posterUrl = request.coverUrl,
            episodeId = request.episodeId,
            episodeTitle = request.episodeTitle,
            positionMs = 0,
            durationMs = durationMs,
        )
        viewModelScope.launch { store.recordProgress(entry) }
    }

    fun nextRequest(): dev.waylon.weft.tv.di.PlayerRequest? =
        if (_state.value.autoplayNext) request.next() else null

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

    private fun historyTitle(): String =
        request.mediaTitle.takeIf { it.isNotBlank() } ?: _state.value.title

    /** 每 10 秒与退出时各落一次，避免频繁写盘。 */
    fun saveProgress(positionMs: Long, durationMs: Long) {
        if (_state.value.isLive) return
        if (positionMs <= 0 || durationMs <= 0) return
        if (kotlin.math.abs(positionMs - savedPositionMs) < 3_000) return
        savedPositionMs = positionMs
        val episodeTitle = request.episodeTitle
        viewModelScope.launch {
            store.recordProgress(
                HistoryEntry(
                    providerId = request.mediaId.providerId,
                    mediaId = request.mediaId.value,
                    title = historyTitle(),
                    posterUrl = request.coverUrl,
                    episodeId = request.episodeId,
                    episodeTitle = episodeTitle,
                    positionMs = positionMs,
                    durationMs = durationMs,
                ),
            )
        }
    }
}

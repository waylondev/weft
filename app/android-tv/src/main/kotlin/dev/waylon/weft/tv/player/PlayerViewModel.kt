package dev.waylon.weft.tv.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.waylon.weft.core.model.DanmakuComment
import dev.waylon.weft.core.playback.DanmakuHeat
import dev.waylon.weft.core.playback.HotMoment
import dev.waylon.weft.core.model.Container
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.ContentFailure
import dev.waylon.weft.core.model.ContentFailures
import dev.waylon.weft.core.model.FailureKind
import dev.waylon.weft.core.model.PlaybackSpec
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.model.PlaybackCandidate
import dev.waylon.weft.core.model.PlaybackPrefs
import dev.waylon.weft.core.model.Quality
import dev.waylon.weft.core.model.StateAction
import dev.waylon.weft.core.model.SubtitleTrack
import dev.waylon.weft.core.playback.PlaybackFailure
import dev.waylon.weft.core.playback.PlaybackPlanner
import dev.waylon.weft.core.playback.PlaybackSession
import dev.waylon.weft.core.playback.Recovery
import dev.waylon.weft.core.provider.DanmakuProvider
import dev.waylon.weft.core.provider.ProviderHub
import dev.waylon.weft.core.provider.WatchReporter
import dev.waylon.weft.core.store.HistoryEntry
import dev.waylon.weft.tv.diag.Diag
import dev.waylon.weft.core.store.WeftStore
import dev.waylon.weft.tv.di.PlayerRequest
import dev.waylon.weft.tv.download.OfflineDownloads
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 历史落盘用的作用域，**故意不跟播放页的 ViewModel 绑**。
 *
 * 播完自动切下一条时，旧 ViewModel 会被 `clear()`，`viewModelScope` 随之取消；
 * 如果这次"写历史"刚发出去就撞上取消，它会被直接砍掉——真机上的表现是
 * "看完的视频还留在首页"，而单测里因为不切页永远看不出来。
 * 落盘只做一次很小的事，交给一个长活作用域更符合它的语义。
 */
internal object HistoryWrites {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
}

/**
 * 播放页状态机：解析 → 候选编排 → 失败降级 → 进度落盘。
 * 播放器实例由 UI 持有，ViewModel 只负责「该放哪一条、失败了怎么办」。
 */
class PlayerViewModel(
    private val hub: ProviderHub,
    private val store: WeftStore,
    private val request: PlayerRequest,
    /** 历史落盘作用域，默认用 [HistoryWrites]；单测传入测试调度器。 */
    private val writeScope: CoroutineScope = HistoryWrites.scope,
) : ViewModel() {

    data class UiState(
        val loading: Boolean = true,
        val candidates: List<PlaybackCandidate> = emptyList(),
        val index: Int = 0,
        val attempt: Int = 0,
        val subtitles: List<SubtitleTrack> = emptyList(),
        val startPositionMs: Long = 0,
        val isLive: Boolean = false,
        /**
         * 是否为可寻址的点播内容（可拖动 / 快进快退 / 倍速）。
         * 直播没有 DVR 回看，当前一律 false；将来直播回看能力由 resolve 的播放规格打开，
         * 播放控制层只认这个能力位，不直接按 providerId 或「是不是直播」写分支。
         */
        val seekable: Boolean = true,
        val title: String = "",
        /** 自绘字幕（B 站 AI 字幕等）。空表示这个视频没有可用的字幕正文。 */
        val subtitleDocuments: List<dev.waylon.weft.core.model.SubtitleDocument> = emptyList(),
        /** 当前源是否实现弹幕能力（DanmakuProvider）；决定 OSD 与「更多」是否出现弹幕入口。 */
        val danmakuSupported: Boolean = false,
        /** 已加载弹幕；空可能是源不支持、该视频无弹幕，或仍在拉取。 */
        val danmaku: List<DanmakuComment> = emptyList(),
        /** 由弹幕密度算出的"高能时刻"（端侧，纯本地）。空表示没有明显热点。 */
        val hotMoments: List<HotMoment> = emptyList(),
        /** resolve 给出的时长；弹幕热点分窗口时用它裁掉尾部。 */
        val specDurationMs: Long = 0,
        /** 开关的持久化值，进页面时从设置里读。 */
        val danmakuEnabled: Boolean = true,
        val danmakuFontScale: Float = 1f,
        val danmakuOpacity: Float = 1f,
        val danmakuAreaRatio: Float = 0.45f,
        /** 设置里的"自动播放下一集"，播放结束时用它决定要不要切。 */
        val autoplayNext: Boolean = true,
        val hasNext: Boolean = false,
        /**
         * 连播队列：这个视频播完后接着放什么。
         *
         * 单集视频没有"下一集"，但用户按完手机就是一直看下去——所以队列取详情页/播放页
         * 拿到的相关推荐，播完自动接上，「上下键换视频」也在这条队列上走。
         */
        val queue: List<MediaItem> = emptyList(),
        val queueIndex: Int = 0,
        /**
         * 播放失败的唯一事实源：分类、文案、可重试性与出口动作。
         * [error] 是其文案的只读派生，HUD / 控制器 / 既有测试仍按 error 是否为 null 判断。
         */
        val failure: ContentFailure? = null,
    ) {
        val error: String? get() = failure?.message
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

    /**
     * 这一条已经播完了。
     *
     * `PlayerScreen` 在切换下一条时会 dispose，`DisposableEffect` 里那次
     * `saveProgress(latestPosition, …)` 拿到的位置是**新播放器**的 0，
     * 于是刚写好的"看完"被覆盖成"一秒没看"——真机上的表现就是看完的视频
     * 还留在首页，而单测里因为没有 dispose 永远看不出来。
     */
    private var finished: Boolean = false

    /**
     * 上一次回写云端的秒数。心跳 30 秒一次：再密只是白烧流量和撞服务端限流，
     * 再稀（比如 5 分钟）就会出现"电视看了 4 分钟、手机什么都没有"的空窗。
     */
    private var lastReportedSec: Int = -1

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, failure = null) }
            // 设置里的"最大清晰度"以前没生效——解析永远按 AUTO 走，用户在设置里选的档位是摆设。
            store.load()
            val settings = store.settings.value
            _state.update {
                it.copy(autoplayNext = settings.autoplayNext, hasNext = request.next() != null)
            }
            val target = request.episodeId?.let { MediaId(request.mediaId.providerId, it) } ?: request.mediaId
            // 有缓存就走本地文件：断网、限速、B 站直链过期全都不影响，这是"缓存过"的唯一意义。
            val offline = OfflineDownloads.localFiles(target)
            val resolved = if (offline != null) {
                Diag.log("player", "离线播放 ${target} 本地 ${offline.size} 段")
                Result.success(
                    PlaybackSpec(
                        candidates = listOf(
                            PlaybackCandidate(
                                // file:// 前缀不能省：Media3 只给了路径会按远程 URL 解析
                                url = "file://" + offline.first(),
                                container = Container.PROGRESSIVE,
                                segments = offline.drop(1).map { "file://" + it },
                            ),
                        ),
                        durationMs = OfflineDownloads.entry(target)?.durationMs?.takeIf { it > 0 },
                        title = request.title.takeIf { it.isNotBlank() },
                    ),
                )
            } else {
                runCatching { hub.resolve(target, settings.maxQuality) }
            }
            resolved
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
                            seekable = !spec.isLive,
                            specDurationMs = spec.durationMs ?: 0,
                            startPositionMs = livePositionMs,
                            failure = null,
                        )
                    }
                    // 播放地址解析结果里通常没有片名（B 站的 playurl 只有流），
                    // 从「继续观看」进有标题，但外部直达（--es dest play:BVxxx）没有，
                    // 顶栏就只剩一个「720p」。这种情况回查一次详情，把标题补上。
                    if (_state.value.title.isBlank()) backfillTitle(target)
                    // 弹幕与字幕要在 spec 落地之后再拉：热点分窗要用到真实时长
                    loadDanmaku(target)
                    loadSubtitles(target)
                    loadQueue(target, spec.isLive)
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(loading = false, failure = ContentFailures.from(error))
                    }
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
            // 源级能力 + 内容级 supports()：B 站是弹幕源，但直播间（live:）没有 cid 弹幕锚点。
            val danmakuProvider = hub.provider(target.providerId) as? DanmakuProvider
            val supported = danmakuProvider?.supports(target) == true
            Diag.log("player", "弹幕初始化 读store enabled=$enabled supported=$supported")
            _state.update {
                it.copy(
                    danmakuSupported = supported,
                    danmakuEnabled = enabled,
                    danmakuFontScale = settings.danmakuFontScale,
                    danmakuOpacity = settings.danmakuOpacity,
                    danmakuAreaRatio = settings.danmakuAreaRatio,
                )
            }
            if (!supported) {
                // 源没有弹幕能力：不发请求、不做高能计算，也清掉上一个源残留的弹幕/热点。
                _state.update { it.copy(danmaku = emptyList(), hotMoments = emptyList()) }
                return@launch
            }
            // 弹幕关着也要拉一次：这一趟的产出不只是飘屏，还有「高能 · 弹幕最密的几处」
            // 那三个时间点。用户把弹幕关掉（嫌挡画面）是非常常见的，但"这一集哪儿最热闹"
            // 是另一件事——关掉弹幕不该等于放弃跳转入口。一次 ~100KB，只拉一次。
            // 网络失败（含离线缓存播放时断网）静默降级为空弹幕，绝不能拖垮正在播放的画面。
            val comments = runCatching { hub.danmaku(target) }
                .onFailure { Diag.log("danmaku", "弹幕加载失败，按无弹幕处理: ${it.message}") }
                .getOrDefault(emptyList())
            Diag.log("danmaku", "loaded ${target.value} -> ${comments.size} 条")
            // 高能时刻在弹幕到手的这一刻顺手算掉：没有额外请求，列表也只遍历一次
            val hot = if (comments.isEmpty()) emptyList()
            else DanmakuHeat.peaks(comments, durationMs = _state.value.specDurationMs)
            _state.update { it.copy(danmaku = comments, hotMoments = hot) }
        }
    }

    /**
     * 字幕正文：需要登录才有内容，未登录返回空列表，属于正常情况。
     * 与弹幕并行拉取，谁慢都不挡谁，更不挡起播。
     */
    private fun loadSubtitles(target: MediaId) {
        viewModelScope.launch {
            // 字幕是增强信息：未登录返回空、断网抛异常都按"没有字幕"处理，不影响起播。
            val documents = runCatching { hub.subtitles(target) }
                .onFailure { Diag.log("player", "字幕加载失败，按无字幕处理: ${it.message}") }
                .getOrDefault(emptyList())
            _state.update { it.copy(subtitleDocuments = documents) }
        }
    }

    fun onFailure(failure: PlaybackFailure) {
        session = session.onFailure(failure)
        val failed = session.phase == PlaybackSession.Phase.Failed
        val drm = session.failure == PlaybackFailure.DRM
        // 会话级失败（候选降级耗尽 / DRM）也要数据驱动：DRM 重试无意义只留返回；
        // 普通地址全失败仍可「重试」（重新解析），全屏错误层会再补一个返回出口。
        val contentFailure = when {
            !failed -> null
            drm -> ContentFailure(
                kind = FailureKind.Unsupported,
                message = "该内容受 DRM 保护，当前设备无法播放。",
                retryable = false,
                actions = listOf(StateAction.back()),
            )
            else -> ContentFailure(
                kind = FailureKind.Unavailable,
                message = "所有播放地址都失败了。可能是网络问题，或这个源已经失效。",
            )
        }
        _state.update {
            it.copy(
                index = session.index,
                attempt = session.attempt,
                startPositionMs = livePositionMs,
                failure = contentFailure,
            )
        }
    }

    /**
     * 连播 / 换台队列：序列里**包含当前视频**，[queueIndex] 始终指向正在播放的那一项，
     * 「上一个 / 下一个」就是 index±1，不再有「队列不含当前、下标却指向下一个」的错位。
     *
     * 首次进入用「当前视频 + 相关推荐」初始化；上下键换台整体重建播放页时，外层把同一条
     * 队列和下标经 [request] 带回来，这里直接恢复、不再用新视频的推荐覆盖，于是 UP 能原路
     * 退回上一个、DOWN 能继续前进。单集视频没有推荐时队列至少含当前项，换台停在边界。
     */
    private fun loadQueue(target: MediaId, isLive: Boolean = false) {
        viewModelScope.launch {
            val carried = request.queue
            if (carried.isNotEmpty()) {
                val index = request.queueIndex.coerceIn(0, carried.lastIndex)
                _state.update { it.copy(queue = carried, queueIndex = index) }
                return@launch
            }
            // 直播播单（如 M3U）的 episodes 是整份频道表，而直播不会播完、不会触发 next()，
            // PlaylistProvider 也没有相关推荐；若仍走 related，队列只有当前频道，遥控器上下键
            // 在直播里完全不能换台（真机反馈「直播频道怎么切换」）。用频道表初始化换台队列，
            // 下标定位到当前频道；换台重建时外层会携带 queue，走上面的恢复分支。
            if (isLive && request.episodes.size > 1) {
                val channels = request.episodes.map { episode ->
                    MediaItem(
                        id = MediaId(request.mediaId.providerId, episode.id),
                        title = episode.title,
                        episodeId = episode.id,
                        live = true,
                    )
                }
                val currentIndex = channels.indexOfFirst { it.episodeId == request.episodeId }
                    .let { if (it >= 0) it else 0 }
                _state.update { it.copy(queue = channels, queueIndex = currentIndex) }
                return@launch
            }
            // 相关推荐是网络请求：先放当前视频占位，避免返回前快速按 DOWN 撞到空队列。
            _state.update { it.copy(queue = listOf(currentQueueItem()), queueIndex = 0) }
            // 断网 / 弱网 / 上游异常都不能崩播放页：队列退化成「只有当前这一条」，
            // 上下键停在边界即可。真机上断网点缓存曾因这里抛 UnknownHostException 直接闪退。
            val related = runCatching { hub.relatedPage(target, page = 1, limit = 30).items }
                .onFailure { Diag.log("player", "连播队列加载失败，仅保留当前项: ${it.message}") }
                .getOrDefault(emptyList())
            val cleaned = related.filter { it.id.value != request.mediaId.value }
            val seed = listOf(currentQueueItem()) + cleaned
            _state.update { it.copy(queue = seed, queueIndex = 0) }
        }
    }

    /** 队列首位的「当前视频」轻量身份：相关推荐不含它，用播放请求里的标题 / 分集补上。 */
    private fun currentQueueItem(): MediaItem = MediaItem(
        id = request.mediaId,
        title = request.mediaTitle.ifBlank { request.title },
        episodeId = request.episodeId,
    )

    /**
     * 队列里相对当前位置的第 delta 个（-1 上一个 / +1 下一个）。
     * 走到头返回 null：不循环、不硬滚回第一个，免得用户以为卡住了。
     * 命中时同步推进 [UiState.queueIndex]，调用方据此把队列快照交给重建后的播放页。
     */
    fun switchTarget(delta: Int): MediaItem? {
        val state = _state.value
        if (state.queue.isEmpty()) return null
        val targetIndex = state.queueIndex + delta
        if (targetIndex !in state.queue.indices) return null
        _state.update { it.copy(queueIndex = targetIndex) }
        return state.queue[targetIndex]
    }

    fun selectCandidate(index: Int) {
        session = session.select(index)
        _state.update {
            it.copy(index = session.index, attempt = session.attempt, startPositionMs = livePositionMs, failure = null)
        }
    }

    /** 播完该不该自动切下一集：设置允许且有下一集。 */
    /**
     * 播完之后写历史。
     *
     * 落盘位置写满进度（position = 时长），而不是 0：0 会让「看完」和「一秒没看」
     * 在数据上完全一样，首页就没法把看过的收起来。续播不受影响——
     * [HistoryEntry.resumePosition] 里"离片尾 5 秒内即算看完、从头开始"这条兜底
     * 正是为了这种情况，下次点进来仍然从片头播。
     */
    fun markFinished(durationMs: Long) {
        if (_state.value.isLive) return
        finished = true
        savedPositionMs = durationMs
        val entry = HistoryEntry(
            providerId = request.mediaId.providerId,
            mediaId = request.mediaId.value,
            title = historyTitle(),
            posterUrl = request.coverUrl,
            episodeId = request.episodeId,
            episodeTitle = request.episodeTitle,
            positionMs = durationMs,
            durationMs = durationMs,
        )
        writeScope.launch { store.recordProgress(entry) }
    }

    fun nextRequest(): dev.waylon.weft.tv.di.PlayerRequest? =
        if (_state.value.autoplayNext) request.next() else null

    /**
     * 弹幕开关落盘：下次进任何视频都沿用这个选择。
     *
     * 打开时如果本地还没有弹幕，要补一次请求——之前这里只翻了个布尔值，
     * 于是"关着的时候进片 → 再打开"永远是空的，用户看到的就是"弹幕无效"。
     */
    fun setDanmakuEnabled(enabled: Boolean) {
        _state.update { it.copy(danmakuEnabled = enabled) }
        viewModelScope.launch {
            runCatching { store.setDanmakuEnabled(enabled) }
                .onSuccess { Diag.log("player", "弹幕开关落盘=$enabled store当前=${store.settings.value.danmakuEnabled}") }
                .onFailure { Diag.log("player", "弹幕开关落盘失败 ${it::class.simpleName}: ${it.message}") }
        }
        if (enabled && _state.value.danmaku.isEmpty()) {
            loadDanmaku(request.mediaId)
        }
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

    /** 上次选定的倍速；是否合法由播放层对照 SPEED_OPTIONS 判定。 */
    val rememberedSpeed: Float get() = store.settings.value.playbackSpeed

    fun setPlaybackSpeed(speed: Float) {
        viewModelScope.launch { store.setPlaybackSpeed(speed) }
    }

    fun updatePosition(positionMs: Long) {
        if (positionMs > 0) livePositionMs = positionMs
    }

    private fun historyTitle(): String =
        request.mediaTitle.takeIf { it.isNotBlank() } ?: _state.value.title

    /**
     * 每 10 秒与退出时各落一次，避免频繁写盘。
     *
     * @param force 换台切走的同一调用栈里使用：绕开 3 秒节流，先把进度同步写进内存历史，
     *   让外层立刻能读到断点（UP 切回上一个视频时从原位置起播）；磁盘写仍异步且幂等。
     */
    fun saveProgress(positionMs: Long, durationMs: Long, force: Boolean = false) {
        if (_state.value.isLive) return
        // 已经播完的这条不许被后来的 dispose 写回低进度，见 [finished]
        if (finished) return
        if (positionMs <= 0 || durationMs <= 0) return
        if (!force && kotlin.math.abs(positionMs - savedPositionMs) < 3_000) return
        savedPositionMs = positionMs
        val episodeTitle = request.episodeTitle
        val entry = HistoryEntry(
            providerId = request.mediaId.providerId,
            mediaId = request.mediaId.value,
            title = historyTitle(),
            posterUrl = request.coverUrl,
            episodeId = request.episodeId,
            episodeTitle = episodeTitle,
            positionMs = positionMs,
            durationMs = durationMs,
        )
        // 先同步更新内存：换台后构造新播放请求的同一帧就要读到最新断点，不能等 IO 协程调度。
        store.stashProgress(entry)
        writeScope.launch { store.recordProgress(entry) }
        reportToCloud(positionMs, durationMs)
    }

    /**
     * 把进度写回源账号（B 站心跳）。本机历史只在这台设备上可见，
     * 云端历史才能让手机接着看——这是"跨端续播"真正落地的那一半。
     * 失败静默：上报永远不是播放的前置条件。
     */
    private fun reportToCloud(positionMs: Long, durationMs: Long) {
        val sec = (positionMs / 1000L).toInt()
        if (sec <= 0) return
        if (lastReportedSec >= 0 && kotlin.math.abs(sec - lastReportedSec) < 30) return
        val reporter = hub.provider(request.mediaId.providerId) as? WatchReporter ?: return
        lastReportedSec = sec
        val durationSec = (durationMs / 1000L).toInt()
        viewModelScope.launch {
            runCatching {
                reporter.reportProgress(request.mediaId, request.episodeId, sec, durationSec)
            }
        }
    }
}

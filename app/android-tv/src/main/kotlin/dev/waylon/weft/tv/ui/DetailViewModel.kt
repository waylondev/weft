package dev.waylon.weft.tv.ui


import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.waylon.weft.core.model.Capability
import dev.waylon.weft.core.model.ContentFailure
import dev.waylon.weft.core.model.ContentFailures
import dev.waylon.weft.core.model.MediaDetail
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.PagedState
import dev.waylon.weft.core.provider.ProviderHub
import dev.waylon.weft.core.provider.ReactionProvider
import dev.waylon.weft.core.store.FavoriteEntry
import dev.waylon.weft.core.store.WeftStore
import dev.waylon.weft.tv.download.DownloadEntry
import dev.waylon.weft.tv.download.OfflineDownloads
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import dev.waylon.weft.tv.diag.Diag

class DetailViewModel(
    private val hub: ProviderHub,
    private val store: WeftStore,
    private val mediaId: MediaId,
) : ViewModel() {

    data class UiState(
        val loading: Boolean = true,
        val detail: MediaDetail? = null,
        val favorite: Boolean = false,
        /** 云端收藏写进行中：只用于忽略连点，按钮外观不变化（和点赞同一道闸）。 */
        val favoritePending: Boolean = false,
        /**
         * 唯一的失败事实源：分类、人话文案、是否可重试与出口动作都在这里。
         * [error] 是其文案的只读派生，供既有 HUD / 测试按字符串判断，避免两份状态不同步。
         */
        val failure: ContentFailure? = null,
        val resumeMs: Long = 0,
        /** 该源是否声明了评论能力，决定详情页显不显示「评论」入口。 */
        val commentsSupported: Boolean = false,
        /** 该源是否声明「作者合集 / 系列」能力，决定详情页作者名是否可点进聚合页。 */
        val authorCollectionsSupported: Boolean = false,
        /** 源支持点赞（登录态的源才有），false 时界面不出现点赞按钮。 */
        val likedSupported: Boolean = false,
        val liked: Boolean = false,
        val likePending: Boolean = false,
        /**
         * 需要原样告诉用户的一句实话（比如点赞没成功）。
         * 以前这类提示走系统 Toast：电视上弹在屏幕最下方，遥控器用户根本不会往那看，
         * 而且样式和这个应用别的提示完全不同。现在回到页面里，和 HUD 同一套写法。
         */
        val notice: String? = null,
        /** 相关推荐。空表示该源不给或暂时取不到——不显示这一块，而不是显示"暂无"。 */
        val related: List<MediaItem> = emptyList(),
        /** 首屏相关推荐加载中：此时 [related] 为空，渲染骨架横条，避免整块消失后内容突然冒出。 */
        val relatedLoading: Boolean = false,
        /** 相关推荐下一页页码；null 表示没有更多（源不支持分页或已到底）。 */
        val relatedNextPage: Int? = null,
        /** 相关推荐翻页尾部状态：加载中 / 失败重试；首屏失败整块隐藏，不进这个状态。 */
        val relatedPaged: PagedState = PagedState.Idle,
        /**
         * 直播播单两栏当前选中的分组 key。放在 VM 而不是 Composable 的 rememberSaveable：
         * 进播放页再返回时详情子树会被 stop/dispose，局部保存状态在真机上曾回退到「全部」；
         * VM 按详情 mediaId 作用域、播放页压栈期间保留，返回原样恢复。
         */
        val liveGroupKey: String = GROUP_ALL,
    ) {
        /** 失败文案派生：failure 为 null 即无错误；保留给仍按字符串读取的 HUD / 测试。 */
        val error: String? get() = failure?.message
    }

    /**
     * 右栏频道网格的滚动位置（首个可见项下标 + 偏移）。滚动时高频回写，故意做成不进
     * [UiState] 的普通字段，避免每次滚动都触发整页重组；同样由 VM 跨播放页保留，
     * 浏览器重建时作为 LazyGridState 的初始位置，返回停在离开时那一行。
     */
    var liveGridFirstIndex: Int = 0
        private set
    var liveGridFirstOffset: Int = 0
        private set

    /**
     * 左栏分组列表的滚动位置，同样跨播放页保留：分组很多、用户滚到下方选了某组后，
     * 返回时左栏仍停在那一组，而不是弹回顶部。
     */
    var liveGroupFirstIndex: Int = 0
        private set
    var liveGroupFirstOffset: Int = 0
        private set

    /** 用户在左栏切换分组（焦点即选 / 确认）。切组后右栏回到第一行。 */
    fun selectLiveGroup(key: String) {
        if (_state.value.liveGroupKey == key) return
        _state.update { it.copy(liveGroupKey = key) }
        liveGridFirstIndex = 0
        liveGridFirstOffset = 0
    }

    /** 网格滚动回调：只记录位置，不驱动重组。 */
    fun saveLiveGridScroll(firstIndex: Int, firstOffset: Int) {
        liveGridFirstIndex = firstIndex
        liveGridFirstOffset = firstOffset
    }

    /** 左栏分组滚动回调：只记录位置，不驱动重组。 */
    fun saveLiveGroupScroll(firstIndex: Int, firstOffset: Int) {
        liveGroupFirstIndex = firstIndex
        liveGroupFirstOffset = firstOffset
    }

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        load()
        observeProgress()
    }

    /**
     * 续播位置直接订阅本地统一层的历史流：播放页每 10 秒与退出时都会写入，
     * 详情页停在返回栈里也能收到最新值。否则从播放页返回后按钮仍停在首次进入时的
     * 「播放」，再点播放传入的还是 0，表现为「看完一段返回再进就从头播」。
     */
    private fun observeProgress() {
        val key = mediaId.toString()
        viewModelScope.launch {
            store.history.collect { entries ->
                val resume = entries.firstOrNull { it.key == key }?.resumePosition() ?: 0L
                _state.update { it.copy(resumeMs = resume) }
            }
        }
    }

    fun load() {
        viewModelScope.launch {
            store.load()
            // relatedLoading 从一开始就置位：详情主体一渲染，"相关推荐"标题与骨架就占位，
            // 不会等详情 / 点赞请求链走完才整块插入（真机反馈"一开始没有，过一会突然冒出来"）。
            _state.update { it.copy(loading = true, failure = null, relatedLoading = true) }
            runCatching { hub.detail(mediaId) }
                .onSuccess { detail ->
                    _state.update {
                        it.copy(
                            loading = false,
                            detail = detail,
                            favorite = mediaId.toString() in store.favoriteKeys(),
                            commentsSupported = hub.supports(mediaId.providerId, Capability.COMMENT),
                            authorCollectionsSupported = hub.supports(
                                mediaId.providerId,
                                Capability.AUTHOR_COLLECTION,
                            ),
                        )
                    }
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(loading = false, failure = ContentFailures.from(error))
                    }
                }
            // 相关推荐独立加载，且尽早发起（排在点赞态查询之前）：它是"锦上添花"，慢或失败都
            // 不能拖住详情页主体；但占位必须随详情首帧出现（relatedLoading 已在 load 开头置位），
            // 否则标题与骨架会在后面的网络往返结束后才突然插入。
            // 首屏失败（含 Hub 超时 / 不支持）统一收敛为空，整块隐藏；翻页失败走
            // loadMoreRelated 的尾部错误，保留已加载横条，不把异常当成"到底"。
            val first = runCatching {
                hub.relatedPage(mediaId, page = 1, limit = RELATED_PAGE_SIZE)
            }.getOrNull()
            if (first == null) {
                _state.update {
                    it.copy(
                        related = emptyList(),
                        relatedNextPage = null,
                        relatedPaged = PagedState.Idle,
                        relatedLoading = false,
                    )
                }
            } else {
                // 不做"看过就摘"的过滤：上游给什么就是什么，只把"当前这条自己"剔掉。
                val items = first.items.filterNot { item -> item.id == mediaId }
                _state.update {
                    it.copy(
                        related = items,
                        relatedNextPage = first.nextPage,
                        relatedPaged = if (first.nextPage != null) PagedState.Idle else PagedState.End,
                        relatedLoading = false,
                    )
                }
            }
            // 点赞态单独问一次：它是写操作的前置。
            // 问不到（没登录的源会直接失败）就不出现这枚按钮 —— 以前一律置 true，
            // 于是未登录的 B 站也会露出「点赞」，按下去必然失败，用户只会觉得按钮坏了。
            val reactions = hub.provider(mediaId.providerId) as? ReactionProvider
            if (reactions != null) {
                val liked = runCatching { reactions.isLiked(mediaId) }.getOrNull()
                _state.update { it.copy(likedSupported = liked != null, liked = liked == true) }
            }
        }
    }

    /**
     * 相关推荐横条触底加载下一页。防重入；翻页失败保留已加载内容，只在尾部给可重试错误，
     * 不卸掉横条、不把失败伪装成"已经到底"。
     */
    fun loadMoreRelated() {
        val current = _state.value
        val nextPage = current.relatedNextPage ?: return
        if (current.relatedPaged is PagedState.Loading) return
        viewModelScope.launch {
            _state.update { it.copy(relatedPaged = PagedState.Loading) }
            val result = runCatching {
                hub.relatedPage(mediaId, page = nextPage, limit = RELATED_PAGE_SIZE)
            }
            result.onSuccess { page ->
                // 游标翻页理论上不重复，仍按 id 去重兜底，避免上游边界重叠时横条出现同一张卡。
                val merged = (current.related + page.items.filterNot { it.id == mediaId })
                    .distinctBy { it.id.toString() }
                _state.update {
                    it.copy(
                        related = merged,
                        relatedNextPage = page.nextPage,
                        relatedPaged = if (page.nextPage != null) PagedState.Idle else PagedState.End,
                    )
                }
            }.onFailure { error ->
                _state.update {
                    it.copy(relatedPaged = PagedState.Error(ContentFailures.from(error)))
                }
            }
        }
    }

    /** 点赞 / 取消点赞。失败就静默保持原状——点赞失败不该弹一页错误。 */
    fun toggleLike() {
        val current = _state.value
        val reactions = hub.provider(mediaId.providerId) as? ReactionProvider
        // 这条日志是给真机验收用的：点了没反应时先分清「没点到按钮」还是「点到但源不支持」。
        Diag.log("like", "tap mediaId=${mediaId} provider=${mediaId.providerId} supported=${reactions != null} pending=${current.likePending}")
        if (reactions == null) {
            Diag.log("like", "provider ${mediaId.providerId} 没有 ReactionProvider 能力")
            return
        }
        if (current.likePending) return
        val target = !current.liked
        viewModelScope.launch {
            _state.update { it.copy(likePending = true) }
            val ok = runCatching { reactions.setLiked(mediaId, target) }.getOrNull() ?: false
            Diag.log("like", "setLiked target=$target result=$ok")
            // 点赞失败必须说出来：静默失败在电视上就是"按了没反应"，用户只会以为遥控器坏了。
            // 文案按真实原因分流：只有确实没登录才让人去扫码，其他情况别把用户支到登录页去。
            val loggedIn = !store.settings.value.providerSessions[mediaId.providerId].isNullOrBlank()
            val hint = when {
                ok -> null
                loggedIn -> "点赞没成功，过一会儿再试"
                else -> "点赞需要登录：到「我的 · 账号」扫码登录"
            }
            _state.update {
                it.copy(
                    likePending = false,
                    liked = if (ok) target else it.liked,
                    notice = hint,
                )
            }
        }
    }

    fun clearNotice() = _state.update { it.copy(notice = null) }

    /** 离线缓存清单，详情页据此显示「缓存 / 缓存 42% / 已缓存」。 */
    val offline: StateFlow<List<DownloadEntry>> get() = OfflineDownloads.items

    /** 详情页对应的缓存身份：和「播放」按钮点下去的那一集保持一致，不然缓存的和播的不是一条。 */
    private fun downloadTarget(playableId: String?): MediaId =
        playableId?.takeIf { it.isNotBlank() }?.let { MediaId(mediaId.providerId, it) } ?: mediaId

    fun downloadEntry(playableId: String?): DownloadEntry? =
        OfflineDownloads.entry(downloadTarget(playableId))

    /**
     * 点一下按状态做三件事：没缓存就排队、正在下/失败就取消、已完成就删掉。
     * 不做"先弹确认再删"——缓存是可再生的，用户点错了重新缓存就行，弹窗只会多一次按键。
     */
    fun toggleDownload(playableId: String?, title: String, coverUrl: String?, durationMs: Long) {
        val target = downloadTarget(playableId)
        val entry = OfflineDownloads.entry(target)
        // 分片流（HLS/DASH）当前不支持离线：重试只会再次失败，直接把原因就地说清楚，不重新入队。
        if (entry?.unsupported == true) {
            _state.update {
                it.copy(notice = entry.error ?: "该视频为分片流，暂不支持离线缓存")
            }
            return
        }
        if (entry == null || entry.state == DownloadEntry.FAILED) {
            OfflineDownloads.enqueue(target, title, coverUrl, durationMs)
        } else {
            OfflineDownloads.remove(entry.key)
        }
    }

    fun toggleFavorite(source: MediaItem? = null) {
        val detail = _state.value.detail ?: return
        // 云端写要发网络请求，进行中忽略连点，避免 add/del 乱序（和点赞同一道闸）。
        if (_state.value.favoritePending) return
        viewModelScope.launch {
            _state.update { it.copy(favoritePending = true) }
            val added = store.toggleFavorite(
                FavoriteEntry(
                    providerId = mediaId.providerId,
                    mediaId = mediaId.value,
                    title = detail.title,
                    posterUrl = detail.posterUrl,
                    year = detail.year,
                    // 作者以详情为准（解析更全），缺失再回退来源卡片。
                    author = detail.author ?: source?.author,
                    // MediaDetail 只有格式化的 metrics 字符串，结构化的日期/播放量/时长
                    // 取进入详情前的列表卡片；拿不到就留空，不解析字符串、不造假。
                    publishedAt = source?.publishedAt,
                    views = source?.views,
                    durationMs = source?.durationMs
                        ?: detail.episodes.firstOrNull { it.durationMs != null }?.durationMs,
                ),
            )
            // 本地先落盘并即时反馈：本地收藏是全源唯一事实源，云端成败都不回滚这个状态。
            _state.update { it.copy(favorite = added) }

            // 仅「登录态 + 该源实现云端收藏」时同步到源自己的收藏夹（目前只有 B 站）。
            // 与「我的-收藏」单条删除共用 FavoriteCloudSync，两个入口行为一致；
            // 未登录或其他源静默只写本地，按钮文案/图标不出现任何「本地/云端」字样。
            val cloudHint = FavoriteCloudSync.sync(hub, store, mediaId, added)
            if (cloudHint != null) {
                _state.update { it.copy(notice = cloudHint) }
            }
            _state.update { it.copy(favoritePending = false) }
        }
    }

    private companion object {
        /**
         * 相关推荐的期望页大小：真分页源（PeerTube）按此固定步长翻页（一屏宽卡多一点）；
         * 无分页的固定清单源（B站 archive/related）一次返回上游全集，不按此截断，nextPage=null。
         */
        const val RELATED_PAGE_SIZE = 14
    }
}

package dev.waylon.weft.tv.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.model.ProviderError
import dev.waylon.weft.core.provider.LibraryFolder
import dev.waylon.weft.core.provider.LibraryProvider
import dev.waylon.weft.core.provider.ProviderHub
import dev.waylon.weft.core.provider.VideoProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 「稍后再看 / 收藏夹」。
 *
 * 一个页面管两件事，因为它们共用同一套列表形态，拆成两页会让导航栏多出两个
 * 几乎一样的入口；切换放在页内两枚胶囊上，一级返回键就能整页退出。
 */
class LibraryViewModel(private val hub: ProviderHub) : ViewModel() {

    enum class Tab { WATCH_LATER, FOLDERS, HISTORY, LIKES }

    data class UiState(
        val tab: Tab = Tab.WATCH_LATER,
        val providerLabel: String? = null,
        val loading: Boolean = true,
        val error: String? = null,
        /** 上游明确说「要登录」：给扫码引导，不给红色报错。 */
        val needsLogin: Boolean = false,
        /** 稍后再看，或某个收藏夹里的内容。 */
        val items: List<MediaItem> = emptyList(),
        val folders: List<LibraryFolder> = emptyList(),
        /** 观看历史：与 items 分开存，切页签不用重新拉。 */
        val historyItems: List<MediaItem> = emptyList(),
        val openFolder: LibraryFolder? = null,
        val page: Int = 1,
        val hasMore: Boolean = false,
        val loadingMore: Boolean = false,
        /** 这个源是否支持观看历史（不支持就不显示第三个页签）。 */
        val hasHistory: Boolean = true,
        val historyPage: Int = 1,
        val historyHasMore: Boolean = false,
        /** 我点赞的：与上面三栏都独立，切页签不重新拉。 */
        val likesItems: List<MediaItem> = emptyList(),
        val likesPage: Int = 1,
        val likesHasMore: Boolean = false,
        /** 这个源有没有「点赞列表」；没有就不显示这枚胶囊。 */
        val hasLikes: Boolean = false,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val target: Pair<VideoProvider, LibraryProvider>?
        get() = hub.libraries().firstOrNull()

    init {
        refresh()
    }

    /** 回到这一页时若还停在「需要登录」或报错，重新取一次——刚扫完码回来就该看到内容。 */
    fun onEnter() {
        val current = _state.value
        if (current.needsLogin || current.error != null) refresh()
    }

    fun refresh() {
        val t = target
        if (t == null) {
            _state.value = UiState(
                loading = false,
                error = "当前没有任何源支持「我的库」——到「源管理」启用 B 站后可用",
            )
            return
        }
        val (provider, library) = t
        _state.update {
            it.copy(providerLabel = provider.displayName, loading = true, error = null, needsLogin = false)
        }
        viewModelScope.launch {
            val result = runCatching { library.watchLater(1) }
            val page = result.getOrNull()
            val failure = result.exceptionOrNull()
            if (failure != null) {
                _state.update {
                    it.copy(
                        loading = false,
                        error = if (failure is ProviderError.AuthRequired) null else failure.friendly(),
                        needsLogin = failure is ProviderError.AuthRequired,
                        items = emptyList(),
                        hasMore = false,
                    )
                }
                return@launch
            }
            val items = page?.items.orEmpty()
            _state.update {
                it.copy(
                    loading = false,
                    error = null,
                    needsLogin = false,
                    items = items,
                    page = 1,
                    hasMore = page?.nextPage != null && items.isNotEmpty(),
                    tab = Tab.WATCH_LATER,
                    openFolder = null,
                )
            }
            // 收藏夹目录顺手并行拉一次：只有登录态下才有意义，失败就留空，不打断稍后再看
            runCatching { library.folders() }.onSuccess { folders ->
                _state.update { it.copy(folders = folders) }
            }
            // 历史同理：源不支持时 history() 返回 null，据此隐藏页签
            runCatching { library.history(1) }.onSuccess { history ->
                _state.update {
                    it.copy(hasHistory = history != null, historyItems = history?.items.orEmpty())
                }
            }
            // 点赞列表同理：源不支持时 likes() 返回 null，据此隐藏页签
            runCatching { library.likes(1) }.onSuccess { likes ->
                _state.update {
                    it.copy(
                        hasLikes = likes != null,
                        likesItems = likes?.items.orEmpty(),
                        likesPage = 1,
                        likesHasMore = likes != null && likes.items.isNotEmpty() && likes.nextPage != null,
                    )
                }
            }
        }
    }

    fun selectTab(tab: Tab) {
        val current = _state.value
        if (current.tab == tab) return
        _state.update { it.copy(tab = tab, openFolder = null, error = null) }
        if (tab == Tab.HISTORY && current.historyItems.isEmpty()) loadHistory(1, replace = true)
        if (tab == Tab.LIKES && current.likesItems.isEmpty()) loadLikes(1, replace = true)
    }

    /** 历史分页与另外两栏相互独立，避免把「稍后再看」的 page 状态搅在一起。 */
    private fun loadHistory(page: Int, replace: Boolean) {
        val library = target?.second ?: return
        _state.update { it.copy(loading = replace, loadingMore = !replace) }
        viewModelScope.launch {
            val result = runCatching { library.history(page) }
            val feed = result.getOrNull()
            val failure = result.exceptionOrNull()
            if (failure != null) {
                _state.update {
                    it.copy(
                        loading = false,
                        loadingMore = false,
                        error = if (failure is ProviderError.AuthRequired) null else failure.friendly(),
                        needsLogin = failure is ProviderError.AuthRequired,
                    )
                }
                return@launch
            }
            val known = if (replace) emptySet() else _state.value.historyItems.map { it.id }.toSet()
            val fresh = feed?.items.orEmpty().filterNot { it.id in known }
            _state.update {
                it.copy(
                    loading = false,
                    loadingMore = false,
                    error = null,
                    needsLogin = false,
                    hasHistory = feed != null,
                    historyItems = if (replace) fresh else it.historyItems + fresh,
                    historyPage = page,
                    historyHasMore = fresh.isNotEmpty() && feed?.nextPage != null,
                )
            }
        }
    }

    /** 点赞列表分页：和观看历史一样自成一套 page 状态，别和稍后再看搅在一起。 */
    private fun loadLikes(page: Int, replace: Boolean) {
        val library = target?.second ?: return
        _state.update { it.copy(loading = replace, loadingMore = !replace) }
        viewModelScope.launch {
            val result = runCatching { library.likes(page) }
            val feed = result.getOrNull()
            val failure = result.exceptionOrNull()
            if (failure != null) {
                _state.update {
                    it.copy(
                        loading = false,
                        loadingMore = false,
                        error = if (failure is ProviderError.AuthRequired) null else failure.friendly(),
                        needsLogin = failure is ProviderError.AuthRequired,
                    )
                }
                return@launch
            }
            val known = if (replace) emptySet() else _state.value.likesItems.map { it.id }.toSet()
            val fresh = feed?.items.orEmpty().filterNot { it.id in known }
            _state.update {
                it.copy(
                    loading = false,
                    loadingMore = false,
                    error = null,
                    needsLogin = false,
                    hasLikes = feed != null,
                    likesItems = if (replace) fresh else it.likesItems + fresh,
                    likesPage = page,
                    likesHasMore = fresh.isNotEmpty() && feed?.nextPage != null,
                )
            }
        }
    }

    fun openFolder(folder: LibraryFolder) {
        val library = target?.second ?: return
        _state.update {
            it.copy(tab = Tab.FOLDERS, openFolder = folder, loading = true, error = null, items = emptyList())
        }
        viewModelScope.launch {
            val result = runCatching { library.folderItems(folder.id, 1) }
            val page = result.getOrNull()
            val failure = result.exceptionOrNull()
            _state.update {
                it.copy(
                    loading = false,
                    error = if (failure is ProviderError.AuthRequired) null else failure?.friendly(),
                    needsLogin = failure is ProviderError.AuthRequired,
                    items = page?.items.orEmpty(),
                    page = 1,
                    hasMore = page?.nextPage != null && page?.items?.isNotEmpty() == true,
                )
            }
        }
    }

    fun backToFolders() {
        _state.update { it.copy(openFolder = null, items = emptyList(), hasMore = false, error = null) }
    }

    fun loadMore() {
        val current = _state.value
        if (current.tab == Tab.HISTORY) {
            if (current.loadingMore || !current.historyHasMore) return
            loadHistory(current.historyPage + 1, replace = false)
            return
        }
        if (current.tab == Tab.LIKES) {
            if (current.loadingMore || !current.likesHasMore) return
            loadLikes(current.likesPage + 1, replace = false)
            return
        }
        val library = target?.second ?: return
        if (current.loadingMore || !current.hasMore) return
        val next = current.page + 1
        _state.update { it.copy(loadingMore = true) }
        viewModelScope.launch {
            val folder = current.openFolder
            val result = runCatching {
                if (folder == null) library.watchLater(next) else library.folderItems(folder.id, next)
            }
            val page = result.getOrNull()
            if (page == null) {
                _state.update { it.copy(loadingMore = false, hasMore = false) }
                return@launch
            }
            val known = current.items.map { it.id }.toSet()
            val fresh = page.items.filterNot { it.id in known }
            _state.update {
                it.copy(
                    loadingMore = false,
                    items = it.items + fresh,
                    page = next,
                    // 上游没有 offset 概念，返回空页即到底；不用「这一页不足 20 条」猜
                    hasMore = fresh.isNotEmpty() && page.nextPage != null,
                )
            }
        }
    }

    private fun Throwable.friendly(): String = when (this) {
        is ProviderError.AuthRequired -> message ?: "需要登录"
        is ProviderError.RateLimited -> "请求太频繁，过一会儿再试"
        is ProviderError.Network -> "网络不通，检查一下电视的网线或 Wi-Fi"
        is ProviderError.Timeout -> "上游没响应，稍后重试"
        else -> message ?: "加载失败"
    }
}

package dev.waylon.weft.tv.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.waylon.weft.core.model.FeedPage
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
 * 「稍后再看 / 收藏夹 / 观看历史 / 我点赞的」。
 *
 * 一个页面管四件事，因为它们共用同一套列表形态，拆成四页会让导航栏多出四个
 * 几乎一样的入口；切换放在页内几枚胶囊上，一级返回键就能整页退出。
 *
 * 四栏本质是同一种东西——一个可分页的条目列表，差别只在"去问哪个接口"。
 * 所以这里只有一种 [Paged] 形态、一条取页流水线（[load]）：去重、续页、到底判定
 * 各写一遍，四栏只回答"我这几页从哪来"，不各自重写一遍翻页。
 */
class LibraryViewModel(private val hub: ProviderHub) : ViewModel() {

    enum class Tab { WATCH_LATER, FOLDERS, HISTORY, LIKES }

    /** 一栏可分页列表：条目、已取到第几页、还能不能再取。 */
    data class Paged(
        val items: List<MediaItem> = emptyList(),
        val page: Int = 1,
        val hasMore: Boolean = false,
    ) {
        /** 接上下一页：上游热度排序在两次请求之间会抖动，重复项直接吞掉；空页即到底。 */
        fun plus(next: List<MediaItem>, nextPage: Int?): Paged {
            val known = items.mapTo(HashSet()) { it.id }
            val fresh = next.filter { known.add(it.id) }
            return Paged(items + fresh, nextPage ?: page, fresh.isNotEmpty() && nextPage != null)
        }

        companion object {
            fun first(feed: FeedPage?): Paged =
                Paged(feed?.items.orEmpty(), 1, feed != null && feed.items.isNotEmpty() && feed.nextPage != null)
        }
    }

    data class UiState(
        val tab: Tab = Tab.WATCH_LATER,
        val providerLabel: String? = null,
        val loading: Boolean = true,
        val error: String? = null,
        /** 上游明确说「要登录」：给扫码引导，不给红色报错。 */
        val needsLogin: Boolean = false,
        /** 稍后再看，或某个收藏夹里的内容。 */
        val watching: Paged = Paged(),
        val history: Paged = Paged(),
        val likes: Paged = Paged(),
        val folders: List<LibraryFolder> = emptyList(),
        val openFolder: LibraryFolder? = null,
        val loadingMore: Boolean = false,
        /** 这个源有没有这两栏；没有就不显示对应胶囊。 */
        val hasHistory: Boolean = true,
        val hasLikes: Boolean = false,
    ) {
        /** 当前页签正在看的哪一栏——UI 不必自己再分一次。 */
        val shown: Paged
            get() = when (tab) {
                Tab.HISTORY -> history
                Tab.LIKES -> likes
                else -> watching
            }
    }

    /** 取页流水线内部用的槽位：四栏的差别只在 [feed] 与 [put] 里各分一次。 */
    private enum class Slot { WATCHING, HISTORY, LIKES }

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
            it.copy(providerLabel = provider.displayName, tab = Tab.WATCH_LATER, openFolder = null)
        }
        load(Slot.WATCHING, page = 1, replace = true)
        // 另外两栏顺手并行拉：它们只决定胶囊显不显示，失败就留空，不该抢走主栏的错误提示
        load(Slot.HISTORY, page = 1, replace = true, quiet = true)
        load(Slot.LIKES, page = 1, replace = true, quiet = true)
        viewModelScope.launch {
            val folders = runCatching { library.folders() }.getOrNull() ?: return@launch
            _state.update { it.copy(folders = folders) }
        }
    }

    fun selectTab(tab: Tab) {
        val current = _state.value
        if (current.tab == tab) return
        _state.update { it.copy(tab = tab, openFolder = null, error = null) }
        // 这一栏还没落过东西就先取一批：切页签不该看见空白
        val slot = tab.slot
        if (slot != Slot.WATCHING && current.slot(slot).items.isEmpty()) load(slot, page = 1, replace = true)
    }

    fun openFolder(folder: LibraryFolder) {
        _state.update { it.copy(tab = Tab.FOLDERS, openFolder = folder) }
        load(Slot.WATCHING, page = 1, replace = true)
    }

    fun backToFolders() {
        _state.update { it.copy(openFolder = null, watching = Paged(), error = null) }
    }

    fun loadMore() {
        val current = _state.value
        val slot = current.tab.slot
        val paged = current.slot(slot)
        if (current.loadingMore || !paged.hasMore) return
        load(slot, page = paged.page + 1, replace = false)
    }

    /**
     * 取一页写回某一栏。
     *
     * [quiet] 用于"顺手拉一下"的栏位：不参与 loading 态，失败也不写红色报错——
     * 它只决定一枚胶囊显不显示，没资格把整页压成错误页。
     */
    private fun load(slot: Slot, page: Int, replace: Boolean, quiet: Boolean = false) {
        val library = target?.second ?: return
        val folder = _state.value.openFolder.takeIf { slot == Slot.WATCHING }
        if (!quiet) _state.update { it.copy(loading = replace, loadingMore = !replace) }
        viewModelScope.launch {
            val result = runCatching { slot.feed(library, folder, page) }
            val feed = result.getOrNull()
            val failure = result.exceptionOrNull()
            _state.update { current ->
                val paged = when {
                    failure != null -> if (replace) Paged() else current.slot(slot)
                    replace -> Paged.first(feed)
                    else -> current.slot(slot).plus(feed?.items.orEmpty(), feed?.nextPage)
                }
                current
                    .put(slot, paged)
                    .copy(
                        loading = if (quiet) current.loading else false,
                        loadingMore = if (quiet) current.loadingMore else false,
                        error = when {
                            quiet || failure == null -> current.error
                            failure is ProviderError.AuthRequired -> null
                            else -> failure.friendly()
                        },
                        needsLogin = when {
                            quiet || failure == null -> current.needsLogin
                            else -> failure is ProviderError.AuthRequired
                        },
                        // 源不支持这一栏时返回 null，据此收起胶囊
                        hasHistory = if (slot == Slot.HISTORY && failure == null) feed != null else current.hasHistory,
                        hasLikes = if (slot == Slot.LIKES && failure == null) feed != null else current.hasLikes,
                    )
            }
        }
    }

    private val Tab.slot: Slot
        get() = when (this) {
            Tab.HISTORY -> Slot.HISTORY
            Tab.LIKES -> Slot.LIKES
            else -> Slot.WATCHING
        }

    private fun UiState.slot(slot: Slot): Paged = when (slot) {
        Slot.WATCHING -> watching
        Slot.HISTORY -> history
        Slot.LIKES -> likes
    }

    private fun UiState.put(slot: Slot, paged: Paged): UiState = when (slot) {
        Slot.WATCHING -> copy(watching = paged)
        Slot.HISTORY -> copy(history = paged)
        Slot.LIKES -> copy(likes = paged)
    }

    /** 四栏的取数来源，除此以外没有别的差别。 */
    private suspend fun Slot.feed(library: LibraryProvider, folder: LibraryFolder?, page: Int): FeedPage? =
        when (this) {
            Slot.WATCHING -> if (folder == null) library.watchLater(page) else library.folderItems(folder.id, page)
            Slot.HISTORY -> library.history(page)
            Slot.LIKES -> library.likes(page)
        }

    private fun Throwable.friendly(): String = when (this) {
        is ProviderError.AuthRequired -> message ?: "需要登录"
        is ProviderError.RateLimited -> "请求太频繁，过一会儿再试"
        is ProviderError.Network -> "网络不通，检查一下电视的网线或 Wi-Fi"
        is ProviderError.Timeout -> "上游没响应，稍后重试"
        else -> message ?: "加载失败"
    }
}

package dev.waylon.weft.tv.ui

import android.util.Log
import androidx.compose.foundation.lazy.LazyListState
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.waylon.weft.core.model.FeedSection
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.provider.ProviderHub
import dev.waylon.weft.core.store.WeftStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class HomeViewModel(
    private val hub: ProviderHub,
    private val store: WeftStore,
) : ViewModel() {

    data class UiState(
        val loading: Boolean = true,
        val sections: List<FeedSection> = emptyList(),
        val continueWatching: List<MediaItem> = emptyList(),
        val activeSources: Int = 0,
        val error: String? = null,
        /** 正在续页的分区 key，横排尾部状态条用得到。 */
        val loadingMore: Set<String> = emptySet(),
    )

    /**
     * 每行横向滚动位置。放在 VM 里而不是 Composable 里：
     * 进详情会把首页整棵移出组合，行位置存在 composable 里就跟着没了，
     * 返回后同一行永远停在第一张。
     */
    private val rowStates = mutableMapOf<String, LazyListState>()

    fun rowState(key: String): LazyListState = rowStates.getOrPut(key) { LazyListState() }

    /** 已看完的视频：首页各行与续页都要按它过滤，见 [WatchedFilter]。 */
    private fun watchedKeys(): Set<String> = WatchedFilter.keys(store.history.value)

    /**
     * 未经过滤的原始分区。过滤是展示层的事，必须留住原始数据：
     * 看完一条之后回到首页要能重新算，而不是把这一条从内存里永久删掉。
     */
    private var rawSections: List<FeedSection> = emptyList()

    private fun List<FeedSection>.hideWatched(watched: Set<String>): List<FeedSection> =
        mapNotNull { section ->
            val left = WatchedFilter.visible(section.items, watched)
            // 整行都看过了就不留一个空标题在首页上
            if (left.isEmpty()) null else section.copy(items = left)
        }

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        // 在「源管理」里关掉某个源之后，首页必须立刻只剩其余源的内容。
        // 之前只在进首页时刷一次，用户关掉 B 站再退回来，看到的仍是缓存里的 B 站分区。
        viewModelScope.launch {
            store.settings
                .map { it.enabledProviderIds }
                .distinctUntilChanged()
                .drop(1)
                .collect { ids ->
                    Log.d("WeftHome", "sources changed -> $ids")
                    pageOf.clear()
                    hasMore.clear()
                    refresh()
                }
        }
    }

    init {
        // 看完一条回到首页，它必须立刻从推荐里消失；不用等下一次手动刷新。
        viewModelScope.launch {
            store.history
                .map { WatchedFilter.keys(it) }
                .distinctUntilChanged()
                .collect { watched ->
                    if (rawSections.isEmpty()) return@collect
                    _state.update { it.copy(sections = rawSections.hideWatched(watched)) }
                }
        }
    }

    /** 每个分区已经翻到第几页，以及它还有没有下一页。滑到底才有意义，别提前打满。 */
    private val pageOf = mutableMapOf<String, Int>()
    private val hasMore = mutableMapOf<String, Boolean>()

    fun refresh() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            store.load()
            Log.d("WeftHome", "enabled=" + hub.active().map { it.id })
            var best: List<FeedSection> = emptyList()
            // 渐进式：先出能出的分区，再在后台补抓（provider 内有分区级缓存，只补缺失的）。
            // 模拟器/弱网下单个分区可能要十几秒，等全部拿齐再渲染会让首页空等到超时。
            for (pass in 0 until 3) {
                val sections = runCatching { hub.home() }.getOrElse {
                    Log.d("WeftHome", "home pass$pass failed: " + it)
                    emptyList()
                }
                Log.d("WeftHome", "pass$pass sections=" + sections.map { it.key + "(" + it.items.size + ")" })
                val grew = sections.size > best.size
                if (grew) {
                    sections.forEach { pageOf.putIfAbsent(it.key, 1); hasMore.putIfAbsent(it.key, true) }
                    rawSections = sections
                    best = sections.hideWatched(watchedKeys())
                    val history = store.history.value.take(12).map { it.toMediaItem() }
                    _state.update {
                        it.copy(
                            loading = false,
                            sections = best,
                            continueWatching = history,
                            activeSources = hub.active().size,
                            error = null,
                        )
                    }
                }
                if (pass > 0 && !grew) break
                if (!grew) delay(900)
            }
            val history = store.history.value.take(12).map { it.toMediaItem() }
            rawSections = best
            _state.update {
                it.copy(
                    loading = false,
                    sections = best.hideWatched(watchedKeys()),
                    continueWatching = history,
                    activeSources = hub.active().size,
                    error = when {
                        best.isNotEmpty() || history.isNotEmpty() -> null
                        hub.active().isEmpty() -> "还没有启用任何内容源（或播单为空）。去「源管理」打开一个，或在「演示源」里先看片。"
                        else -> "内容源暂时没有响应，检查网络后重试。"
                    },
                )
            }
        }
    }

    /**
     * 横排滑到尾部时续上下一页。
     *
     * 这不是"把首屏容量做大"——首屏仍然只有一页，用户真滑到头才去要下一批，
     * 这样首屏快、内存省，而且能一直滑下去。
     */
    fun loadMore(sectionKey: String) {
        val section = _state.value.sections.firstOrNull { it.key == sectionKey } ?: return
        val providerId = section.providerId.ifEmpty { return }
        if (hasMore[sectionKey] == false) return
        if (sectionKey in _state.value.loadingMore) return
        var next = (pageOf[sectionKey] ?: 1) + 1
        _state.update { it.copy(loadingMore = it.loadingMore + sectionKey) }
        viewModelScope.launch {
            // 上游分页会重叠：热门第 2 页里常有一大半和第 1 页重复，去重后只剩个位数。
            // 只取一页会让"滑到底"变成"多出三四张卡"，看起来像卡住了。这里持续往后翻，
            // 直到凑够一批（或上游给不出下一页），最多补 4 页，避免拖长等待。
            val seen = section.items.map { it.id.toString() }.toHashSet()
            val merged = ArrayList<dev.waylon.weft.core.model.MediaItem>()
            var more = true
            var fetched: Int? = null
            var tries = 0
            while (merged.size < 8 && more && tries < 4) {
                val page = runCatching { hub.sectionPage(providerId, sectionKey, next) }.getOrNull()
                if (page == null) break
                fetched = next
                page.items.forEach { if (seen.add(it.id.toString())) merged.add(it) }
                more = page.nextPage != null
                tries++
                if (more) next += 1
            }
            fetched?.let { pageOf[sectionKey] = it }
            hasMore[sectionKey] = more
            Log.d("WeftHome", "more $sectionKey page=$fetched +${merged.size} more=$more tries=$tries")
            _state.update { st ->
                st.copy(
                    loadingMore = st.loadingMore - sectionKey,
                    sections = st.sections.map {
                        if (it.key == sectionKey) {
                            it.copy(items = it.items + WatchedFilter.visible(merged, watchedKeys()))
                        } else {
                            it
                        }
                    },
                )
            }
        }
    }
}

package dev.waylon.weft.tv.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.waylon.weft.core.ai.IntentFilter
import dev.waylon.weft.core.ai.IntentParser
import dev.waylon.weft.core.ai.SearchIntent
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.provider.ProviderHub
import dev.waylon.weft.core.provider.SearchFacets
import dev.waylon.weft.core.store.WeftStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 搜索页状态机。
 *
 * 电视端的核心矛盾是「输入贵」：遥控器逐字选字，敲三个字要按十几次方向键。
 * 所以这里把两个免费的入口摆在输入框下面——最近搜过的词、各源的热搜词——
 * 命中其一就直接出结果，用户一个字都不用打。
 */
class SearchViewModel(
    private val hub: ProviderHub,
    private val store: WeftStore,
    private val ai: IntentParser? = null,
) : ViewModel() {

    data class UiState(
        val query: String = "",
        val loading: Boolean = false,
        val results: List<MediaItem> = emptyList(),
        val searched: Boolean = false,
        val error: String? = null,
        /** 各源热搜词，按源顺序合并去重；空表示当前没有可用源提供热搜。 */
        val hot: List<String> = emptyList(),
        val hotLoading: Boolean = false,
        val recent: List<String> = emptyList(),
        /** 还有下一页：由各源 nextPage 聚合而来，任一源没到底就算有。 */
        val hasMore: Boolean = false,
        val loadingMore: Boolean = false,
        val page: Int = 1,
        /** 各源命中数（按源注册顺序），空表示没有结果可筛。 */
        val facets: List<Pair<String, Int>> = emptyList(),
        /** providerId → 展示名，用来把筛选条写成「哔哩哔哩 12」而不是「bili 12」。 */
        val sourceNames: Map<String, String> = emptyMap(),
        /** null = 全部源。 */
        val sourceFilter: String? = null,
        /** AI 解析出的结构约束。null 表示这次是关键词搜索，没有 AI 参与。 */
        val aiIntent: SearchIntent? = null,
        /** AI 参与了但没解析成功，已回退成按原句搜索。 */
        val aiFallback: Boolean = false,
        /** 正在等 AI 理解（一般 < 1.5 秒，超时自动降级）。 */
        val aiLoading: Boolean = false,
        /** 入口显不显示只看这一条：配好了才给按钮，不给「点了才报错」的机会。 */
        val aiAvailable: Boolean = false,
        /** 本次查询实际送去检索的词（AI 改写后可能与输入框不同）。 */
        val effectiveQuery: String = "",
    ) {
        /** 归一到界面上真正要画的那批。AI 的时长约束在这里落地。 */
        val visible: List<MediaItem>
            get() = IntentFilter.apply(SearchFacets.filter(results, sourceFilter), aiIntent)

        /** 「20 分钟以内 · 动画」这类约束摘要，没有约束时为 null。 */
        val aiSummary: String? get() = IntentFilter.describe(aiIntent)


        /** 结果来自几个源——用来告诉用户「跨源」不是文案，是真的合并过。 */
        val sourceCount: Int get() = results.map { it.id.providerId }.distinct().size
    }

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var job: Job? = null

    private val sourceOrder: List<String> = hub.descriptors().map { it.id }

    init {
        val names = hub.descriptors().associate { it.id to it.displayName }
        _state.update { it.copy(sourceNames = names) }
        refreshSuggestions()
    }

    /** 只看某个源；传 null 回到全部。筛选只影响展示，不重新请求。 */
    fun setSourceFilter(providerId: String?) {
        _state.update { it.copy(sourceFilter = providerId) }
    }

    /** 进页面先拉最近搜索（本地、瞬时）与热搜（网络、可失败），两者互不阻塞。 */
    fun refreshSuggestions() {
        viewModelScope.launch {
            store.load()
            val recent = store.settings.value.recentSearches
            // 配置可能在设置页刚改过，每次进页面都重新判定入口是否出现
            _state.update { it.copy(recent = recent, aiAvailable = ai?.available == true) }
        }
        viewModelScope.launch {
            _state.update { it.copy(hotLoading = true) }
            val hot = runCatching { hub.hotKeywords(limit = 12) }.getOrElse { emptyList() }
            _state.update { it.copy(hot = hot, hotLoading = false) }
        }
    }

    fun onQueryChange(query: String) {
        _state.update { it.copy(query = query) }
        job?.cancel()
        if (query.isBlank()) {
            _state.update {
                it.copy(
                    loading = false,
                    results = emptyList(),
                    searched = false,
                    error = null,
                    hasMore = false,
                    page = 1,
                    facets = emptyList(),
                    sourceFilter = null,
                )
            }
            return
        }
        job = viewModelScope.launch {
            // 遥控器输入很慢，输入法每敲一个字就搜一次没必要，450ms 足够合并
            delay(450)
            submit(query)
        }
    }

    fun submitQuery() {
        val query = _state.value.query
        if (query.isBlank()) return
        job?.cancel()
        // 手动回车视为「我要按关键词搜」，把上一轮的 AI 约束清掉
        _state.update { it.copy(aiIntent = null, aiFallback = false, aiLoading = false) }
        job = viewModelScope.launch { submit(query) }
    }

    /**
     * AI 搜索：先让模型把人话翻成检索词与约束，再拿它去搜。
     *
     * 三条纪律（写在这里是为了以后不被"优化"掉）：
     * - 解析失败或超时 → 用**原句**照常搜，绝不让用户白按一次；
     * - 无论成败都只发一次搜索请求：AI 只是改写输入，不是第二个数据源；
     * - 解析期间只置 [UiState.aiLoading]（一行小字），不挡住已有结果。
     */
    fun submitWithAi() {
        val raw = _state.value.query.trim()
        if (raw.isEmpty()) return
        val parser = ai ?: return
        job?.cancel()
        job = viewModelScope.launch {
            _state.update { it.copy(aiLoading = true, error = null, aiFallback = false) }
            val intent = runCatching { parser.parse(raw) }.getOrNull()?.takeIf { it.isUsable }
            val query = intent?.keywords ?: raw
            _state.update {
                it.copy(
                    aiLoading = false,
                    aiIntent = intent,
                    aiFallback = intent == null,
                    searched = true,
                    loading = true,
                )
            }
            try {
                val page = hub.searchPaged(query, page = 1)
                _state.update {
                    it.copy(
                        loading = false,
                        results = page.items,
                        hasMore = page.hasMore,
                        page = 1,
                        error = null,
                        sourceFilter = null,
                        effectiveQuery = query,
                        facets = SearchFacets.countBySource(page.items, sourceOrder),
                    )
                }
                if (page.items.isNotEmpty()) {
                    // 只记用户真正打的字，不记 AI 的改写：下次点回来还是他那句话
                    store.pushRecentSearch(raw)
                    _state.update { it.copy(recent = store.settings.value.recentSearches) }
                }
            } catch (cancel: CancellationException) {
                _state.update { it.copy(loading = false) }
                throw cancel
            } catch (error: Throwable) {
                _state.update {
                    it.copy(loading = false, results = emptyList(), error = error.toUserMessage())
                }
            }
        }
    }

    /** 结果为空时的一键退路：把 AI 的约束丢掉，按原句重搜一次。 */
    fun retryWithoutAi() {
        _state.update { it.copy(aiIntent = null, aiFallback = false) }
        submitQuery()
    }

    /** 点热搜/最近搜索：把词填进输入框并立即搜，不再等防抖。 */
    fun useKeyword(keyword: String) {
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) return
        _state.update { it.copy(query = trimmed) }
        job?.cancel()
        job = viewModelScope.launch { submit(trimmed) }
    }

    fun clearQuery() {
        job?.cancel()
        _state.update {
            it.copy(query = "", loading = false, results = emptyList(), searched = false, error = null)
        }
    }

    fun clearRecent() {
        viewModelScope.launch {
            store.clearRecentSearches()
            _state.update { it.copy(recent = emptyList()) }
        }
    }

    fun removeRecent(keyword: String) {
        viewModelScope.launch {
            store.removeRecentSearch(keyword)
            _state.update { it.copy(recent = it.recent.filterNot { k -> k == keyword }) }
        }
    }

    /** 加载下一页。分页只在结果已经有内容时出现，所以失败不回退成空页。 */
    fun loadMore() {
        val snapshot = _state.value
        if (snapshot.loadingMore || snapshot.loading || !snapshot.hasMore) return
        if (snapshot.query.isBlank()) return
        viewModelScope.launch {
            _state.update { it.copy(loadingMore = true) }
            try {
                val next = hub.searchPaged(snapshot.query, snapshot.page + 1)
                _state.update { current ->
                    current.copy(
                        loadingMore = false,
                        results = (current.results + next.items).distinctBy { it.id.toString() },
                        hasMore = next.hasMore,
                        page = current.page + 1,
                        facets = SearchFacets.countBySource(
                            (current.results + next.items).distinctBy { it.id.toString() },
                            sourceOrder,
                        ),
                    )
                }
            } catch (cancel: CancellationException) {
                // 用户切走了，安静收场；取消不是错误
                _state.update { it.copy(loadingMore = false) }
                throw cancel
            } catch (error: Throwable) {
                _state.update { it.copy(loadingMore = false) }
            }
        }
    }

    private suspend fun submit(query: String) {
        _state.update { it.copy(loading = true, searched = true, error = null) }
        try {
            val page = hub.searchPaged(query, page = 1)
            _state.update {
                it.copy(
                    loading = false,
                    results = page.items,
                    hasMore = page.hasMore,
                    page = 1,
                    error = null,
                    // 换词之后旧的筛选大概率没有命中，直接回到全部，避免「空屏但明明有结果」
                    sourceFilter = null,
                    effectiveQuery = query,
                    facets = SearchFacets.countBySource(page.items, sourceOrder),
                )
            }
            // 只有真搜出东西才记进最近搜索：打错字留下的垃圾词不该反复出现
            if (page.items.isNotEmpty()) {
                store.pushRecentSearch(query)
                _state.update { it.copy(recent = store.settings.value.recentSearches) }
            }
        } catch (cancel: CancellationException) {
            // 防抖 / 换词 / 清空都会取消上一次请求，这不是失败，不能显示成错误
            _state.update { it.copy(loading = false) }
            throw cancel
        } catch (error: Throwable) {
            // 搜索失败不能变成「没有结果」，否则用户会以为真的没有这部片
            _state.update { it.copy(loading = false, results = emptyList(), error = error.toUserMessage()) }
        }
    }
}

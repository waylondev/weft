package dev.waylon.weft.tv.ui

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.waylon.weft.core.ai.IntentFilter
import dev.waylon.weft.core.ai.IntentParser
import dev.waylon.weft.core.ai.SearchIntent
import dev.waylon.weft.core.model.Capability
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.provider.FilterableSearch
import dev.waylon.weft.core.provider.ProviderHub
import dev.waylon.weft.core.provider.SearchFilter
import dev.waylon.weft.core.provider.SearchSort
import dev.waylon.weft.core.store.WeftStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import dev.waylon.weft.tv.diag.Diag

/**
 * 搜索页状态机。
 *
 * 电视端的核心矛盾是「输入贵」：遥控器逐字选字，敲三个字要按十几次方向键。
 * 所以这里把两个免费的入口摆在输入框下面——最近搜过的词、各源的热搜词——
 * 命中其一就直接出结果，用户一个字都不用打。
 */
/** 搜索范围分段里的一个源。[filterable] 表示它认分区/排序/时长等服务端筛选。 */
data class SearchScopeOption(
    val id: String,
    val name: String,
    val filterable: Boolean,
)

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
        /** 还有下一页：全部模式由各源 nextPage 聚合（任一源没到底就算有）；单源模式是该源自己的游标。 */
        val hasMore: Boolean = false,
        val loadingMore: Boolean = false,
        val page: Int = 1,
        /** 可搜索的源（已启用且声明 SEARCH），按源注册顺序；范围分段只列这些。 */
        val scopes: List<SearchScopeOption> = emptyList(),
        /** 搜索范围：null = 全部源；否则是单个 providerId。切换会按新范围重新搜索，不是本地过滤。 */
        val sourceFilter: String? = null,
        /**
         * 筛选面板是否展开。放在 UiState 而不是 Composable 的 remember 里：
         * 结果区整块会随 loading/结果变化重建，remember 的状态会跟着丢，
         * 面板就会"自己关掉"、焦点同时掉到左侧导航（真机复现）。
         */
        val filterPanelOpen: Boolean = false,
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
        /** 服务端约束：时长档位与排序。改它等于换一次查询，所以会重新搜。 */
        val filter: SearchFilter = SearchFilter.Default,
        /** 结果里有多少条真的落在时长上限内（服务端只有粗档位，本地再精确数一遍）。 */
        val withinDuration: Int = 0,
    ) {
        /** 归一到界面上真正要画的那批。范围过滤已在请求层完成（单源独立搜索），这里只落 AI 约束。 */
        val visible: List<MediaItem>
            get() = IntentFilter.apply(results, aiIntent)

        /** 当前范围下，分区/排序/时长这些服务端筛选是否有源支持（目前只有 B站）。 */
        val filterSupported: Boolean
            get() = if (sourceFilter == null) scopes.any { it.filterable }
            else scopes.firstOrNull { it.id == sourceFilter }?.filterable == true

        /** 筛选面板顶部的诚实说明：全部模式下约束只对认它的源生效；单源不支持时说明不可用。 */
        val filterNote: String?
            get() = when {
                sourceFilter == null && scopes.any { it.filterable } ->
                    "分区 / 排序 / 时长仅对哔哩哔哩生效，其他源按关键词返回"
                sourceFilter != null && !filterSupported ->
                    "「${scopes.firstOrNull { it.id == sourceFilter }?.name ?: sourceFilter}」仅支持关键词搜索"
                else -> null
            }

        /** 「20 分钟以内 · 动画」这类约束摘要，没有约束时为 null。 */
        val aiSummary: String? get() = IntentFilter.describe(aiIntent)

        /**
         * 已生效筛选的一句话：「番剧 · 最多播放 · 10 分内」，没有条件时为空串。
         * 结果头、空态、筛选按钮共用这一份：以前三处各拼一次，改文案必然漏一处。
         */
        val filterSummary: String
            get() = buildList {
                filter.categoryId?.let { id ->
                    CATEGORY_CHOICES.firstOrNull { it.first == id }?.second?.let(::add)
                }
                // 排序不再写进摘要：它已经有自己常驻的一行（结果头上那排 chip），
                // 再写进「筛选」按钮标题就是同一件事说两遍，按钮还越变越长。
                filter.maxDurationSec?.let { sec ->
                    DURATION_CHOICES.firstOrNull { it.first == sec }?.second?.let(::add)
                }
            }.joinToString(" · ")

        /** 筛选把结果筛空了：这时空态要给的是「放宽条件」，不是「换个词」。 */
        val blockedByFilter: Boolean get() = !filter.isDefault

        /** 结果来自几个源——用来告诉用户「跨源」不是文案，是真的合并过。 */
        val sourceCount: Int get() = results.map { it.id.providerId }.distinct().size
    }

    /**
     * 结果墙的滚动位置。放在 VM 里：进详情会把搜索页整棵移出组合，
     * 状态留在 composable 里就跟着没了，返回后用户又得从头往下翻。
     */
    internal val gridState = LazyGridState()

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var job: Job? = null

    private val sourceOrder: List<String> = hub.descriptors().map { it.id }

    /** 可搜索源：已启用、声明 SEARCH，按源注册顺序。分段条与单源搜索都以它为准。 */
    private val searchableScopes: List<SearchScopeOption> = hub.active()
        .filter { Capability.SEARCH in it.capabilities }
        .sortedBy { provider -> sourceOrder.indexOf(provider.id).let { if (it < 0) Int.MAX_VALUE else it } }
        .map { SearchScopeOption(it.id, it.displayName, it is FilterableSearch) }

    /** 上次的搜索范围只在首次加载设置时恢复一次，之后由用户操作驱动。 */
    private var scopeRestored = false

    init {
        _state.update { it.copy(scopes = searchableScopes) }
        refreshSuggestions()
    }

    /** 筛选面板开合。状态放在 VM 里，重建结果区不会丢。 */
    fun setFilterPanelOpen(open: Boolean) {
        Diag.log("search", "panelOpen=$open")
        _state.update { it.copy(filterPanelOpen = open) }
    }

    /**
     * 切换搜索范围。
     *
     * 这不是本地过滤：选某个源后按该源独立搜索、独立分页（[ProviderHub.searchIn]），
     * 否则只能看到跨源聚合页里的几条、也翻不到该源的底。范围会持久化，下次进来保持。
     * 已有检索词时立即按新范围重搜；输入框为空时只切换，等用户输入。
     */
    fun setScope(providerId: String?) {
        if (_state.value.sourceFilter == providerId) return
        _state.update { it.copy(sourceFilter = providerId) }
        viewModelScope.launch { store.setSearchScope(providerId) }
        val query = _state.value.effectiveQuery.ifBlank { _state.value.query.trim() }
        if (query.isNotBlank()) {
            job?.cancel()
            job = viewModelScope.launch { submit(query) }
        }
    }

    /** 进页面先拉最近搜索（本地、瞬时）与热搜（网络、可失败），两者互不阻塞。 */
    fun refreshSuggestions() {
        viewModelScope.launch {
            store.load()
            val settings = store.settings.value
            val recent = settings.recentSearches
            // 配置可能在设置页刚改过，每次进页面都重新判定入口是否出现
            val savedScope = if (!scopeRestored) {
                scopeRestored = true
                settings.searchScopeProvider?.takeIf { id -> searchableScopes.any { it.id == id } }
            } else {
                null
            }
            _state.update {
                it.copy(
                    recent = recent,
                    aiAvailable = ai?.available == true,
                    sourceFilter = savedScope ?: it.sourceFilter,
                )
            }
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
            // AI 抽出的时长上限同时交给服务端：粗筛在服务端起效，本地再精修一次
            val filter = SearchFilter(
                maxDurationSec = intent?.maxDurationSec ?: _state.value.filter.maxDurationSec,
                sort = _state.value.filter.sort,
            )
            _state.update {
                it.copy(
                    aiLoading = false,
                    aiIntent = intent,
                    aiFallback = intent == null,
                    searched = true,
                    loading = true,
                    filter = filter,
                )
            }
            try {
                val page = fetchPage(query, page = 1, filter = filter)
                _state.update {
                    it.copy(
                        loading = false,
                        results = page.items,
                        hasMore = page.hasMore,
                        page = 1,
                        error = null,
                        effectiveQuery = query,
                        withinDuration = countWithin(page.items, filter),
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

    /**
     * 改时长档位。有上限就等于筛过一遍，所以直接重搜——
     * 不能只在本地过滤已有结果：一页只有二十条，本地筛完可能只剩三条，
     * 而服务端能给出整整一页符合条件的。
     */
    fun setDuration(maxSec: Int?) {
        Diag.log("search", "setDuration=$maxSec")
        val next = _state.value.filter.copy(maxDurationSec = maxSec)
        if (next == _state.value.filter) return
        _state.update { it.copy(filter = next) }
        resubmit()
    }

    fun setCategory(categoryId: Int?) {
        Diag.log("search", "setCategory=$categoryId")
        val next = _state.value.filter.copy(categoryId = categoryId)
        if (next == _state.value.filter) return
        _state.update { it.copy(filter = next) }
        resubmit()
    }

    fun setSort(sort: SearchSort) {
        Diag.log("search", "setSort=$sort")
        val next = _state.value.filter.copy(sort = sort)
        if (next == _state.value.filter) return
        _state.update { it.copy(filter = next) }
        resubmit()
    }

    /** 改筛选后的重搜：用当前实际检索词，没有就退回输入框内容。 */
    private fun resubmit() {
        val state = _state.value
        val query = state.effectiveQuery.ifBlank { state.query.trim() }
        if (query.isBlank()) return
        job?.cancel()
        job = viewModelScope.launch { submit(query) }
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
        // 翻页必须接着**实际检索词**往下翻：AI 把「想看点短的猫咪」改写成「猫」之后，
        // 第二页要是拿原话去请求，拼进来的就是另一个结果集的第 2 页。
        val query = snapshot.effectiveQuery.ifBlank { snapshot.query.trim() }
        if (query.isBlank()) return
        viewModelScope.launch {
            _state.update { it.copy(loadingMore = true) }
            try {
                val next = fetchPage(query, snapshot.page + 1, snapshot.filter)
                _state.update { current ->
                    current.copy(
                        loadingMore = false,
                        results = (current.results + next.items).distinctBy { it.id.toString() },
                        hasMore = next.hasMore,
                        page = current.page + 1,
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

    /** 结果里有多少条落在时长上限内；时长未知的条目算满足（不知道就不冤枉它）。 */
    private fun countWithin(items: List<MediaItem>, filter: SearchFilter): Int {
        val limit = filter.maxDurationSec ?: return items.size
        return items.count { item ->
            val sec = (item.durationMs ?: 0) / 1000
            sec <= 0 || sec <= limit
        }
    }

    /** 按当前搜索范围取一页：全部源走跨源聚合，单源走该源自己的分页。 */
    private suspend fun fetchPage(query: String, page: Int, filter: SearchFilter): ProviderHub.SearchPage =
        _state.value.sourceFilter?.let { scope -> hub.searchIn(scope, query, page, filter) }
            ?: hub.searchPaged(query, page, filter)

    private suspend fun submit(query: String) {
        _state.update { it.copy(loading = true, searched = true, error = null) }
        val filter = _state.value.filter
        try {
            val page = fetchPage(query, page = 1, filter = filter)
            _state.update {
                it.copy(
                    loading = false,
                    results = page.items,
                    hasMore = page.hasMore,
                    page = 1,
                    error = null,
                    effectiveQuery = query,
                    // 改档位重搜也走这条路，所以这里必须一起算：
                    // 只在 AI 那支更新的话，用户改完档位看到的还是上一轮的数字
                    withinDuration = countWithin(page.items, filter),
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

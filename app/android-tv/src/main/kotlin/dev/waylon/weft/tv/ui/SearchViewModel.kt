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
        /** 墙上已有结果时改筛选的后台刷新：不拆结果墙、不销毁筛选行，只在顶部给"正在刷新"。 */
        val refreshing: Boolean = false,
        val results: List<MediaItem> = emptyList(),
        val searched: Boolean = false,
        val error: String? = null,
        /** 当前已加载结果里各源的条数，用于源分段上的数字；是"这一页/已翻页"的分布，不是全量总数。 */
        val sourceCounts: Map<String, Int> = emptyMap(),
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

        /**
         * 排序 / 时长这类服务端筛选只在「当前结果来自单一可筛选源」时出现：
         * - 明确选中某个源：该源支持才显示（真实的 A站不支持，就不摆点了没反应的选项）；
         * - 全部源：只有当可搜索源本身就只有一个（聚合即单源）时才显示。
         *
         * 多源聚合时不摆 B站专属筛选：同一结果流里只有 B站被排序 / 过滤、其他源原样混入，
         * 口径不一致，还会让多源应用看起来只围着 B站转。
         */
        val filterSupported: Boolean
            get() {
                val scope = sourceFilter
                return if (scope != null) {
                    scopes.firstOrNull { it.id == scope }?.filterable == true
                } else {
                    scopes.size == 1 && scopes.first().filterable
                }
            }

        /** 「20 分钟以内 · 动画」这类约束摘要，没有约束时为 null。 */
        val aiSummary: String? get() = IntentFilter.describe(aiIntent)

        /**
         * 已生效筛选的一句话：「番剧 · 最多播放 · 10 分内」，没有条件时为空串。
         * 结果头、空态、筛选按钮共用这一份：以前三处各拼一次，改文案必然漏一处。
         */
        val filterSummary: String
            get() = buildList {
                // 排序不写进摘要：它有自己常驻的一行 chip，再写进空态文案是同一件事说两遍。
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

    /**
     * 「用户显式发起一次关键词搜索」的序号：回车 / 点最近词 / 点热搜 / AI 搜索时自增。
     * 搜索页据此在结果落地后把遥控器焦点送到结果墙。输入防抖、切源、改筛选不自增——
     * 打字中、连续切源、调筛选时不该被抢焦点。
     */
    private val _submitSeq = MutableStateFlow(0)
    val submitSeq: StateFlow<Int> = _submitSeq.asStateFlow()

    /** 第一页查询（输入防抖 / 回车 / 切源 / 改筛选 / AI）共用一个 Job，新查询取代旧查询。 */
    private var searchJob: Job? = null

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

    /**
     * 切换搜索范围。
     *
     * 这不是本地过滤：选某个源后按该源独立搜索、独立分页（[ProviderHub.searchIn]），
     * 否则只能看到跨源聚合页里的几条、也翻不到该源的底。范围会持久化，下次进来保持。
     * 已有检索词时立即按新范围重搜；输入框为空时只切换，等用户输入。
     *
     * 切源是一次全新查询：立刻清空旧源结果并进入加载态。否则新源慢 / 失败 / 被取消时，
     * 墙上还挂着上一个源的卡片，用户会以为"点了没反应、还是那些结果"（真机复现）。
     */
    fun setScope(providerId: String?) {
        if (_state.value.sourceFilter == providerId) return
        Diag.log("search", "setScope -> $providerId")
        _state.update { it.copy(sourceFilter = providerId) }
        viewModelScope.launch { store.setSearchScope(providerId) }
        val query = _state.value.effectiveQuery.ifBlank { _state.value.query.trim() }
        if (query.isNotBlank()) {
            searchJob?.cancel()
            _state.update {
                it.copy(
                    loading = true,
                    refreshing = false,
                    error = null,
                    results = emptyList(),
                    hasMore = false,
                    page = 1,
                    sourceCounts = emptyMap(),
                )
            }
            searchJob = viewModelScope.launch { submit(query, keepResults = false) }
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
        searchJob?.cancel()
        if (query.isBlank()) {
            _state.update {
                it.copy(
                    loading = false,
                    refreshing = false,
                    results = emptyList(),
                    searched = false,
                    error = null,
                    hasMore = false,
                    page = 1,
                    sourceCounts = emptyMap(),
                )
            }
            return
        }
        searchJob = viewModelScope.launch {
            // 遥控器输入很慢，输入法每敲一个字就搜一次没必要，450ms 足够合并
            delay(450)
            submit(query)
        }
    }

    fun submitQuery() {
        val query = _state.value.query
        if (query.isBlank()) return
        searchJob?.cancel()
        // 手动回车视为「我要按关键词搜」，把上一轮的 AI 约束清掉
        _state.update { it.copy(aiIntent = null, aiFallback = false, aiLoading = false) }
        _submitSeq.value++
        searchJob = viewModelScope.launch { submit(query) }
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
        searchJob?.cancel()
        _submitSeq.value++
        searchJob = viewModelScope.launch {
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
                    filter = filter,
                )
            }
            // 加载 / 错误 / 源计数 / 最近搜索统一走 submit；最近词记用户原句，不记 AI 改写词。
            submit(query, keepResults = false, recentKeyword = raw)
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

    fun setSort(sort: SearchSort) {
        Diag.log("search", "setSort=$sort")
        val next = _state.value.filter.copy(sort = sort)
        if (next == _state.value.filter) return
        _state.update { it.copy(filter = next) }
        resubmit()
    }

    /** 空结果页「清除筛选并重搜」：排序 / 时长一次复位，只发一次请求。 */
    fun resetFilters() {
        val next = _state.value.filter.copy(
            sort = SearchSort.Relevance,
            maxDurationSec = null,
        )
        if (next == _state.value.filter) return
        _state.update { it.copy(filter = next) }
        resubmit()
    }

    /**
     * 改筛选（排序 / 分区 / 时长）后的重搜：用当前实际检索词，没有就退回输入框内容。
     * 保留墙上旧结果并走 [refreshing]：筛选行不被销毁，遥控器焦点不会跳到左侧导航。
     */
    private fun resubmit() {
        val state = _state.value
        val query = state.effectiveQuery.ifBlank { state.query.trim() }
        if (query.isBlank()) return
        searchJob?.cancel()
        searchJob = viewModelScope.launch { submit(query, keepResults = true) }
    }

    /** 有旧结果时改筛选失败，顶部错误条上的「重试」：仍保留旧结果，按当前条件重发。 */
    fun retryFilter() = resubmit()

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
        searchJob?.cancel()
        _submitSeq.value++
        searchJob = viewModelScope.launch { submit(trimmed) }
    }

    fun clearQuery() {
        searchJob?.cancel()
        _state.update {
            it.copy(
                query = "",
                loading = false,
                refreshing = false,
                results = emptyList(),
                searched = false,
                error = null,
                hasMore = false,
                page = 1,
                sourceCounts = emptyMap(),
            )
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
                    val merged = (current.results + next.items).distinctBy { it.id.toString() }
                    current.copy(
                        loadingMore = false,
                        results = merged,
                        sourceCounts = countBySource(merged),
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

    /**
     * 按当前搜索范围取一页：单源走该源自己的分页；全部源走跨源聚合。
     *
     * 多源聚合时强制用 [SearchFilter.Default]：排序 / 时长是 B站这类可筛选源的服务端能力，
     * 把它发给聚合查询只会让其中一个源被筛选、其他源原样返回，同一结果流口径不一致。
     * 只有「全部源」但实际仅一个可搜索源时，聚合就是单源，筛选照常下发。
     */
    private suspend fun fetchPage(query: String, page: Int, filter: SearchFilter): ProviderHub.SearchPage {
        val scope = _state.value.sourceFilter
        if (scope != null) return hub.searchIn(scope, query, page, filter)
        val singleFilterable = _state.value.scopes.size == 1 && _state.value.scopes.first().filterable
        return hub.searchPaged(query, page, if (singleFilterable) filter else SearchFilter.Default)
    }

    /**
     * 第一页查询。
     *
     * @param keepResults 改筛选时为 true：墙上旧结果先留着，用 [UiState.refreshing] 给顶部刷新态，
     *   结果墙和筛选行都不卸载，遥控器焦点不会丢；换词 / 切源 / 回车 / AI 为 false，清空旧结果走整页加载。
     * @param recentKeyword 记进「最近搜索」的词；AI 改写时传用户原句，普通搜索默认用实际检索词。
     */
    private suspend fun submit(
        query: String,
        keepResults: Boolean = false,
        recentKeyword: String? = null,
    ) {
        val keep = keepResults && _state.value.results.isNotEmpty()
        Diag.log("search", "submit scope=${_state.value.sourceFilter} q=$query keep=$keep")
        if (keep) {
            _state.update { it.copy(refreshing = true, error = null) }
        } else {
            _state.update {
                it.copy(
                    loading = true,
                    refreshing = false,
                    searched = true,
                    error = null,
                    results = emptyList(),
                    hasMore = false,
                    page = 1,
                    sourceCounts = emptyMap(),
                )
            }
        }
        val filter = _state.value.filter
        try {
            val page = fetchPage(query, page = 1, filter = filter)
            Diag.log("search", "submit ok items=${page.items.size} hasMore=${page.hasMore}")
            _state.update {
                it.copy(
                    loading = false,
                    refreshing = false,
                    results = page.items,
                    hasMore = page.hasMore,
                    page = 1,
                    error = null,
                    effectiveQuery = query,
                    // 改档位重搜也走这条路，所以这里必须一起算：
                    // 只在 AI 那支更新的话，用户改完档位看到的还是上一轮的数字
                    withinDuration = countWithin(page.items, filter),
                    sourceCounts = countBySource(page.items),
                )
            }
            // 只有真搜出东西才记进最近搜索：打错字留下的垃圾词不该反复出现
            if (page.items.isNotEmpty()) {
                store.pushRecentSearch(recentKeyword ?: query)
                _state.update { it.copy(recent = store.settings.value.recentSearches) }
            }
        } catch (cancel: CancellationException) {
            // 防抖 / 换词 / 切源 / 清空都会取消上一次请求，这不是失败，不能显示成错误
            Diag.log("search", "submit cancelled")
            _state.update { it.copy(loading = false, refreshing = false) }
            throw cancel
        } catch (error: Throwable) {
            // 搜索失败不能变成「没有结果」，否则用户会以为真的没有这部片。
            // 改筛选失败且墙上还有旧结果：保留旧结果，用顶部错误条提示，别把用户正在看的墙清空。
            Diag.log("search", "submit failed: ${error.message}")
            _state.update { current ->
                val message = error.toUserMessage()
                if (keep && current.results.isNotEmpty()) {
                    current.copy(loading = false, refreshing = false, error = message)
                } else {
                    current.copy(
                        loading = false,
                        refreshing = false,
                        results = emptyList(),
                        sourceCounts = emptyMap(),
                        error = message,
                    )
                }
            }
        }
    }

    /** 当前结果按源统计条数，顺序跟随源注册顺序；没有结果的源不出现在 map 里。 */
    private fun countBySource(items: List<MediaItem>): Map<String, Int> {
        val counts = LinkedHashMap<String, Int>()
        sourceOrder.forEach { counts[it] = 0 }
        items.forEach { item ->
            val id = item.id.providerId
            counts[id] = (counts[id] ?: 0) + 1
        }
        return counts.filterValues { it > 0 }
    }
}

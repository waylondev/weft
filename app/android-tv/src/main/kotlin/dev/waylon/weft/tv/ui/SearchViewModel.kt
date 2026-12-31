package dev.waylon.weft.tv.ui

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.waylon.weft.core.ai.IntentFilter
import dev.waylon.weft.core.ai.IntentParser
import dev.waylon.weft.core.ai.SearchIntent
import dev.waylon.weft.core.model.Capability
import dev.waylon.weft.core.model.ContentFailures
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.provider.FilterableSearch
import dev.waylon.weft.core.provider.ProviderHub
import dev.waylon.weft.core.provider.SearchDiscovery
import dev.waylon.weft.core.provider.SearchFilter
import dev.waylon.weft.core.provider.SearchSort
import dev.waylon.weft.core.store.WeftStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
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
/**
 * 搜索范围分段里的一个源。[filterable] 表示它认分区/排序/时长等服务端筛选；
 * [sorts] 是该源实测支持、可渲染的排序维度（不支持排序的源为空集，UI 不渲染排序条）。
 */
data class SearchScopeOption(
    val id: String,
    val name: String,
    val filterable: Boolean,
    val sorts: Set<SearchSort> = emptySet(),
)

class SearchViewModel(
    private val hub: ProviderHub,
    private val store: WeftStore,
    private val ai: IntentParser? = null,
) : ViewModel() {

    data class UiState(
        val query: String = "",
        val loading: Boolean = false,
        /**
         * 新一代首屏搜索已开启、但请求尚未落地（含输入防抖的 450ms 等待）。
         * 无结果时 UI 必须继续显示加载，不能把上一次的「没有找到」空态当成这次的终态；
         * 有旧结果时由顶部细进度条表达「正在更新」。[submit] 正式发起后由 loading/refreshing 接管。
         */
        val pending: Boolean = false,
        /** 墙上已有结果时改筛选的后台刷新：不拆结果墙、不销毁筛选行，只在顶部给"正在刷新"。 */
        val refreshing: Boolean = false,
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
        /** 分页加载更多失败：列表底部给「点击重试」，不弹框、不占顶部工具条。 */
        val loadMoreError: Boolean = false,
        val page: Int = 1,
        /** 可搜索的源（已启用且声明 SEARCH），按源注册顺序；范围分段只列这些。 */
        val scopes: List<SearchScopeOption> = emptyList(),
        /** 当前站点 providerId。搜索/排序时长/热搜都只属于这一个源；切站是显式换源，不做跨源融合。 */
        val sourceFilter: String = "",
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
        /** 服务端约束：时长区间档与排序。改它等于换一次查询，所以会重新搜。 */
        val filter: SearchFilter = SearchFilter.Default,
        /**
         * 一次性轻提示（如改排序后刷新失败）：UI 用系统 Toast 短暂展示后调 [consumeNotice] 清掉。
         * 不占布局、不抢遥控器焦点、不弹对话框；旧结果继续留在墙上。
         */
        val notice: String? = null,
    ) {
        /** 归一到界面上真正要画的那批。范围过滤已在请求层完成（单源独立搜索），这里只落 AI 约束。 */
        val visible: List<MediaItem>
            get() = IntentFilter.apply(results, aiIntent)

        /**
         * 排序 / 时长这类服务端筛选只在「当前站点支持」时出现：
         * 真实的 A站不支持，就不摆点了没反应的选项。单源搜索后口径天然一致，
         * 不再有「同一结果流里只有一个源被筛选」的问题。
         */
        val filterSupported: Boolean
            get() = scopes.firstOrNull { it.id == sourceFilter }?.filterable == true

        /**
         * 当前源实测支持的排序，按 [SearchSort.entries] 固定顺序返回（避免 Set 迭代序抖动）。
         * 排序条只渲染这些项；不支持排序的源为空，整条隐藏。
         */
        val availableSorts: List<SearchSort>
            get() {
                val supported = scopes.firstOrNull { it.id == sourceFilter }?.sorts ?: return emptyList()
                return SearchSort.entries.filter { it in supported }
            }

        /** 「20 分钟以内 · 动画」这类约束摘要，没有约束时为 null。 */
        val aiSummary: String? get() = IntentFilter.describe(aiIntent)

        /** 筛选把结果筛空了：这时空态要给的是「放宽条件」，不是「换个词」。 */
        val blockedByFilter: Boolean get() = !filter.isDefault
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

    /** 用户主动切换排序 / 筛选的次数：界面据此把结果墙滚回顶部（换新列表，不是加载更多）。 */
    private val _filterTick = MutableStateFlow(0)
    val filterTick: StateFlow<Int> = _filterTick.asStateFlow()

    /** 第一页查询（输入防抖 / 回车 / 切源 / 改筛选 / AI）共用一个 Job，新查询取代旧查询。 */
    private var searchJob: Job? = null

    /** 分页加载更多的 Job：换词 / 切源 / 重置时与首屏查询一起取消，旧页晚到也不得并入新结果。 */
    private var moreJob: Job? = null

    private val sourceOrder: List<String> = hub.descriptors().map { it.id }

    /**
     * 每个源各自记住排序 / 时长档位。
     *
     * A站这类不支持服务端筛选的源恒为 [SearchFilter.Default]；从 B站切过去时不能把
     * B站的时长区间档带过去（筛选行都隐藏了，后台却带着参数、还挂着时长摘要），
     * 切回 B站再恢复它上次选的档位。
     */
    private val filtersBySource = HashMap<String, SearchFilter>()

    /**
     * 每个源「上一次真正请求成功」的筛选。改排序是先改选中态再发请求，
     * 一旦失败，高亮必须回退到这里，否则排序条显示的是新排序、墙上却是旧排序的数据。
     */
    private val appliedFiltersBySource = HashMap<String, SearchFilter>()

    /**
     * 可搜索源：已启用、声明 SEARCH，按源注册顺序。单源搜索、筛选能力与热搜都以它为准。
     *
     * 刻意每次实时计算而不是 init 快照：源管理里新开/关闭源后，常驻的搜索 VM 必须立刻认到
     * 新作用域，否则要重启 App 才能搜到刚打开的源，首页全局切站也会被旧列表挡掉。
     */
    private fun searchableScopes(): List<SearchScopeOption> = hub.active()
        .filter { Capability.SEARCH in it.capabilities }
        .sortedBy { provider -> sourceOrder.indexOf(provider.id).let { if (it < 0) Int.MAX_VALUE else it } }
        .map { provider ->
            SearchScopeOption(
                id = provider.id,
                name = provider.displayName,
                filterable = provider is FilterableSearch,
                sorts = (provider as? FilterableSearch)?.supportedSorts ?: emptySet(),
            )
        }

    init {
        val initialScopes = searchableScopes()
        val initialScope = initialScopes.firstOrNull()?.id.orEmpty()
        _state.update { it.copy(scopes = initialScopes, sourceFilter = initialScope) }
        loadHotFor(initialScope)
        // 当前站点与首页共享、跨会话记忆：首页左上角切站写同一个设置，
        // 两个常驻 VM 通过 store 流互相同步；从未选过（null）时不覆盖默认第一个源。
        viewModelScope.launch {
            store.settings
                .map { it.searchScopeProvider }
                .distinctUntilChanged()
                .collect { saved ->
                    val id = saved?.takeIf { candidate -> searchableScopes().any { it.id == candidate } }
                        ?: return@collect
                    switchScope(id, persist = false)
                }
        }
        // 源开关变化（源管理）后实时增减搜索作用域；当前源被关掉时回退第一个可用源，
        // 避免搜索页一直停在已禁用/不可搜索的源上。
        viewModelScope.launch {
            store.settings
                .map { it.enabledProviderIds }
                .distinctUntilChanged()
                .collect { refreshScopes() }
        }
        refreshSuggestions()
    }

    /** 重新计算可搜索源列表；当前站点失效时回退第一个可用源并换热搜，不清空已有结果墙。 */
    private fun refreshScopes() {
        val latest = searchableScopes()
        val current = _state.value.sourceFilter
        val nextFilter = if (latest.any { it.id == current }) current else latest.firstOrNull()?.id.orEmpty()
        _state.update { it.copy(scopes = latest, sourceFilter = nextFilter) }
        if (nextFilter != current) loadHotFor(nextFilter)
    }

    /**
     * 切换当前搜索站点（首页左上角全局站点切换器走这里；搜索页本身不再放切换入口）。
     *
     * 这不是本地过滤：选某个源后按该源独立搜索、独立分页（[ProviderHub.searchIn]），
     * 否则只能看到跨源聚合页里的几条、也翻不到该源的底。选择会持久化，首页与下次进入共享。
     * 已有检索词时立即按新站点重搜；输入框为空时只切换，等用户输入。
     *
     * 切站是一次全新查询：立刻清空旧源结果并进入加载态。否则新源慢 / 失败 / 被取消时，
     * 墙上还挂着上一个源的卡片，用户会以为"点了没反应、还是那些结果"（真机复现）。
     */
    fun setScope(providerId: String) = switchScope(providerId, persist = true)

    /**
     * @param persist 用户主动切换为 true：写回设置；由 store 流回灌的外部切换为 false，避免重复写。
     */
    private fun switchScope(providerId: String, persist: Boolean) {
        if (providerId == _state.value.sourceFilter) return
        val scopes = searchableScopes()
        val scope = scopes.firstOrNull { it.id == providerId } ?: return
        Diag.log("search", "setScope -> $providerId persist=$persist")
        // 切站同时切换该源自己的筛选条件：不可筛选源拿到 Default，可筛选源恢复其上次档位；
        // 若记忆的排序不在该源实测能力集合内（能力收窄/旧版本残留），归一到综合，不把无效参数发出去。
        val remembered = filtersBySource[providerId] ?: SearchFilter.Default
        val targetFilter = if (remembered.sort in scope.sorts) remembered else SearchFilter.Default
        _state.update { it.copy(sourceFilter = providerId, filter = targetFilter) }
        if (persist) viewModelScope.launch { store.setSearchScope(providerId) }
        loadHotFor(providerId)
        val query = _state.value.effectiveQuery.ifBlank { _state.value.query.trim() }
        if (query.isNotBlank()) {
            val gen = beginSearch()
            _state.update {
                it.copy(
                    loading = true,
                    refreshing = false,
                    error = null,
                    results = emptyList(),
                    hasMore = false,
                    page = 1,
                )
            }
            searchJob = viewModelScope.launch { submit(query, keepResults = false, gen = gen) }
        }
    }

    /** 热搜只取当前站点；该源不支持热搜时给空列表，不做跨源聚合。 */
    private var hotJob: Job? = null
    private fun loadHotFor(providerId: String) {
        hotJob?.cancel()
        hotJob = viewModelScope.launch {
            _state.update { it.copy(hotLoading = true) }
            val hot = runCatching {
                (hub.provider(providerId) as? SearchDiscovery)?.hotKeywords(12)
            }.getOrNull().orEmpty()
            _state.update { it.copy(hot = hot, hotLoading = false) }
        }
    }

    /** 进页面先拉最近搜索（本地、瞬时）；热搜由 [loadHotFor] 按当前站点加载。 */
    fun refreshSuggestions() {
        viewModelScope.launch {
            store.load()
            val settings = store.settings.value
            _state.update {
                it.copy(
                    recent = settings.recentSearches,
                    aiAvailable = ai?.available == true,
                )
            }
        }
    }

    fun onQueryChange(query: String) {
        _state.update { it.copy(query = query) }
        if (query.isBlank()) {
            // 清空：作废在途搜索（含防抖等待）与分页，并让其迟到写回全部失效。
            searchJob?.cancel()
            moreJob?.cancel()
            searchGeneration++
            _state.update {
                it.copy(
                    loading = false,
                    pending = false,
                    refreshing = false,
                    results = emptyList(),
                    searched = false,
                    error = null,
                    hasMore = false,
                    page = 1,
                    loadingMore = false,
                    loadMoreError = false,
                )
            }
            return
        }
        val gen = beginSearch()
        searchJob = viewModelScope.launch {
            // 遥控器输入很慢，输入法每敲一个字就搜一次没必要，450ms 足够合并。
            // 代际在防抖等待前就已开启：等待期间旧请求的取消写回不会把 loading 清掉。
            delay(450)
            // 打字中的自动搜索保留旧墙：有结果时走顶部刷新条，不卸载网格、不丢焦点；
            // 首次搜索墙上为空时，submit 内部会自动退化为整页加载。
            submit(query, keepResults = true, gen = gen)
        }
    }

    fun submitQuery() {
        val query = _state.value.query.trim()
        if (query.isBlank()) return
        val s = _state.value
        // 手动回车的固定副作用：清掉上一轮 AI 约束。AI 的秒级时长是本地过滤，
        // 清掉后同一批网络结果直接放开，不必为此重发一次请求。
        _state.update { it.copy(aiIntent = null, aiFallback = false, aiLoading = false) }
        // 同词结果已在墙上、也不在加载：遥控器回车 / IME 搜索键的重复触发不再发网络请求。
        // B站搜索对短时间重复请求很敏感（会回 v_voucher 软风控），而全新提交还会先清空旧结果，
        // 于是「第一次其实搜到了，再按一次搜索反而整页报错」。
        val sameWordOnWall = s.results.isNotEmpty() &&
            !s.loading && !s.refreshing && s.effectiveQuery == query
        if (sameWordOnWall) return
        val gen = beginSearch()
        _submitSeq.value++
        searchJob = viewModelScope.launch { submit(query, gen = gen) }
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
        val gen = beginSearch()
        _submitSeq.value++
        searchJob = viewModelScope.launch {
            _state.update { it.copy(aiLoading = true, error = null, aiFallback = false) }
            val intent = runCatching { parser.parse(raw) }.getOrNull()?.takeIf { it.isUsable }
            val query = intent?.keywords ?: raw
            // AI 的秒级时长约束只交给 IntentFilter 在本地精确过滤；用户手动选的排序原样保留。
            _state.update {
                it.copy(
                    aiLoading = false,
                    aiIntent = intent,
                    aiFallback = intent == null,
                    searched = true,
                )
            }
            // 加载 / 错误 / 源计数 / 最近搜索统一走 submit；最近词记用户原句，不记 AI 改写词。
            submit(query, keepResults = false, recentKeyword = raw, gen = gen)
        }
    }

    fun setSort(sort: SearchSort) {
        // 能力门控：UI 只渲染 supportedSorts，这里再挡一层，避免不支持的排序被下发。
        if (sort !in _state.value.availableSorts) return
        Diag.log("search", "setSort=$sort")
        val next = _state.value.filter.copy(sort = sort)
        if (next == _state.value.filter) return
        commitFilter(next)
        // 排序是重新加载的一批结果：通知列表回到顶部，避免停在旧结果的滚动位置。
        _filterTick.value++
        resubmit()
    }

    /** 空结果页「清除筛选并重搜」：排序复位为综合，只发一次请求。 */
    fun resetFilters() {
        val next = _state.value.filter.copy(sort = SearchSort.Relevance)
        if (next == _state.value.filter) return
        commitFilter(next)
        _filterTick.value++
        resubmit()
    }

    /** 提交当前源的筛选条件，并按源记住，切走再切回不丢。 */
    private fun commitFilter(next: SearchFilter) {
        _state.update { it.copy(filter = next) }
        filtersBySource[_state.value.sourceFilter] = next
    }

    /**
     * 改筛选（排序 / 分区）后的重搜：用当前实际检索词，没有就退回输入框内容。
     * 保留墙上旧结果并走 [refreshing]：排序控件不被销毁，遥控器焦点不会跳到左侧导航。
     */
    private fun resubmit() {
        val state = _state.value
        val query = state.effectiveQuery.ifBlank { state.query.trim() }
        if (query.isBlank()) return
        val gen = beginSearch()
        searchJob = viewModelScope.launch { submit(query, keepResults = true, gen = gen) }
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
        val gen = beginSearch()
        _submitSeq.value++
        searchJob = viewModelScope.launch { submit(trimmed, gen = gen) }
    }

    /** 清除按钮 / 首页新搜索入口：连关键词一起清空，结果墙回顶。 */
    fun clearQuery() = resetSearch(keepQuery = false)

    /**
     * 结果态按返回：退回「最近搜索 + 大家都在搜」发现页，但保留输入框里的关键词，
     * 方便改一两个字重搜。再按一次返回才由根导航回首页。
     */
    fun backToDiscovery() = resetSearch(keepQuery = true)

    /** 从首页点搜索进入：开一轮全新搜索（清空上轮结果与关键词），结果墙回到顶部。 */
    fun openFreshSearch() = resetSearch(keepQuery = false)

    private fun resetSearch(keepQuery: Boolean) {
        searchJob?.cancel()
        moreJob?.cancel()
        searchGeneration++
        _state.update {
            it.copy(
                query = if (keepQuery) it.query else "",
                loading = false,
                pending = false,
                refreshing = false,
                results = emptyList(),
                searched = false,
                error = null,
                hasMore = false,
                page = 1,
                loadingMore = false,
                loadMoreError = false,
                aiIntent = null,
                aiFallback = false,
                aiLoading = false,
            )
        }
        viewModelScope.launch { gridState.scrollToItem(0) }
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

    /**
     * 搜索代际：每次发起新搜索（防抖、换词、切源、改筛选、点词）都自增。
     * 旧请求被取消后，它迟到的成功 / 失败 / 取消写回必须按代际丢弃，否则旧协程会把新请求的
     * loading 覆盖回 false；慢源（如 PeerTube）上就会先闪一下「没有内容」，一两秒后结果才到，
     * 中间还没有 loading（真机实测）。
     */
    private var searchGeneration = 0

    /**
     * 取消上一轮首屏搜索与分页并开启新一代，返回新代际；调用方把它传给 [submit] / [loadMore]
     * 做写回校验。同时复位 AI 解析态：普通搜索（打字 / 回车 / 切源）取代正在进行的 AI 解析时，
     * 不能让「AI 理解中」残留在界面上（[submitWithAi] 随后会自己重新置 true）。
     */
    private fun beginSearch(): Int {
        searchJob?.cancel()
        moreJob?.cancel()
        // 旧分页已随 moreJob 取消，同步清掉尾部状态：避免新首屏期间残留「加载更多」转圈，
        // 或 loadingMore 卡住把后续分页永久挡在守卫外。
        // 代际开启的同一刻就进入 pending：防抖等待 / 协程调度的空窗里，UI 也有明确忙态，
        // 不会把上一轮空结果或发现页误当成「已经搜完」。
        _state.update {
            it.copy(aiLoading = false, loadingMore = false, loadMoreError = false, pending = true)
        }
        return ++searchGeneration
    }

    /**
     * 加载下一页。分页只在结果已经有内容时出现，所以失败不回退成空页。
     *
     * 分页与首屏共用 [searchGeneration]：加载途中换词 / 切源 / 改筛选 / 重置会取消 [moreJob]
     * 并让代际自增，旧页即使晚到也按代际丢弃，绝不能把旧词 / 旧源的下一页 merge 进新结果墙。
     */
    fun loadMore() {
        val snapshot = _state.value
        if (snapshot.loadingMore || snapshot.loading || !snapshot.hasMore) return
        // 翻页必须接着**实际检索词**往下翻：AI 把「想看点短的猫咪」改写成「猫」之后，
        // 第二页要是拿原话去请求，拼进来的就是另一个结果集的第 2 页。
        val query = snapshot.effectiveQuery.ifBlank { snapshot.query.trim() }
        if (query.isBlank()) return
        val gen = searchGeneration
        moreJob?.cancel()
        moreJob = viewModelScope.launch {
            _state.update { it.copy(loadingMore = true, loadMoreError = false) }
            try {
                val next = fetchPage(query, snapshot.page + 1, snapshot.filter)
                // 等待期间已换词 / 切源 / 重置：本页属于上一代查询，整体丢弃，不碰新结果。
                if (gen != searchGeneration) return@launch
                _state.update { current ->
                    val merged = (current.results + next.items).distinctBy { it.id.toString() }
                    // 上游忽略页码、整页都是已见过的内容：再翻只会重复，直接判到底，
                    // 不拿「还有 hasMore」去无限请求同一批；不分页的源由 hasMore=false 兜底。
                    val duplicated = merged.size == current.results.size
                    current.copy(
                        loadingMore = false,
                        loadMoreError = false,
                        error = null,
                        results = merged,
                        hasMore = if (duplicated) false else next.hasMore,
                        page = current.page + 1,
                    )
                }
            } catch (cancel: CancellationException) {
                // 仅当代际仍是当前查询时才复位尾部状态；已被新一代取代时，复位会清掉新分页的 loading。
                if (gen == searchGeneration) {
                    _state.update { it.copy(loadingMore = false) }
                }
                throw cancel
            } catch (error: Throwable) {
                // 旧一代的失败同样丢弃；当前代失败才在列表底部给「点击重试」，TV 触底也会自动再试。
                if (gen != searchGeneration) return@launch
                _state.update { it.copy(loadingMore = false, loadMoreError = true) }
            }
        }
    }

    /**
     * 按当前站点取一页：始终走该源自己的搜索与分页（[ProviderHub.searchIn]）。
     *
     * 不做跨源融合：各源页码游标不同步（如 A站搜索上游不分页），融合会让「50 条就到底」、
     * 排序/时长只作用于一个源、风控互相拖累。用户要换源就显式切站，口径清晰。
     */
    private suspend fun fetchPage(query: String, page: Int, filter: SearchFilter): ProviderHub.SearchPage =
        hub.searchIn(_state.value.sourceFilter, query, page, filter)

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
        gen: Int,
    ) {
        val snapshot = _state.value
        // 防抖自动搜与随后的回车 / 点词可能用同一个词各发一次。第二次虽是全新提交，
        // 但墙上已有同词结果时不清空、走后台刷新；即便这次撞上风控，catch 也保留旧结果。
        val sameKeyword = snapshot.results.isNotEmpty() && snapshot.effectiveQuery == query
        val keep = (keepResults || sameKeyword) && snapshot.results.isNotEmpty()
        Diag.log("search", "submit scope=${_state.value.sourceFilter} q=$query keep=$keep same=$sameKeyword")
        if (keep) {
            _state.update {
                it.copy(refreshing = true, pending = false, error = null, loadMoreError = false)
            }
        } else {
            _state.update {
                it.copy(
                    loading = true,
                    refreshing = false,
                    pending = false,
                    searched = true,
                    error = null,
                    loadMoreError = false,
                    results = emptyList(),
                    hasMore = false,
                    page = 1,
                )
            }
        }
        val filter = _state.value.filter
        try {
            val page = fetchPage(query, page = 1, filter = filter)
            // 等待期间已发起更新一代搜索（防抖 / 回车 / 切源）：本代结果与最近词一律丢弃，
            // 绝不能用旧结果覆盖新请求的 loading 或结果墙。
            if (gen != searchGeneration) return
            Diag.log("search", "submit ok items=${page.items.size} hasMore=${page.hasMore}")
            _state.update {
                it.copy(
                    loading = false,
                    refreshing = false,
                    results = page.items,
                    hasMore = page.hasMore,
                    page = 1,
                    error = null,
                    loadMoreError = false,
                    effectiveQuery = query,
                )
            }
            // 这次筛选真正生效：作为该源失败回退的锚点。
            appliedFiltersBySource[snapshot.sourceFilter] = filter
            // 只有真搜出东西才记进最近搜索：打错字留下的垃圾词不该反复出现
            if (page.items.isNotEmpty()) {
                store.pushRecentSearch(recentKeyword ?: query)
                _state.update { it.copy(recent = store.settings.value.recentSearches) }
            }
        } catch (cancel: CancellationException) {
            // 防抖 / 换词 / 切源 / 清空都会取消上一次请求，这不是失败，不能显示成错误。
            // 只有仍是最新一代时才复位 loading；已被新一代接管时，写回会把新请求的 loading 清掉。
            Diag.log("search", "submit cancelled gen=$gen current=$searchGeneration")
            if (gen == searchGeneration) {
                _state.update { it.copy(loading = false, refreshing = false) }
            }
            throw cancel
        } catch (error: Throwable) {
            // 旧一代请求的失败直接丢弃：新一代可能正在加载，不能把它打成错误页或覆盖结果。
            if (gen != searchGeneration) return
            // 搜索失败不能变成「没有结果」，否则用户会以为真的没有这部片。
            // 改排序/筛选失败且墙上还有旧结果：保留旧结果，排序高亮回退到上一次成功项，
            // 只用一条瞬时 Toast 说明（不占布局、不弹框、不把用户正在看的墙清空）。
            Diag.log("search", "submit failed: ${error.message}")
            val message = ContentFailures.from(error).message
            _state.update { current ->
                if (keep && current.results.isNotEmpty()) {
                    val fallback = appliedFiltersBySource[current.sourceFilter]
                        ?: SearchFilter.Default
                    filtersBySource[current.sourceFilter] = fallback
                    current.copy(
                        loading = false,
                        refreshing = false,
                        error = message,
                        filter = fallback,
                        notice = message,
                    )
                } else {
                    current.copy(
                        loading = false,
                        refreshing = false,
                        results = emptyList(),
                        error = message,
                    )
                }
            }
        }
    }

    /** 消费一次性轻提示：Toast 展示后清空，避免重组时重复弹出。 */
    fun consumeNotice() {
        if (_state.value.notice == null) return
        _state.update { it.copy(notice = null) }
    }
}

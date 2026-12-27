package dev.waylon.weft.tv.ui

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.waylon.weft.core.model.FeedKeys
import dev.waylon.weft.core.model.FeedPage
import dev.waylon.weft.core.model.FeedSection
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.provider.ProviderHub
import dev.waylon.weft.core.store.WeftStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import dev.waylon.weft.tv.diag.Diag

class HomeViewModel(
    private val hub: ProviderHub,
    private val store: WeftStore,
) : ViewModel() {

    data class UiState(
        val loading: Boolean = true,
        /** 当前这一屏真正有内容的分区（已按"播过的"过滤）。 */
        val sections: List<FeedSection> = emptyList(),
        /**
         * 分区骨架：顺序与标题齐全，items 恒空。
         *
         * chip 行必须按它画：按 [sections] 画的话，还没取内容的分区会从 chip 上消失，
         * 用户看到"我明明有 8 个分区，怎么只剩 2 个"。
         */
        val tabs: List<FeedSection> = emptyList(),
        val continueWatching: List<MediaItem> = emptyList(),
        val activeSources: Int = 0,
        val error: String? = null,
        /** 正在续页的分区 key，内容墙尾部状态条用得到。 */
        val loadingMore: Set<String> = emptySet(),
        /** 正在取第一页的分区 key（切到哪个区才取哪个）。 */
        val loadingSections: Set<String> = emptySet(),
        /** 本轮没给出内容的源（显示名）。行级提示用，不是整页错误。 */
        val failedSources: List<String> = emptyList(),
        /**
         * 取到了、但上游确实一条都没有的分区 key。
         *
         * 不在这个集合里的空墙等于"没取到"（超时/抛错/被风控），
         * 两者对用户是两件事：一个是"这儿本来就没有"，一个是"网没通，再试一次"。
         */
        val emptyKeys: Set<String> = emptySet(),
        /** 一级页签：0 = 推荐，1 = 热门。 */
        val topTab: Int = 0,
        /** 「热门」里选中的分区 key；空表示还没选过，UI 取第一个。 */
        val hotKey: String = "",
        /** 源的显示名（源 id → 名字）：热门的分区表按源分组，分组头要人话。 */
        val sourceNames: Map<String, String> = emptyMap(),
    )

    /**
     * 每个分区各自的内容墙滚动位置。放在 VM 里而不是 Composable 里：
     * 进详情会把首页整棵移出组合，位置存在 composable 里就跟着没了，返回后永远回到顶部。
     */
    private val gridStates = mutableMapOf<String, LazyGridState>()

    fun gridState(key: String): LazyGridState = gridStates.getOrPut(key) { LazyGridState() }

    /** 切一级页签；切到「热门」时把默认分区的内容补上。 */
    fun selectTopTab(index: Int) {
        _state.update { it.copy(topTab = index) }
        if (index == 1) ensureSection(defaultHotKey())
    }

    /** 切「热门」里的分区：没取过就现取这一区。 */
    fun selectHotKey(key: String) {
        _state.update { it.copy(hotKey = key) }
        ensureSection(key)
    }

    /**
     * 播过的视频：首页各分区与续页都要按它过滤，见 [WatchedFilter]。
     *
     * 用 seenKeys 而不是"看完"：播过的已经在「继续观看」里，不该再占推荐位。
     */
    private fun seenKeys(): Set<String> = WatchedFilter.seenKeys(store.history.value)

    /**
     * 未经过滤的分区骨架（只有类别，内容由 [rawItems] 按需填）。
     * 过滤是展示层的事，必须留住原始数据：看完一条回到首页要能重新算，
     * 而不是把这一条从内存里永久删掉。
     */
    private var rawSections: List<FeedSection> = emptyList()

    /** 已经取到的分区内容（未过滤）。key 是带源前缀的分区 key。 */
    private val rawItems = mutableMapOf<String, List<MediaItem>>()

    /**
     * 用骨架 + 已取到的原始内容，重算"该给用户看什么"。
     *
     * 所有会影响展示的东西（看完一条、清历史、切源）最后都只调这一个函数，
     * 这样"过滤规则"只有一处，不会出现列表滤了、续页没滤的错位。
     */
    private fun publish() {
        val watched = seenKeys()
        val shown = rawSections.mapNotNull { section ->
            val left = WatchedFilter.visible(rawItems[section.key].orEmpty(), watched)
            if (left.isEmpty()) null else section.copy(items = left)
        }
        val history = store.history.value.take(12).map { it.toMediaItem() }
        _state.update {
            it.copy(
                sections = shown,
                tabs = rawSections,
                continueWatching = history,
                activeSources = hub.active().size,
                loadingSections = loadingKeys.toSet(),
                sourceNames = hub.descriptors().associate { it.id to it.displayName },
            )
        }
    }

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    /** 刷新可能在切换源时被连点几次，旧的那次必须停，否则两次快照会打架。 */
    private var refreshJob: Job? = null

    /** 每个分区已经翻到第几页，以及它还有没有下一页。滑到底才有意义，别提前打满。 */
    private val pageOf = mutableMapOf<String, Int>()
    private val hasMore = mutableMapOf<String, Boolean>()

    /** 正在取第一页的分区，防止切页签连点重复发请求。 */
    private val loadingKeys = mutableSetOf<String>()

    init {
        // 在「源管理」里关掉某个源之后，首页必须立刻只剩其余源的内容。
        // 之前只在进首页时刷一次，用户关掉 B 站再退回来，看到的仍是缓存里的 B 站分区。
        viewModelScope.launch {
            store.settings
                .map { it.enabledProviderIds }
                .distinctUntilChanged()
                .drop(1)
                .collect { ids ->
                    Diag.log("home", "sources changed -> $ids")
                    pageOf.clear()
                    hasMore.clear()
                    rawItems.clear()
                    refresh()
                }
        }
    }

    init {
        // 看完一条回到首页，它必须立刻从推荐里消失；不用等下一次手动刷新。
        viewModelScope.launch {
            store.history
                .map { WatchedFilter.seenKeys(it) }
                .distinctUntilChanged()
                .collect { watched ->
                    if (rawSections.isEmpty()) return@collect
                    publish()
                    if (watched.isEmpty()) Diag.log("home", "history cleared")
                }
        }
    }

    fun refresh() {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            _state.update {
                it.copy(loading = true, error = null, failedSources = emptyList(), emptyKeys = emptySet(), loadingSections = emptySet())
            }
            store.load()
            val catalog = hub.catalog()
            Diag.log("home", "enabled=" + hub.active().map { it.id } + " sections=" + catalog.size)
            if (catalog.isEmpty()) {
                // 源没有分区目录：退回"整页渲染"的老路径（第三方源仍走这条路）。
                refreshWholePage()
                return@launch
            }
            // 类别先上屏：这一步不发任何内容请求，所以点开首页就已经"有东西可点"。
            rawSections = HomeOrdering.sections(
                catalog.map { (_, providerId, ref) ->
                    FeedSection(
                        key = FeedKeys.scoped(providerId, ref.key),
                        title = ref.title,
                        items = emptyList(),
                        providerId = providerId,
                    )
                },
            )
            rawItems.clear()
            pageOf.clear()
            hasMore.clear()
            loadingKeys.clear()
            _state.update { it.copy(loading = false, sections = emptyList()) }
            publish()
            // 首屏只抓「推荐」这一区：一个内容请求，而不是九个。
            val first = rawSections.firstOrNull { HomeTabs.isRecommend(it) } ?: rawSections.firstOrNull()
            if (first != null) loadFirstPage(first.key)
            // 刷新后用户要看的还是他现在这一屏：热门里选着「直播」时刷新，
            // 只补推荐会把热门留在空墙上，文案还是"没取到这个分区"——那不是网络问题。
            selectedKey().takeIf { it.isNotEmpty() && it != first?.key }?.let { loadFirstPage(it) }
            finishLoading()
        }
    }

    /**
     * 进首页时调：已经有内容就什么都不做。
     *
     * 从详情/播放返回会重建 Home 组合，以前这里接的是 [refresh]，等于每次回来都把
     * 列表和已经翻过的页全丢回第一页，重取的那一次一旦超时就是"没取到这个分区"。
     */
    fun ensureHome() {
        if (rawSections.isEmpty()) refresh()
    }

    /** 一页内容落到内存里只有这一处：页号、"还有没有下一页"、原始条目必须一起更新。 */
    private fun applyPage(key: String, page: FeedPage, at: Int) {
        if (page.items.isEmpty()) return
        rawItems[key] = rawItems[key].orEmpty().let { old -> if (at <= 1) page.items else old + page.items }
        pageOf[key] = at
        hasMore[key] = page.nextPage != null
    }

    /** 取一个分区的第一页；空/失败则把这个源记进"没来"的那一行。 */
    private suspend fun loadFirstPage(key: String) {
        if (key.isBlank()) return
        val section = rawSections.firstOrNull { it.key == key } ?: return
        if (rawItems.containsKey(key) || key in loadingKeys) return
        loadingKeys += key
        _state.update { it.copy(loadingSections = loadingKeys.toSet()) }
        val page = hub.section(section.providerId, key, 1)
        loadingKeys -= key
        if (page == null) {
            // 没取到 ≠ 没有内容：文案必须说的是"网没通"，否则用户以为这个分区废了。
            markFailed(section.providerId)
            _state.update { it.copy(emptyKeys = it.emptyKeys - key) }
            Diag.log("home", "section $key failed")
        } else if (page.items.isEmpty()) {
            _state.update { it.copy(emptyKeys = it.emptyKeys + key) }
            Diag.log("home", "section $key empty")
        } else {
            _state.update { it.copy(emptyKeys = it.emptyKeys - key) }
            applyPage(key, page, at = 1)
        }
        publish()
    }

    /**
     * 取某个分区的第一页。切到哪个区才取哪个区，取过就留在内存里，来回切不再等。
     */
    fun ensureSection(key: String) {
        viewModelScope.launch { loadFirstPage(key) }
    }

    /**
     * 只重取这一屏的分区（空态里那颗「重试」）。
     *
     * 以前它接的是 [refresh]：整页刷新只抓「推荐」一区，于是在直播区点重试，
     * 九秒里画面一动不动——用户的原话是"点了像坏了"。这里把这一区的缓存清掉再取，
     * loadingSections 立刻让它显示「正在加载…」。
     */
    fun retrySection(key: String) {
        if (key.isBlank()) return refresh()
        rawItems.remove(key)
        pageOf.remove(key)
        hasMore.remove(key)
        _state.update { it.copy(failedSources = emptyList(), emptyKeys = it.emptyKeys - key) }
        viewModelScope.launch { loadFirstPage(key) }
    }

    private fun displayName(providerId: String): String? =
        hub.descriptors().firstOrNull { it.id == providerId }?.displayName

    private fun markFailed(providerId: String) {
        val name = displayName(providerId) ?: return
        if (name in _state.value.failedSources) return
        _state.update { it.copy(failedSources = it.failedSources + name) }
    }

    /** 「热门」默认落在第一个真实分区上（推荐是一级页签，不算里头的一项）。 */
    private fun defaultHotKey(): String =
        rawSections.firstOrNull { !HomeTabs.isRecommend(it) }?.key.orEmpty()

    /** 当前这一屏该看的分区：推荐页签就是空串（推荐由 [refresh] 管），热门页签是选中的那一区。 */
    private fun selectedKey(): String =
        if (_state.value.topTab != 1) "" else _state.value.hotKey.ifBlank { defaultHotKey() }

    private fun finishLoading() {
        val shown = _state.value.sections
        val history = _state.value.continueWatching
        _state.update {
            it.copy(
                loading = false,
                activeSources = hub.active().size,
                // 整页空才说"哪里出了问题"；单个源挂了由 failedSources 那一行交代，
                // 不要用一条红字盖掉还能看的内容。
                error = when {
                    shown.isNotEmpty() || history.isNotEmpty() -> null
                    hub.active().isEmpty() -> "还没有启用任何内容源（或播单为空）。去「源管理」打开一个，或在「演示源」里先看片。"
                    else -> "内容源暂时没有响应，检查网络后重试。"
                },
            )
        }
    }

    /**
     * 老路径：源不给分区目录时，把它的 [home] 整页渲染出来。
     *
     * 逐源到达就渲染，一个源卡到超时不用让整页空等。
     */
    private suspend fun refreshWholePage() {
        var rendered: List<FeedSection> = emptyList()
        hub.homeUpdates().collect { progress ->
            rendered = stableMerge(rendered, progress.sections)
            progress.sections.forEach {
                pageOf.putIfAbsent(it.key, 1)
                hasMore.putIfAbsent(it.key, true)
                rawItems[it.key] = it.items
            }
            rawSections = rendered
            val deadNames = progress.failed.mapNotNull(::displayName)
            _state.update {
                it.copy(
                    loading = rendered.isEmpty() && !progress.done,
                    failedSources = deadNames,
                    error = null,
                )
            }
            publish()
        }
        _state.update { it.copy(loading = false) }
        finishLoading()
    }

    /**
     * 行位稳定合并：已经上屏的行保持原位，新到的行一律追加到尾部。
     *
     * 慢源如果按 provider 顺序插到前面，用户会看到整页往下跳一格——
     * 这正是"换页/换行一跳一跳"的来源。宁可把它放到末尾，也不动用户已经看住的位置。
     * 已经从新快照里消失的行（源关闭/行清空）照样移除，不留幽灵。
     */
    private fun stableMerge(old: List<FeedSection>, incoming: List<FeedSection>): List<FeedSection> {
        val byKey = incoming.associateBy { it.key }
        val kept = old.mapNotNull { byKey[it.key] }
        val seen = kept.mapTo(HashSet()) { it.key }
        return kept + incoming.filter { it.key !in seen }
    }

    /**
     * 内容墙滑到尾部时续上下一页。
     *
     * 这不是"把首屏容量做大"——首屏仍然只有一页，用户真滑到头才去要下一批，
     * 这样首屏快、内存省，而且能一直滑下去。
     */
    fun loadMore(sectionKey: String) {
        val section = rawSections.firstOrNull { it.key == sectionKey } ?: return
        val providerId = section.providerId.ifEmpty { return }
        if (!rawItems.containsKey(sectionKey)) return
        if (hasMore[sectionKey] == false) return
        if (sectionKey in _state.value.loadingMore) return
        var next = (pageOf[sectionKey] ?: 1) + 1
        _state.update { it.copy(loadingMore = it.loadingMore + sectionKey) }
        viewModelScope.launch {
            // 上游分页会重叠：热门第 2 页里常有一大半和第 1 页重复，去重后只剩个位数。
            // 只取一页会让"滑到底"变成"多出三四张卡"，看起来像卡住了。这里持续往后翻，
            // 直到凑够一批（或上游给不出下一页），最多补 4 页，避免拖长等待。
            val seen = rawItems[sectionKey].orEmpty().map { it.id.toString() }.toHashSet()
            val merged = ArrayList<MediaItem>()
            var more = true
            var fetched: Int? = null
            var tries = 0
            while (merged.size < 8 && more && tries < 4) {
                val page = hub.sectionPage(providerId, sectionKey, next)
                if (page == null) break
                fetched = next
                page.items.forEach { if (seen.add(it.id.toString())) merged.add(it) }
                more = page.nextPage != null
                tries++
                if (more) next += 1
            }
            if (fetched != null) {
                pageOf[sectionKey] = fetched
                rawItems[sectionKey] = rawItems[sectionKey].orEmpty() + merged
            }
            hasMore[sectionKey] = more
            Diag.log("home", "more $sectionKey page=$fetched +${merged.size} more=$more tries=$tries")
            _state.update { it.copy(loadingMore = it.loadingMore - sectionKey) }
            publish()
        }
    }
}

package dev.waylon.weft.tv.ui

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.waylon.weft.core.model.ContentFailure
import dev.waylon.weft.core.model.ContentFailures
import dev.waylon.weft.core.model.ContentState
import dev.waylon.weft.core.model.ContentStates
import dev.waylon.weft.core.model.EmptyReason
import dev.waylon.weft.core.model.FeedKeys
import dev.waylon.weft.core.model.FeedPage
import dev.waylon.weft.core.model.FeedSection
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.model.ProviderError
import dev.waylon.weft.core.provider.ProviderHub
import dev.waylon.weft.core.store.WeftStore
import dev.waylon.weft.provider.playlist.PlaylistProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import dev.waylon.weft.tv.diag.Diag

class HomeViewModel(
    private val hub: ProviderHub,
    private val store: WeftStore,
) : ViewModel() {

    data class UiState(
        val loading: Boolean = true,
        /** 当前这一屏真正有内容的分区。 */
        val sections: List<FeedSection> = emptyList(),
        /**
         * 分区骨架：顺序与标题齐全，items 恒空。
         *
         * chip 行必须按它画：按 [sections] 画的话，还没取内容的分区会从 chip 上消失，
         * 用户看到"我明明有 8 个分区，怎么只剩 2 个"。
         */
        val tabs: List<FeedSection> = emptyList(),
        val activeSources: Int = 0,
        /** 当前选中内容墙的首屏失败（含分类 / 文案 / 动作）；有内容或加载中为 null。 */
        val wallFailure: ContentFailure? = null,
        /** 一个可用源都没有：内容墙走「去配置」空态，而不是网络错误或无限加载。 */
        val unconfigured: Boolean = false,
        /** 正在续页的分区 key，内容墙尾部状态条用得到。 */
        val loadingMore: Set<String> = emptySet(),
        /** 续页失败/超时的分区 key：墙尾显示「加载失败，点此重试」，与「已经到底了」互斥。 */
        val loadMoreError: Set<String> = emptySet(),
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
        /**
         * 已经翻到上游给不出下一页的分区 key：墙尾据此说一句"到底了"。
         * 没有它，遥控器按到头什么都不发生，看起来就是"翻页坏了"。
         */
        val endedKeys: Set<String> = emptySet(),
        /** 选中的分区 key；空表示还没选过，UI 取当前源的第一个。 */
        val hotKey: String = "",
        /** 源的显示名（源 id → 名字）：分区行按源分组，分组要人话。 */
        val sourceNames: Map<String, String> = emptyMap(),
        /**
         * 当前站点（providerId）。首页分区、左上角源切换器与搜索页共用同一个持久化设置
         * （[WeftStore.searchScopeProvider]）：在首页切站，搜索也按这个站搜；反之亦然。
         */
        val activeProvider: String = "",
        /** 左上角源切换器：所有已启用源（id → 显示名），含分区尚未加载的整页型源。 */
        val sourceList: List<Pair<String, String>> = emptyList(),
        /** 正在用 home() 整页加载的源；加载中内容区显示“正在加载”，chip 行留等高占位。 */
        val loadingProvider: String? = null,
    )

    /**
     * 每个分区各自的内容墙滚动位置。放在 VM 里而不是 Composable 里：
     * 进详情会把首页整棵移出组合，位置存在 composable 里就跟着没了，返回后永远回到顶部。
     */
    private val gridStates = mutableMapOf<String, LazyGridState>()

    fun gridState(key: String): LazyGridState = gridStates.getOrPut(key) { LazyGridState() }

    /** 切分区：没取过就现取这一区。 */
    fun selectHotKey(key: String) {
        val providerId = rawSections.firstOrNull { it.key == key }?.providerId
        _state.update {
            it.copy(
                hotKey = key,
                // 切走就不该再挂着上一分区/上一源的失败：新区间加载中由统一 Loading 承接，
                // 避免 A 站内容已经出来，墙上还留着 Internet Archive 的重试。
                wallFailure = null,
                // 源健康行同理：它描述的是刚离开的那一区，切到新区后不能继续挂在墙上。
                failedSources = emptyList(),
                // 选了某源的分区，当前站点也跟到该源（分区行本就按源过滤，这里是兜底保持一致）。
                activeProvider = providerId?.takeIf { pid -> pid.isNotBlank() } ?: it.activeProvider,
            )
        }
        if (!providerId.isNullOrBlank() && providerId != store.settings.value.searchScopeProvider) {
            viewModelScope.launch { store.setSearchScope(providerId) }
        }
        ensureSection(key)
    }

    /**
     * 分区骨架（只有类别，内容由 [rawItems] 按需填）。
     *
     * 这里**不**做"播过的就不再出现"的过滤：榜单/热门/分区的排序是客观事实，
     * 用户刚看完的那条就该在它本来的位置上。续播入口在「我的 · 观看记录」里，
     * 不该靠从首页摘卡来实现。
     */
    private var rawSections: List<FeedSection> = emptyList()

    /** 已经取到的分区内容。key 是带源前缀的分区 key。 */
    private val rawItems = mutableMapOf<String, List<MediaItem>>()

    /**
     * 用骨架 + 已取到的内容，重算"该给用户看什么"。
     *
     * 所有会影响展示的东西（重试、切源、续页）最后都只调这一个函数，
     * 保证"看到的内容"和"页面状态"永远出自同一处。
     */
    private fun publish() {
        val shown = rawSections.mapNotNull { section ->
            // 不做任何"播过就摘掉"的过滤：榜单是客观排序，摘卡等于榜单在骗人。
            val items = rawItems[section.key].orEmpty()
            if (items.isEmpty()) null else section.copy(items = items)
        }
        _state.update {
            it.copy(
                sections = shown,
                tabs = rawSections,
                activeSources = hub.active().size,
                loadingSections = loadingKeys.toSet(),
                endedKeys = endHintKeys(),
                sourceNames = hub.descriptors().associate { it.id to it.displayName },
                sourceList = hub.active().map { it.id to it.displayName },
            )
        }
    }

    /**
     * 墙尾「已经到底了」只给真正可翻页的内容流。[hasMore] 为 false 同时承担两件事：
     * 「别再请求续页」（[loadMore] 的守卫）和「给一句到底提示」（UI 胶囊）。
     * 但整页型源（我的播单 / 演示源等 [VideoProvider.catalog] 为空）的 home() 是一次性
     * 入口网格，没有翻页语义——只有一张播单入口卡时弹「已经到底了」是噪音。
     * 这里只把这类源的 key 从提示集合剔除；[hasMore] 里的 false 原样保留，续页仍会提前返回。
     */
    private fun endHintKeys(): Set<String> {
        val homeOnlyProviderIds = rawSections
            .map { it.providerId }
            .distinct()
            .filter { pid -> hub.provider(pid)?.catalog().isNullOrEmpty() }
            .toSet()
        return hasMore.filterValues { !it }.keys.filter { key ->
            rawSections.firstOrNull { it.key == key }?.providerId !in homeOnlyProviderIds
        }.toSet()
    }

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    /**
     * 当前选中内容墙的统一状态：目录型分区与整页型源（播单 / 演示源等）共用同一份裁决，
     * UI 只消费 [ContentState]，不再各自拼 loading / error / empty 布尔。
     * 派生自 [UiState] 与已发布的分区内容，任何写点都不必手动维护它。
     */
    val wallState: StateFlow<ContentState<List<MediaItem>>> = _state
        .map { snapshot ->
            val key = snapshot.hotKey.ifBlank { snapshot.tabs.firstOrNull()?.key.orEmpty() }
            val items = snapshot.sections.firstOrNull { it.key == key }?.items.orEmpty()
            val emptyReason = when {
                snapshot.unconfigured -> EmptyReason.Unconfigured
                key.isNotBlank() && key in snapshot.emptyKeys -> EmptyReason.NoData
                else -> null
            }
            homeWallState(
                items = items,
                firstPageLoading = key.isNotBlank() && key in snapshot.loadingSections,
                failure = snapshot.wallFailure,
                emptyReason = emptyReason,
            )
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ContentState.Loading)

    /**
     * 右上角「我的」图标是否点亮：任一支持登录的源（当前仅 B站）已有本机凭证。
     * 多源时代码无需改 UI，只要有一个源登录就亮；登录 / 退出随 settings 流自动刷新。
     */
    private val _accountLoggedIn = MutableStateFlow(false)
    val accountLoggedIn: StateFlow<Boolean> = _accountLoggedIn.asStateFlow()

    /** 刷新可能在切换源时被连点几次，旧的那次必须停，否则两次快照会打架。 */
    private var refreshJob: Job? = null

    /** 每个分区已经翻到第几页，以及它还有没有下一页。滑到底才有意义，别提前打满。 */
    private val pageOf = mutableMapOf<String, Int>()
    private val hasMore = mutableMapOf<String, Boolean>()

    /** 正在取第一页的分区，防止切页签连点重复发请求。 */
    private val loadingKeys = mutableSetOf<String>()

    /** 整页型源 home() 的硬超时：与 ProviderHub.homeTimeoutMs 对齐，超时走错误态而非无限等。 */
    private val homeLoadTimeoutMs = 12_000L

    /**
     * 整页型源加载代际：每次整轮 refresh 或发起一次新的 home() 都自增。
     * 旧请求在网络返回后若代际已变（用户切源、或在加载途中关闭该源触发刷新），结果直接丢弃，
     * 不写分区/选中态，避免“已关闭的源被晚到的响应重新写回”。
     */
    private var homeGeneration = 0

    /**
     * 分区续页代际：[refresh] 整轮重建（清空 rawItems / 页码 / 到底标记）时自增并取消在途续页，
     * 旧分区的下一页晚到不得追加到新缓存，也不得覆盖新的页码与 hasMore。
     */
    private var moreGeneration = 0
    private var moreJob: Job? = null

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
        // 播单实例增删（在「源管理」添加 / 移除 M3U）不会改变源开关，上面的 enabledProviderIds
        // 监听收不到；而「我的播单」是 home() 用本地配置现算的整页源，首页又缓存了首屏，
        // 不单独失效就会出现「源管理里已删、返回首页仍是旧卡片，重启才更新」。
        viewModelScope.launch {
            store.settings
                .map { it.playlists }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    Diag.log("home", "playlists changed -> ${it.size}")
                    invalidateLocalHomeSource(PlaylistProvider.ID)
                }
        }
        // 订阅（CMS / TVBox）增删改不会改变 enabledProviderIds：订阅源是同一个 provider，
        // 首页类别行来自它的 catalog() 实时读 subscriptions。此前漏监听，添加后类别不重建，
        // 要杀进程冷启动才出现（真机复现：提示"去首页看看"，返回却只有旧类别）。
        // 与源开关一致：清掉分区缓存后整轮 refresh，保证 chip 与内容都按最新订阅重建。
        viewModelScope.launch {
            store.settings
                .map { it.subscriptions }
                .distinctUntilChanged()
                .drop(1)
                .collect { subs ->
                    Diag.log("home", "subscriptions changed -> ${subs.size}")
                    pageOf.clear()
                    hasMore.clear()
                    rawItems.clear()
                    refresh()
                }
        }
        // 右上角账号图标点亮：只看本机凭证是否存在，不发起网络请求。
        viewModelScope.launch {
            val accountIds = hub.accounts().map { it.first }.toSet()
            if (accountIds.isNotEmpty()) {
                store.settings.collect { settings ->
                    // 只统计「已启用」源的登录态：在源管理关掉某个源后，右上角多人图标随之熄灭。
                    val enabled = settings.enabledProviderIds
                    _accountLoggedIn.value = accountIds.any {
                        it in enabled && !settings.providerSessions[it].isNullOrBlank()
                    }
                }
            }
        }
    }

    init {
        // 当前站点与搜索页共享、跨会话记忆：搜索页切站写 store，首页这里回灌并切到该源第一区；
        // 首页切站走 [selectProvider] 写同一个 store，两个常驻 VM 不会各记一套。
        viewModelScope.launch {
            store.load()
            val saved = store.settings.value.searchScopeProvider
            if (!saved.isNullOrBlank()) _state.update { it.copy(activeProvider = saved) }
        }
        viewModelScope.launch {
            store.settings
                .map { it.searchScopeProvider }
                .distinctUntilChanged()
                .collect { saved ->
                    val id = saved?.takeIf { pid -> hub.active().any { it.id == pid } } ?: return@collect
                    if (id != _state.value.activeProvider) applyProvider(id, persist = false)
                }
        }
    }

    /**
     * 首页左上角切换站点：写共享设置（搜索页同步），并落到该源的第一个分区。
     * 源本身不是一屏内容，选完总得落在某一区上。
     */
    fun selectProvider(providerId: String) {
        val current = _state.value
        if (providerId == current.activeProvider) {
            // 已在该源：有分区就不重复请求；正在加载也不重复发；
            // 加载失败/为空（还没有分区）时再点一次当前源，允许重新加载。
            if (current.loadingProvider == providerId ||
                rawSections.any { it.providerId == providerId }
            ) {
                return
            }
        }
        viewModelScope.launch { store.setSearchScope(providerId) }
        applyProvider(providerId, persist = false)
    }

    /** 切换当前站点的本地状态与选中分区；[persist] 仅用于外部回灌时避免重复写 store。 */
    private fun applyProvider(providerId: String, persist: Boolean) {
        // 切源先清掉上一源的整页错误条、续页失败与源健康行：否则旧源（如持续超时的
        // Internet Archive）的「重试」会一直挂在新源内容墙上（真机复现：切到 A 站仍显示
        // Archive 重试）。分区级失败由新源自己的空态 + 重试承接。
        _state.update {
            it.copy(
                wallFailure = null,
                unconfigured = false,
                loadMoreError = emptySet(),
                failedSources = emptyList(),
            )
        }
        // 只允许落到已启用源；外部回灌/连点传到已关闭 id 时回退第一个可用源，避免状态指向禁用源。
        val active = hub.active()
        if (providerId !in active.map { it.id }.toSet()) {
            val fallback = active.firstOrNull()?.id
            if (fallback != null && fallback != providerId) applyProvider(fallback, persist)
            return
        }
        if (persist) viewModelScope.launch { store.setSearchScope(providerId) }
        _state.update { it.copy(activeProvider = providerId) }
        val catalog = hub.provider(providerId)?.catalog().orEmpty()
        if (catalog.isNotEmpty()) {
            // 目录型源（B 站/A 站/订阅）：分区骨架在 refresh 时已建好，取第一区即可。
            val first = rawSections.firstOrNull { it.providerId == providerId }
            if (first != null) {
                _state.update { it.copy(hotKey = first.key) }
                ensureSection(first.key)
            } else {
                // 骨架缺失（如刚在源管理启用）：整轮刷新会重建目录并加载当前源。
                refresh()
            }
        } else {
            // 整页型源（PeerTube/Archive/我的播单），或暂无目录的订阅：home() 一次取回。
            loadHomeProvider(providerId)
        }
    }

    /**
     * 整页型源的首屏加载：home() 一次返回多个分区和各自首屏，key 加源前缀后按源并入
     * [rawSections]，与目录型源共用 chip 行、内容墙和滚动位置缓存；其它源的骨架原样保留。
     *
     * 这类源没有 section() 续页，一次性内容直接标记“到底”，避免滚到底去调 sectionPage
     * 拿到 null 后误报加载失败。加载期间用一个不落库的占位 key 驱动分区级“正在加载”。
     */
    private fun loadHomeProvider(providerId: String) {
        if (providerId.isBlank()) return
        // 兜底：已在源管理关闭的整页型源不再加载，交回第一个启用源（正常路径在 refresh/applyProvider 已拦截）。
        if (hub.active().none { it.id == providerId }) {
            val fallback = hub.active().firstOrNull()?.id
            if (fallback != null) applyProvider(fallback, persist = false)
            return
        }
        val cached = rawSections.firstOrNull { it.providerId == providerId }
        if (cached != null) {
            _state.update {
                it.copy(activeProvider = providerId, hotKey = cached.key, loadingProvider = null)
            }
            publish()
            return
        }
        val placeholder = "$providerId/__home_loading__"
        // 同一整页源首屏已在加载（顶栏点击与 searchScope 回灌可能在同一帧各触发一次）：
        // placeholder 在协程结束前一直占用，直接复用，避免重复 home() 与重复写入。
        if (placeholder in loadingKeys) return
        loadingKeys += placeholder
        _state.update {
            it.copy(
                activeProvider = providerId,
                hotKey = placeholder,
                loadingProvider = providerId,
                wallFailure = null,
                emptyKeys = it.emptyKeys - placeholder,
            )
        }
        publish()
        val gen = ++homeGeneration
        viewModelScope.launch {
            // 超时 / 异常都转成领域失败，不能吞成 null 后被当成「空分区」；协程取消必须继续抛。
            var homeError: Throwable? = null
            val result = try {
                withTimeout(homeLoadTimeoutMs) { hub.provider(providerId)?.home() }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (t: Throwable) {
                homeError = t
                null
            }
            loadingKeys -= placeholder
            // 加载途中发生过整轮 refresh 或切到别的源：本次结果已过期，只清理自己的占位，绝不写状态。
            if (gen != homeGeneration) return@launch
            val name = displayName(providerId) ?: providerId
            when {
                result == null -> {
                    val failure = homeError?.let(ContentFailures::from)
                        ?: ContentFailures.from(ProviderError.Timeout("home timeout"))
                    _state.update {
                        it.copy(
                            loadingProvider = null,
                            hotKey = placeholder,
                            wallFailure = failure,
                            emptyKeys = it.emptyKeys - placeholder,
                        )
                    }
                    publish()
                }
                result.isEmpty() -> {
                    _state.update {
                        it.copy(
                            loadingProvider = null,
                            hotKey = placeholder,
                            wallFailure = null,
                            emptyKeys = it.emptyKeys + placeholder,
                        )
                    }
                    publish()
                }
                else -> {
                    val scoped = result.map { section ->
                        section.copy(
                            key = FeedKeys.scoped(providerId, FeedKeys.local(section.key).ifBlank { section.key }),
                            providerId = providerId,
                        )
                    }
                    scoped.forEach { section ->
                        pageOf.putIfAbsent(section.key, 1)
                        hasMore[section.key] = false
                        rawItems[section.key] = section.items
                    }
                    // 按源替换：只移除该源旧分区，保留其它源的骨架/缓存与滚动位置。
                    rawSections = rawSections.filterNot { it.providerId == providerId } + scoped
                    _state.update {
                        it.copy(
                            loadingProvider = null,
                            hotKey = scoped.first().key,
                            wallFailure = null,
                            emptyKeys = it.emptyKeys - placeholder,
                        )
                    }
                    publish()
                }
            }
        }
    }

    /**
     * 让某个「本地实例驱动的整页型源」（典型：我的播单，[PlaylistProvider.home] 用本地配置
     * 现算、不发网络）的首屏缓存失效。
     *
     * 只清该源的分区 / 条目 / 分页与加载占位，保留其它源的内容墙和滚动位置：
     * - 用户正停在该源：立即用最新本地配置重取 home()；
     * - 正在别的源：仅清缓存，下次切过去时 [loadHomeProvider] 现取，不打断当前浏览。
     *
     * 目录型源（B 站 / A 站 / 订阅）的分区骨架来自 catalog()，实例增删需要整轮 [refresh]
     * 重建，不走这里；当前只有播单是「home() 读本地实例列表」的整页源。
     */
    private fun invalidateLocalHomeSource(providerId: String) {
        val staleKeys = rawSections.filter { it.providerId == providerId }.map { it.key }
        if (staleKeys.isEmpty()) return
        rawSections = rawSections.filterNot { it.providerId == providerId }
        staleKeys.forEach { key ->
            rawItems.remove(key)
            pageOf.remove(key)
            hasMore.remove(key)
            loadingKeys.remove(key)
        }
        val activeHere = _state.value.activeProvider == providerId
        if (activeHere && hub.active().any { it.id == providerId }) {
            _state.update {
                it.copy(
                    hotKey = "",
                    loadingProvider = null,
                    wallFailure = null,
                    emptyKeys = it.emptyKeys - staleKeys.toSet(),
                )
            }
            loadHomeProvider(providerId)
        } else {
            publish()
        }
    }

    /**
     * 观看历史变化不再影响首页内容（榜单照实显示，不做摘卡），
     * 所以这里不再订阅 history——少一条会重排首页的隐式依赖。
     */

    fun refresh() {
        refreshJob?.cancel()
        moreJob?.cancel()
        // 整轮刷新会重建分区：让所有在途的整页型源 home() 结果与分区续页作废，防止旧响应晚到覆盖新状态。
        homeGeneration++
        moreGeneration++
        refreshJob = viewModelScope.launch {
            _state.update {
                it.copy(
                    loading = true,
                    wallFailure = null,
                    unconfigured = false,
                    failedSources = emptyList(),
                    emptyKeys = emptySet(),
                    loadingSections = emptySet(),
                    loadMoreError = emptySet(),
                    loadingProvider = null,
                )
            }
            store.load()
            val activeProviders = hub.active()
            val catalog = hub.catalog()
            Diag.log("home", "enabled=" + activeProviders.map { it.id } + " catalog=" + catalog.size)
            if (activeProviders.isEmpty()) {
                // 一个源都没启用：这是「未配置」而不是网络失败，内容墙走 Empty(Unconfigured)
                // 并由公共 StateHost 给「去配置」按钮，不转圈、不假装空、不造错误分类。
                _state.update {
                    it.copy(
                        loading = false,
                        loadingProvider = null,
                        unconfigured = true,
                        wallFailure = null,
                    )
                }
                return@launch
            }
            // 首屏只抓当前站点：当前站点失效（源被关）时回退第一个可用源，并纠正共享设置。
            // 必须用 hub.active()（已启用且有实例）校验：hub.provider(id) 会返回被禁用的注册源，
            // 不拦的话关闭当前整页型源后会把它的 home() 重新拉起（源“复活”、墙与 chip 错位）。
            val activeIds = activeProviders.map { it.id }.toSet()
            val preferredId = _state.value.activeProvider
                .ifBlank { store.settings.value.searchScopeProvider.orEmpty() }
                .takeIf { it in activeIds }
                ?: activeProviders.first().id
            val preferredProvider = hub.provider(preferredId)
            // 整页型源（我的播单 / 演示源 / Internet Archive 等无分区目录的源）：home() 一次取回，
            // 加载 / 失败 / 空态都由 loadHomeProvider 统一收尾，不再走多源聚合的旧整页路径。
            if (preferredProvider != null && preferredProvider.catalog().isEmpty()) {
                _state.update { it.copy(loading = false, wallFailure = null) }
                loadHomeProvider(preferredId)
                return@launch
            }
            // 目录型源（B站 / A站 / PeerTube / 订阅源）：类别骨架先上屏（不发内容请求），
            // 首屏只取当前源第一区，一个内容请求而不是二十个。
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
            _state.update {
                it.copy(
                    loading = false,
                    sections = emptyList(),
                    wallFailure = null,
                    unconfigured = false,
                )
            }
            publish()
            val first = rawSections.firstOrNull { it.providerId == preferredId }
                ?: rawSections.firstOrNull()
            if (first != null) {
                val current = rawSections.firstOrNull { it.key == _state.value.hotKey }
                if (current == null || current.providerId != first.providerId) {
                    _state.update { it.copy(hotKey = first.key, activeProvider = first.providerId) }
                    if (first.providerId != preferredId) {
                        viewModelScope.launch { store.setSearchScope(first.providerId) }
                    }
                }
                loadFirstPage(first.key)
            }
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

    /** 内容墙当前实际展示的分区 key，口径与 [wallState] 派生保持一致。 */
    private fun currentWallKey(): String =
        _state.value.hotKey.ifBlank { rawSections.firstOrNull()?.key.orEmpty() }

    /** 取一个分区的第一页；空/失败则把这个源记进"没来"的那一行。 */
    private suspend fun loadFirstPage(key: String) {
        if (key.isBlank()) return
        val section = rawSections.firstOrNull { it.key == key } ?: return
        if (rawItems.containsKey(key) || key in loadingKeys) return
        loadingKeys += key
        _state.update { it.copy(loadingSections = loadingKeys.toSet()) }
        val outcome = hub.section(section.providerId, key, 1)
        loadingKeys -= key
        // 网络往返期间用户可能已切到别的分区/源（真机复现：PeerTube 超时晚到，却把
        // 「暂时没有响应 + 重试」挂到刚切过去的「我的播单」页）。按 key 隔离：条目/空标记
        // 这类按分区存放的缓存照常落，全局展示态（墙错误 wallFailure、源健康行 failedSources）
        // 只在用户仍停在这个分区时才写，避免旧请求覆盖新墙。
        val stillOnThisKey = currentWallKey() == key
        when (outcome) {
            is ProviderHub.SectionResult.Page -> {
                val page = outcome.page
                if (page.items.isEmpty()) {
                    // 成功但上游确实没有：真空分区走 Empty，而不是「网络失败」。
                    _state.update {
                        it.copy(
                            emptyKeys = it.emptyKeys + key,
                            wallFailure = if (stillOnThisKey) null else it.wallFailure,
                        )
                    }
                    Diag.log("home", "section $key empty")
                } else {
                    // 内容真的到了，残留失败态让位（覆盖“切源命中缓存提前 return”之外的异步路径）。
                    _state.update {
                        it.copy(
                            emptyKeys = it.emptyKeys - key,
                            wallFailure = if (stillOnThisKey) null else it.wallFailure,
                        )
                    }
                    applyPage(key, page, at = 1)
                }
            }

            is ProviderHub.SectionResult.Failure -> {
                // 没取到 ≠ 没有内容：写统一失败态（分类 / 文案 / 重试动作），并保留源级健康行；
                // UI 不再把失败误判成空盒（真机复现：断网切 B站却显示「内容没取到」）。
                // 已离开该分区时只清它自己的空标记，绝不把旧源失败写到当前墙上。
                _state.update { it.copy(emptyKeys = it.emptyKeys - key) }
                if (stillOnThisKey) {
                    markFailed(section.providerId)
                    _state.update {
                        it.copy(wallFailure = ContentFailures.from(outcome.error))
                    }
                }
                Diag.log("home", "section $key failed (stillOnWall=$stillOnThisKey): ${outcome.error.message}")
            }

            ProviderHub.SectionResult.Unsupported -> {
                // 源不认识这个 key（分区下线 / 切源残留）：按空分区处理，不误导成断网重试。
                _state.update {
                    it.copy(
                        emptyKeys = it.emptyKeys + key,
                        wallFailure = if (stillOnThisKey) null else it.wallFailure,
                    )
                }
                Diag.log("home", "section $key unsupported")
            }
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
        _state.update {
            it.copy(
                failedSources = emptyList(),
                emptyKeys = it.emptyKeys - key,
                wallFailure = null,
            )
        }
        viewModelScope.launch { loadFirstPage(key) }
    }

    /**
     * 内容墙空态/错误态那颗「重试」：整页型源重新走 home()（它没有 section() 续页接口），
     * 目录型源重取当前分区；连当前 key 都没有时整页刷新。
     */
    fun retryCurrentSection() {
        val id = _state.value.activeProvider
        val isHomeSource = hub.provider(id)?.catalog()?.isEmpty() == true
        if (isHomeSource) {
            loadHomeProvider(id)
        } else {
            val key = _state.value.hotKey
            if (key.isNotBlank()) retrySection(key) else refresh()
        }
    }

    private fun displayName(providerId: String): String? =
        hub.descriptors().firstOrNull { it.id == providerId }?.displayName

    private fun markFailed(providerId: String) {
        val name = displayName(providerId) ?: return
        if (name in _state.value.failedSources) return
        _state.update { it.copy(failedSources = it.failedSources + name) }
    }

    /**
     * 默认落在第一枚 chip 上（B 站就是「推荐」）。
     *
     * 以前这里是"跳过推荐、取第一个真实分区"，因为推荐当时是另一个一级页签；
     * 现在推荐只是分区行里的第一枚，跳过它反而让默认落点跟视觉顺序不一致。
     */
    private fun defaultHotKey(): String = rawSections.firstOrNull()?.key.orEmpty()

    /** 当前选中的分区：没选过就是当前源的第一个。 */
    private fun selectedKey(): String =
        _state.value.hotKey.ifBlank { defaultHotKey() }

    private fun finishLoading() {
        val shown = _state.value.sections
        _state.update {
            it.copy(
                loading = false,
                activeSources = hub.active().size,
                // 整页失败由各取数路径（loadFirstPage / loadHomeProvider）写入 wallFailure，
                // 这里不预判：首区可能仍在途，提前写「无响应」会闪一下错误再被成功覆盖。
                // 有内容时保留源级弱提示；整页空时清空，避免与中央错误态同时出现两个重试。
                failedSources = if (shown.isNotEmpty()) it.failedSources else emptyList(),
            )
        }
    }

    /**
     * 内容墙滑到尾部时续上下一页。
     *
     * 这不是"把首屏容量做大"——首屏仍然只有一页，用户真滑到头才去要下一批，
     * 这样首屏快、内存省，而且能一直滑下去。
     */
    fun loadMore(sectionKey: String) {
        val section = rawSections.firstOrNull { it.key == sectionKey }
        if (section == null) { Diag.log("home", "loadMore $sectionKey 没有这一区"); return }
        val providerId = section.providerId
        if (providerId.isEmpty()) { Diag.log("home", "loadMore $sectionKey 源为空"); return }
        if (!rawItems.containsKey(sectionKey)) return
        if (hasMore[sectionKey] == false) { Diag.log("home", "loadMore $sectionKey 已到底"); return }
        if (sectionKey in _state.value.loadingMore) return
        var next = (pageOf[sectionKey] ?: 1) + 1
        Diag.log("home", "loadMore $sectionKey -> p$next n=${rawItems[sectionKey]?.size}")
        _state.update {
            it.copy(
                loadingMore = it.loadingMore + sectionKey,
                loadMoreError = it.loadMoreError - sectionKey,
            )
        }
        val gen = moreGeneration
        moreJob?.cancel()
        moreJob = viewModelScope.launch {
            var failed = false
            try {
            // 续页只看上游给的 nextPage：上游真分页就一直往下接（热门 pn、推荐 fresh_idx、
            // 搜索 page 都是真的），上游把页码当摆设（分区榜一张榜、newlist 忽略 pn）就停。
            // 这条契约留在 provider 侧，界面不认"第几页"，只认"还有没有下一页"。
            //
            // 另一个必须有的守卫：某一页一条新的都没有（全被 seen 挡掉），说明上游又给了同一批。
            // 这时候再往后翻只会重复拿同一批，把同样的卡往上拼就是用户看到的"滚动重复加载"，
            // 所以立刻判到底、只请求这一页，绝不空翻 4 次。
            val seen = rawItems[sectionKey].orEmpty().map { it.id.toString() }.toHashSet()
            val merged = ArrayList<MediaItem>()
            var more = true
            var fetched: Int? = null
            var tries = 0
            while (merged.size < 8 && more && tries < 4) {
                // 三态：成功（含空页）继续；失败保留墙尾重试；不支持续页则诚实判到底，不反复请求。
                val outcome = hub.sectionPage(providerId, sectionKey, next)
                val page = when (outcome) {
                    is ProviderHub.SectionResult.Page -> outcome.page
                    is ProviderHub.SectionResult.Failure -> {
                        failed = true
                        break
                    }
                    ProviderHub.SectionResult.Unsupported -> {
                        more = false
                        break
                    }
                }
                fetched = next
                var added = 0
                page.items.forEach { if (seen.add(it.id.toString())) { merged.add(it); added++ } }
                more = page.nextPage != null
                tries++
                if (added == 0) {
                    Diag.log("home", "more $sectionKey page=$next 全是重复 -> 到底")
                    more = false
                } else if (more) {
                    next += 1
                }
            }
            // 整轮刷新 / 切源重建后本续页已过期：丢弃，不写 rawItems / 页码 / 到底标记。
            if (gen != moreGeneration) return@launch
            if (fetched != null) {
                pageOf[sectionKey] = fetched
                rawItems[sectionKey] = rawItems[sectionKey].orEmpty() + merged
            }
            if (failed) {
                // 超时/断网：不能把它误判成"到底"（否则永远不再加载），也不能假装成功。
                // 保留 hasMore=true，墙尾给「加载失败，点此重试」；TV 停在底部再滚动会自动重试。
                hasMore[sectionKey] = true
                _state.update { it.copy(loadMoreError = it.loadMoreError + sectionKey) }
                Diag.log("home", "more $sectionKey 失败/超时，保留重试 page=$fetched +${merged.size}")
            } else {
                hasMore[sectionKey] = more
                Diag.log("home", "more $sectionKey page=$fetched +${merged.size} more=$more tries=$tries")
            }
            publish()
            } finally {
                // 取页里任何一步抛错都不能把这只锁留在身上：留着就是"永远不再续页"。
                // 已被整轮刷新作废的旧协程不碰新状态（refresh 已清空 loadingMore）。
                if (gen == moreGeneration) {
                    _state.update { it.copy(loadingMore = it.loadingMore - sectionKey) }
                }
            }
        }
    }
}

/**
 * 首页内容墙状态的唯一纯裁决（可单测）。
 *
 * 优先级与全站 [ContentStates] 一致：有数据 > 首屏加载 > 失败 > 上游确认空；
 * 都不满足时兜底 Loading，绝不留一块无法操作的空白，也不把「失败」误判成「空」。
 */
internal fun homeWallState(
    items: List<MediaItem>,
    firstPageLoading: Boolean,
    failure: ContentFailure?,
    emptyReason: EmptyReason?,
): ContentState<List<MediaItem>> = ContentStates.resolve(
    data = items.takeIf { it.isNotEmpty() },
    initialLoading = firstPageLoading,
    failure = failure,
    emptyReason = emptyReason,
)

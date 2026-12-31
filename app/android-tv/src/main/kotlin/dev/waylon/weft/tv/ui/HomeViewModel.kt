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
import kotlinx.coroutines.withTimeoutOrNull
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
        val error: String? = null,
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
                // 切走就不该再挂着上一分区/上一源的整页错误条：分区级失败由内容墙空态的
                // 「重试」承接，避免 A 站内容已经出来，顶部还留着 Internet Archive 的重试。
                error = null,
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
                endedKeys = hasMore.filterValues { !it }.keys,
                sourceNames = hub.descriptors().associate { it.id to it.displayName },
                sourceList = hub.active().map { it.id to it.displayName },
            )
        }
    }

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    /**
     * 右上角「我的」图标是否点亮：任一支持登录的源（当前仅哔哩哔哩）已有本机凭证。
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
            it.copy(error = null, loadMoreError = emptySet(), failedSources = emptyList())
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
                error = null,
                emptyKeys = it.emptyKeys - placeholder,
            )
        }
        publish()
        val gen = ++homeGeneration
        viewModelScope.launch {
            // 超时与异常都收成 null，由下面的错误态统一处理；空列表（未配置播单等）单独走空态。
            val result = runCatching {
                withTimeoutOrNull(homeLoadTimeoutMs) { hub.provider(providerId)?.home() }
            }.getOrNull()
            loadingKeys -= placeholder
            // 加载途中发生过整轮 refresh 或切到别的源：本次结果已过期，只清理自己的占位，绝不写状态。
            if (gen != homeGeneration) return@launch
            val name = displayName(providerId) ?: providerId
            when {
                result == null -> {
                    _state.update {
                        it.copy(
                            loadingProvider = null,
                            hotKey = placeholder,
                            error = "没有取到「$name」的内容，检查网络后重试",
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
                            error = null,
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
                            error = null,
                            emptyKeys = it.emptyKeys - placeholder,
                        )
                    }
                    publish()
                }
            }
        }
    }

    /**
     * 观看历史变化不再影响首页内容（榜单照实显示，不做摘卡），
     * 所以这里不再订阅 history——少一条会重排首页的隐式依赖。
     */

    fun refresh() {
        refreshJob?.cancel()
        // 整轮刷新会重建分区：让所有在途的整页型源 home() 结果作废，防止旧响应晚到覆盖新状态。
        homeGeneration++
        refreshJob = viewModelScope.launch {
            _state.update {
                it.copy(
                    loading = true,
                    error = null,
                    failedSources = emptyList(),
                    emptyKeys = emptySet(),
                    loadingSections = emptySet(),
                    loadMoreError = emptySet(),
                    loadingProvider = null,
                )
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
            // 首屏只抓当前站点的第一区（B 站就是「推荐」这一栏）：一个内容请求，而不是二十个。
            // 当前站点失效（源被关）时回退到第一个可用源，并把共享设置纠正过去。
            // 必须用 hub.active()（已启用且有实例）校验：hub.provider(id) 会返回被禁用的注册源，
            // 不拦的话，关闭当前整页型源后这里会把它的 home() 重新拉起（源“复活”，chip 行按
            // 启用源渲染、内容墙却取到被关源的分区，两者错位）。
            val activeIds = hub.active().map { it.id }.toSet()
            val preferredId = _state.value.activeProvider
                .ifBlank { store.settings.value.searchScopeProvider.orEmpty() }
                .takeIf { it in activeIds }
                ?: hub.active().firstOrNull()?.id.orEmpty()
            // 当前站点是整页型源（PeerTube/Archive/播单）：目录骨架里没有它，改走 home()。
            // 不能让 finishLoading 把“骨架还空着”误判成“内容源无响应”，故自行落 loading=false
            // 后直接返回；加载中/失败/空态都由 loadHomeProvider 收尾。
            val preferredProvider = preferredId.takeIf { it.isNotBlank() }?.let { hub.provider(it) }
            if (preferredProvider != null && preferredProvider.catalog().isEmpty()) {
                _state.update { it.copy(loading = false, error = null) }
                loadHomeProvider(preferredId)
                return@launch
            }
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
            // 内容真的到了，任何残留的整页错误条都该让位（覆盖“切源时命中缓存提前 return”之外的异步路径）。
            _state.update { it.copy(emptyKeys = it.emptyKeys - key, error = null) }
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
                // 整页空才说"哪里出了问题"；单个源挂了由 failedSources 那一行交代，
                // 不要用一条红字盖掉还能看的内容。
                error = when {
                    shown.isNotEmpty() -> null
                    hub.active().isEmpty() -> "还没有启用任何内容源（或播单为空）。去「源管理」打开一个，或在「演示源」里先看片。"
                    else -> "内容源暂时没有响应，检查网络后重试。"
                },
                // 整页错误时清空源级横幅：ErrorPane 已唯一承接，否则同一轮失败会同时出现
                // 中央错误卡和左下角「X 没响应」横幅、各带一个重试（真机复现）。
                failedSources = if (shown.isNotEmpty()) it.failedSources else emptyList(),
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
                // 整页型源没有 section() 续页接口：一次性内容直接标记到底，
                // 否则滚到底会去调 sectionPage 拿到 null 并误报“加载失败”。
                hasMore[it.key] = false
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
        viewModelScope.launch {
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
                // Hub 把超时/异常收成 null；provider 正常但无更多时返回的是空 FeedPage（非 null）。
                val page = hub.sectionPage(providerId, sectionKey, next)
                if (page == null) {
                    failed = true
                    break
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
                _state.update { it.copy(loadingMore = it.loadingMore - sectionKey) }
            }
        }
    }
}

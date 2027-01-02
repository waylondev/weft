package dev.waylon.weft.tv.ui

import dev.waylon.weft.core.model.Capability
import dev.waylon.weft.core.model.Container
import dev.waylon.weft.core.model.ContentMessages
import dev.waylon.weft.core.model.EmptyReason
import dev.waylon.weft.core.model.FeedPage
import dev.waylon.weft.core.model.FeedSection
import dev.waylon.weft.core.model.FeedSectionRef
import dev.waylon.weft.core.model.MediaDetail
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.model.PlaybackCandidate
import dev.waylon.weft.core.model.PlaybackSpec
import dev.waylon.weft.core.model.ProviderError
import dev.waylon.weft.core.model.Quality
import dev.waylon.weft.core.provider.CloudFavoriteProvider
import dev.waylon.weft.core.provider.ProviderHub
import dev.waylon.weft.core.provider.VideoProvider
import dev.waylon.weft.core.store.HistoryEntry
import dev.waylon.weft.core.store.WeftStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okio.Path.Companion.toPath
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 首页与"我的"：聚合的容错边界 + 本地列表的增删。
 *
 * 首页最怕的是"一屏空白 + 一句看不出原因的话"：
 * 没启用源、源全挂、有历史但没新内容，这三种要给出三种不同的落点。
 */
class HomeAndMineViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private open class FakeProvider(
        override val id: String = "fake",
        private val sections: List<FeedSection> = emptyList(),
        private val fail: Boolean = false,
        /** 非 null 时 home() 用它动态生成（如随 store 实例列表变化的整页源），优先于固定 sections。 */
        private val dynamicHome: (suspend () -> List<FeedSection>)? = null,
    ) : VideoProvider {

        override val displayName: String = "假源"
        override val capabilities: Set<Capability> = setOf(Capability.FEED, Capability.SEARCH)

        /** home() 实际请求次数：用于断言“关闭源后不得被重新拉起”。 */
        var homeCalls = 0

        /** 续页请求次数：整页型源 hasMore=false，滚到底也不该调 sectionPage。 */
        var sectionPageCalls = 0

        /** 非 null 时 home() 挂在该闸门上，用于构造“加载途中被关闭”的竞态。 */
        var gate: CompletableDeferred<List<FeedSection>>? = null

        override suspend fun home(): List<FeedSection> {
            homeCalls++
            dynamicHome?.let { return it() }
            gate?.let { return it.await() }
            // 用真实网络类领域异常模拟「源全挂」，ContentFailures 才能归类成 Network 文案，
            // 而不是被当成未知异常；普通 IllegalStateException 不代表用户能看懂的网络故障。
            if (fail) throw ProviderError.Network("network down")
            return sections
        }

        override suspend fun sectionPage(sectionKey: String, page: Int): FeedPage {
            sectionPageCalls++
            return FeedPage(emptyList())
        }

        override suspend fun search(query: String, page: Int): FeedPage = FeedPage(emptyList())
        override suspend fun detail(id: MediaId): MediaDetail = MediaDetail(id = id, title = id.value)
        override suspend fun resolve(id: MediaId, quality: Quality): PlaybackSpec =
            PlaybackSpec(listOf(PlaybackCandidate("https://x/y.mp4", Container.PROGRESSIVE)))
    }

    /**
     * 新版源：先给类别目录（不发请求），内容按区现取。
     *
     * 这是"首屏只发一个请求"的关键——测的就是它到底只发了几个。
     */
    private class CatalogProvider(
        private val keys: List<Pair<String, String>>,
        private val perSection: Int = 3,
        /** 这些本地分区 key 的首屏直接抛网络错误，用于构造分区失败。 */
        private val failKeys: Set<String> = emptySet(),
        /** 非 null 时 section() 挂在该闸门上，由测试决定何时返回（构造切源后的晚到结果）。 */
        private val sectionGate: CompletableDeferred<Result<FeedPage?>>? = null,
    ) : VideoProvider {
        override val id: String = "cat"
        override val displayName: String = "分类源"
        override val capabilities: Set<Capability> = setOf(Capability.FEED)

        val fetched = mutableListOf<String>()

        override suspend fun home(): List<FeedSection> = error("有 catalog 就不该再整页抓")

        override fun catalog(): List<FeedSectionRef> =
            keys.map { (k, t) -> FeedSectionRef(k, t) }

        override suspend fun section(key: String, page: Int): FeedPage? {
            fetched += "$key#$page"
            sectionGate?.let { return it.await().getOrThrow() }
            if (key in failKeys) throw ProviderError.Network("network down")
            val items = (1..perSection).map {
                MediaItem(MediaId("cat", "$key-$it"), "$key 第 $it 条")
            }
            return FeedPage(items, nextPage = page + 1)
        }

        override suspend fun search(query: String, page: Int): FeedPage = FeedPage(emptyList())
        override suspend fun detail(id: MediaId): MediaDetail = MediaDetail(id = id, title = id.value)
        override suspend fun resolve(id: MediaId, quality: Quality): PlaybackSpec =
            PlaybackSpec(listOf(PlaybackCandidate("https://x/y.mp4", Container.PROGRESSIVE)))
    }

    private fun store() = WeftStore(
        "/tmp/weft-home-test-${Random.nextLong()}".toPath(),
        nowMs = { 7_000L },
    )

    /** 我的页只需要 Hub 提供源描述名；启用集合为空不影响 descriptors()。 */
    private fun testHub() = ProviderHub(listOf(FakeProvider()), enabledIds = { emptySet() })

    /** 可模拟云端收藏写入的假源：默认成功，可指定失败 / 抛异常。 */
    private class CloudFakeProvider(
        private val cloudResult: Boolean = true,
        private val cloudThrows: Boolean = false,
    ) : FakeProvider(), CloudFavoriteProvider {

        /** 每次云端同步的目标状态（true=收藏，false=取消）。 */
        val cloudCalls = mutableListOf<Boolean>()

        override suspend fun setCloudFavorite(id: MediaId, added: Boolean): Boolean {
            cloudCalls += added
            if (cloudThrows) error("cloud favorite down")
            return cloudResult
        }
    }

    /** 构造一条已收藏、可选择登录态的「我的」页环境；VM 已开始订阅。 */
    private suspend fun preparedCloudMine(
        provider: CloudFakeProvider = CloudFakeProvider(),
        loggedIn: Boolean = true,
        favorite: Boolean = true,
    ): Triple<MineViewModel, WeftStore, CloudFakeProvider> {
        val store = store()
        store.load()
        if (loggedIn) store.setProviderSession("fake", "SESSDATA=x; bili_jct=y")
        if (favorite) {
            store.toggleFavorite(
                dev.waylon.weft.core.store.FavoriteEntry(
                    providerId = "fake",
                    mediaId = "BV2",
                    title = "收藏的",
                ),
            )
        }
        val hub = ProviderHub(listOf(provider), enabledIds = { setOf("fake") })
        return Triple(MineViewModel(store, hub), store, provider)
    }

    private fun section(key: String, count: Int) = FeedSection(
        key = key,
        title = "分区 $key",
        items = (1..count).map { MediaItem(MediaId("fake", "$key-$it"), "$key 第 $it 条") },
    )

    @Test
    fun `home renders sections and counts active sources`() = runTest(dispatcher) {
        val provider = FakeProvider(sections = listOf(section("hot", 3), section("rank", 2)))
        val hub = ProviderHub(listOf(provider), enabledIds = { setOf("fake") })
        val viewModel = HomeViewModel(hub, store())

        viewModel.refresh()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(listOf("fake/hot", "fake/rank"), state.sections.map { it.key }, "跨源聚合后 key 带源前缀，滚动位置才不串")
        assertEquals(1, state.activeSources)
        assertNull(state.wallFailure, "成功加载时不应有首屏失败")
    }

    @Test
    fun `catalog sources fetch only the recommend section on first screen`() = runTest(dispatcher) {
        val provider = CatalogProvider(
            listOf("recommend" to "推荐", "popular" to "热门", "rank_anime" to "动画排行"),
        )
        val hub = ProviderHub(listOf(provider), enabledIds = { setOf("cat") })
        val viewModel = HomeViewModel(hub, store())

        viewModel.refresh()
        advanceUntilIdle()

        val state = viewModel.state.value
        // 首屏只发「推荐」一个内容请求，不是把九个分区全抓一遍
        assertEquals(listOf("recommend#1"), provider.fetched, "首屏不该预抓其它分区")
        assertEquals(
            listOf("cat/recommend", "cat/popular", "cat/rank_anime"),
            state.tabs.map { it.key },
            "类别要先全部列出来（chip 不能缺项）",
        )
        assertEquals(listOf("cat/recommend"), state.sections.map { it.key })
        assertNull(state.wallFailure, "成功加载时不应有首屏失败")
    }

    @Test
    fun `home-only source is listed and loads on switch without touching catalog path`() = runTest(dispatcher) {
        // 混用：一个目录型源（cat）+ 一个整页型源（peertube，只实现 home()）。
        val home = FakeProvider(id = "peertube", sections = listOf(section("trending", 3), section("recent", 2)))
        val catalog = CatalogProvider(listOf("recommend" to "推荐"))
        val hub = ProviderHub(listOf(catalog, home), enabledIds = { setOf("cat", "peertube") })
        val viewModel = HomeViewModel(hub, store())

        viewModel.refresh()
        advanceUntilIdle()

        // 整页型源的分区还没加载，也必须先出现在左上角切换器里，否则用户没有入口切过去。
        val initial = viewModel.state.value
        assertTrue(initial.sourceList.any { it.first == "peertube" })
        assertEquals(listOf("cat/recommend"), initial.sections.map { it.key })

        viewModel.selectProvider("peertube")
        advanceUntilIdle()

        val switched = viewModel.state.value
        assertEquals("peertube", switched.activeProvider)
        // 全局 sections 还保留目录型源缓存；当前源分组只应是 home() 返回的两区，key 带源前缀。
        val homeKeys = switched.sections.filter { it.providerId == "peertube" }.map { it.key }
        assertEquals(listOf("peertube/trending", "peertube/recent"), homeKeys)
        // 一次性入口网格不是可翻页内容流：不弹「已经到底了」。hasMore=false 仍在内部阻止续页请求。
        assertTrue(
            switched.endedKeys.none { it.startsWith("peertube/") },
            "整页型 home 源不应出现在到底提示集合：${switched.endedKeys}",
        )
        viewModel.loadMore("peertube/trending")
        assertEquals(0, home.sectionPageCalls, "home 源没有续页接口，滚到底不得请求 sectionPage")

        // 切回目录型源：走 section() 分页；CatalogProvider.home() 被调用会直接抛错，等于守护。
        viewModel.selectProvider("cat")
        advanceUntilIdle()
        assertEquals("cat", viewModel.state.value.activeProvider)
        assertTrue(viewModel.state.value.sections.any { it.key == "cat/recommend" })
    }

    @Test
    fun `toggling a home-only source lists it and disabling the active one falls back without reload`() =
        runTest(dispatcher) {
            val store = store()
            store.load()
            // cat 非默认源需显式开启；peertube 现为默认开，这里显式关掉，验证“打开开关后才进切换器”。
            store.setProviderEnabled("cat", true)
            store.setProviderEnabled("peertube", false)

            val home = FakeProvider(id = "peertube", sections = listOf(section("trending", 3)))
            val catalog = CatalogProvider(listOf("recommend" to "推荐"))
            // hub 的启用集合与真实 store 同源（生产里就是同一个 settings），开关变化才能被观测到。
            val hub = ProviderHub(
                listOf(catalog, home),
                enabledIds = { store.settings.value.enabledProviderIds },
            )
            val viewModel = HomeViewModel(hub, store)

            viewModel.refresh()
            advanceUntilIdle()
            assertEquals(
                listOf("cat"),
                viewModel.state.value.sourceList.map { it.first },
                "未开启的整页型源不应出现在左上角切换器",
            )

            // 打开 peertube：enabledProviderIds 变化触发整轮刷新，切换器立即出现它。
            store.setProviderEnabled("peertube", true)
            advanceUntilIdle()
            assertTrue(viewModel.state.value.sourceList.any { it.first == "peertube" })

            viewModel.selectProvider("peertube")
            advanceUntilIdle()
            assertEquals("peertube", viewModel.state.value.activeProvider)
            val callsWhileActive = home.homeCalls
            assertTrue(callsWhileActive >= 1)
            assertTrue(viewModel.state.value.sections.any { it.providerId == "peertube" })

            // 关闭“当前正在看”的整页型源：回退第一个启用源，且不能把它的 home() 再拉起来。
            store.setProviderEnabled("peertube", false)
            advanceUntilIdle()

            val after = viewModel.state.value
            assertEquals("cat", after.activeProvider, "禁用当前源后应回退到第一个启用源")
            assertTrue(after.sourceList.none { it.first == "peertube" })
            assertTrue(
                after.sections.none { it.providerId == "peertube" },
                "被关闭源的分区不得残留或被重新加载",
            )
            assertEquals(
                callsWhileActive,
                home.homeCalls,
                "禁用后不得再次请求已关闭源的 home()",
            )
        }

    @Test
    fun `removing a playlist refreshes home-only cards immediately`() = runTest(dispatcher) {
        val store = store()
        store.load()
        store.addPlaylist("中国频道", "https://x/cn.m3u")
        store.addPlaylist("Free-TV", "https://x/freetv.m3u")

        // 模拟真实 PlaylistProvider：home() 每次都读 store 里的播单实例，本地现算、不发网络。
        val home = FakeProvider(
            id = "playlist",
            dynamicHome = {
                val names = store.settings.value.playlists.map { it.name }
                if (names.isEmpty()) {
                    emptyList()
                } else {
                    listOf(
                        FeedSection(
                            key = "playlists",
                            title = "我的播单",
                            items = names.map { name ->
                                MediaItem(MediaId("playlist", "pl-$name"), name)
                            },
                        ),
                    )
                }
            },
        )
        // 源开关始终启用：这次变化的是播单实例列表，不是 enabledProviderIds。
        val hub = ProviderHub(listOf(home), enabledIds = { setOf("playlist") })
        val viewModel = HomeViewModel(hub, store)

        viewModel.refresh()
        advanceUntilIdle()
        viewModel.selectProvider("playlist")
        advanceUntilIdle()

        assertEquals(
            listOf("中国频道", "Free-TV"),
            viewModel.state.value.sections.flatMap { it.items }.map { it.title },
        )
        val callsAfterLoad = home.homeCalls
        assertEquals(1, callsAfterLoad)

        // 在「源管理」移除一个播单：返回首页不应再看到已删除卡片，也不必重启。
        val removedId = store.settings.value.playlists.first { it.name == "Free-TV" }.id
        store.removePlaylist(removedId)
        advanceUntilIdle()

        assertEquals(
            listOf("中国频道"),
            viewModel.state.value.sections.flatMap { it.items }.map { it.title },
            "删除播单后首页卡片必须立即更新",
        )
        assertEquals(
            callsAfterLoad + 1,
            home.homeCalls,
            "正停在播单源时应立即用最新本地配置重取一次 home()",
        )
    }

    @Test
    fun `late home response after disabling the active source is discarded`() = runTest(dispatcher) {
        val store = store()
        store.load()
        store.setProviderEnabled("cat", true)
        store.setProviderEnabled("peertube", true)

        // home() 会挂在 gate 上，模拟“切到整页源后内容还没回来，用户就去关掉它”。
        val gate = CompletableDeferred<List<FeedSection>>()
        val home = FakeProvider(id = "peertube", sections = listOf(section("late", 3))).apply {
            this.gate = gate
        }
        val catalog = CatalogProvider(listOf("recommend" to "推荐"))
        val hub = ProviderHub(
            listOf(catalog, home),
            enabledIds = { store.settings.value.enabledProviderIds },
        )
        val viewModel = HomeViewModel(hub, store)

        viewModel.refresh()
        advanceUntilIdle()
        viewModel.selectProvider("peertube")
        advanceUntilIdle() // home() 仍挂起
        assertEquals("peertube", viewModel.state.value.activeProvider)
        assertEquals(1, home.homeCalls)

        // 加载途中关闭当前源：refresh 使在途 home 结果过期，并回退 cat。
        store.setProviderEnabled("peertube", false)
        advanceUntilIdle()
        assertEquals("cat", viewModel.state.value.activeProvider)
        assertTrue(viewModel.state.value.sections.none { it.providerId == "peertube" })

        // 晚到的响应此时才返回：代际已变，不得把 peertube 分区/选中态写回。
        gate.complete(listOf(section("late", 3)))
        advanceUntilIdle()

        val after = viewModel.state.value
        assertEquals("cat", after.activeProvider)
        assertTrue(after.sections.none { it.providerId == "peertube" })
        assertTrue(after.sourceList.none { it.first == "peertube" })
        assertEquals(1, home.homeCalls, "过期响应不应再触发请求，请求次数保持 1")
    }

    @Test
    fun `switching to a hot section fetches just that one`() = runTest(dispatcher) {
        val provider = CatalogProvider(listOf("recommend" to "推荐", "popular" to "热门", "rank_all" to "全站排行"))
        val hub = ProviderHub(listOf(provider), enabledIds = { setOf("cat") })
        val viewModel = HomeViewModel(hub, store())

        viewModel.refresh()
        advanceUntilIdle()

        viewModel.selectHotKey("cat/rank_all")
        advanceUntilIdle()

        assertEquals(listOf("recommend#1", "rank_all#1"), provider.fetched, "只该额外取用户选中的那一区")
        assertEquals(
            listOf("cat/recommend", "cat/rank_all"),
            viewModel.state.value.sections.map { it.key },
        )
        // 来回切不要重复发
        viewModel.selectHotKey("cat/rank_all")
        advanceUntilIdle()
        assertEquals(2, provider.fetched.size)
    }

    @Test
    fun `late failure of previous catalog source does not leak health bar into home source`() =
        runTest(dispatcher) {
            val store = store()
            store.load()
            // 目录型源 cat 的首屏请求挂起（模拟 PeerTube 慢响应）；整页型播单本地立即出卡。
            val gate = CompletableDeferred<Result<FeedPage?>>()
            val catalog = CatalogProvider(listOf("recommend" to "推荐"), sectionGate = gate)
            val playlist = FakeProvider(id = "playlist", sections = listOf(section("playlists", 1)))
            val hub = ProviderHub(listOf(catalog, playlist), enabledIds = { setOf("cat", "playlist") })
            val viewModel = HomeViewModel(hub, store)

            // 初始停在第一个源 cat，其首屏请求挂在闸门上。
            viewModel.refresh()
            advanceUntilIdle()
            assertEquals("cat", viewModel.state.value.activeProvider)

            // 用户切到「我的播单」：本地 home() 立即成功，墙上是播单入口卡。
            viewModel.selectProvider("playlist")
            advanceUntilIdle()
            val onPlaylist = viewModel.state.value
            assertEquals("playlist", onPlaylist.activeProvider)
            assertTrue(onPlaylist.sections.any { it.providerId == "playlist" })
            assertNull(onPlaylist.wallFailure)
            assertTrue(onPlaylist.failedSources.isEmpty())

            // 旧源 cat 的失败此刻才晚到：不得把源健康行 / 墙错误写到播单页（真机截图 bug）。
            gate.complete(Result.failure(ProviderError.Network("network down")))
            advanceUntilIdle()

            val after = viewModel.state.value
            assertEquals("playlist", after.activeProvider)
            assertTrue(
                after.failedSources.isEmpty(),
                "旧源失败不得串到新源健康行：${after.failedSources}",
            )
            assertNull(after.wallFailure, "新源已有内容时，旧源失败不得覆盖当前墙错误态")
            assertTrue(
                after.sections.any { it.providerId == "playlist" },
                "播单入口卡应保持显示",
            )
        }

    @Test
    fun `switching to a cached section clears stale source health bar and failure`() =
        runTest(dispatcher) {
            // recommend 成功、popular 失败：先在 popular 留下源健康行与墙错误，再切回已缓存的 recommend。
            val provider = CatalogProvider(
                listOf("recommend" to "推荐", "popular" to "热门"),
                failKeys = setOf("popular"),
            )
            val hub = ProviderHub(listOf(provider), enabledIds = { setOf("cat") })
            val viewModel = HomeViewModel(hub, store())

            viewModel.refresh()
            advanceUntilIdle()
            assertTrue(viewModel.state.value.sections.any { it.key == "cat/recommend" })

            viewModel.selectHotKey("cat/popular")
            advanceUntilIdle()
            assertTrue(viewModel.state.value.failedSources.isNotEmpty(), "前置：popular 失败应记录源健康行")
            assertNotNull(viewModel.state.value.wallFailure)

            viewModel.selectHotKey("cat/recommend")
            advanceUntilIdle()

            val state = viewModel.state.value
            assertTrue(state.failedSources.isEmpty(), "切回成功分区后旧健康行必须清除")
            assertNull(state.wallFailure, "切回成功分区后旧墙错误必须清除")
            assertTrue(
                state.sections.any { it.key == "cat/recommend" && it.items.isNotEmpty() },
                "已缓存的 recommend 内容应仍在",
            )
        }

    @Test
    fun `history does not rescue a failed home page - continue watching lives in Mine`() = runTest(dispatcher) {
        val store = store()
        store.load()
        store.recordProgress(
            HistoryEntry(providerId = "fake", mediaId = "BV1", title = "看过的片子", positionMs = 60_000, durationMs = 600_000),
        )
        // 源一个分区都给不出。首页是内容发现流，观看记录/继续观看只在「我的」页，
        // 不能再用历史把首页的错误态盖掉（2026-12-29 信息架构定稿）。
        val hub = ProviderHub(listOf(FakeProvider(fail = true)), enabledIds = { setOf("fake") })
        val viewModel = HomeViewModel(hub, store)

        viewModel.refresh()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertTrue(state.sections.isEmpty())
        assertTrue(state.wallFailure != null, "源全挂时首页应如实报错；续播入口在「我的」，不在首页")
    }

    @Test
    fun `no enabled source says exactly what to do`() = runTest(dispatcher) {
        val hub = ProviderHub(listOf(FakeProvider()), enabledIds = { emptySet() })
        val viewModel = HomeViewModel(hub, store())

        viewModel.refresh()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertTrue(state.unconfigured, "没有启用源时应标记为未配置，而不是网络错误")
        assertNull(state.wallFailure, "未配置是引导态，不是加载失败")
        val hint = ContentMessages.emptyHint(EmptyReason.Unconfigured)
        assertTrue(hint.contains("源管理"), "空页面必须指路源管理，实际：$hint")
    }

    @Test
    fun `sources all failing points at the network`() = runTest(dispatcher) {
        val hub = ProviderHub(listOf(FakeProvider(fail = true)), enabledIds = { setOf("fake") })
        val viewModel = HomeViewModel(hub, store())

        viewModel.refresh()
        advanceUntilIdle()

        val message = viewModel.state.value.wallFailure?.message
        assertTrue(message != null && message.contains("网络"), "全挂了要说网络，而不是让用户以为片库空了，实际：$message")
    }

    // --- 我的 ---------------------------------------------------------------

    @Test
    fun `mine reflects favorites and history and can clear them`() = runTest(dispatcher) {
        val store = store()
        val viewModel = MineViewModel(store, testHub())
        val collector = launch { viewModel.state.collect {} }
        advanceUntilIdle()

        store.load()
        store.recordProgress(
            HistoryEntry(providerId = "fake", mediaId = "BV1", title = "看过的", positionMs = 1_000, durationMs = 9_000),
        )
        store.toggleFavorite(
            dev.waylon.weft.core.store.FavoriteEntry(providerId = "fake", mediaId = "BV2", title = "收藏的"),
        )
        advanceUntilIdle()

        assertEquals(listOf("看过的"), viewModel.state.value.history.map { it.title })
        assertEquals(listOf("收藏的"), viewModel.state.value.favorites.map { it.title })

        // 缓存卡按 `providerId:mediaId` 关联观看进度，续播条 / 剩余时间都从这份索引取。
        assertEquals(1, viewModel.state.value.historyByKey.size)
        assertEquals(1_000L, viewModel.state.value.historyByKey["fake:BV1"]?.positionMs)

        // 收藏角标带来源名，来源筛选聚合出一枚选项（顺序/数量供 chips 使用）。
        val option = viewModel.state.value.sourceOptions.single()
        assertEquals("fake", option.id)
        assertEquals("假源", option.label)
        assertEquals(1, option.count)
        assertEquals("假源", viewModel.state.value.favorites.single().badge)

        viewModel.clearHistory()
        advanceUntilIdle()
        assertTrue(viewModel.state.value.history.isEmpty())
        assertEquals(1, viewModel.state.value.favorites.size, "清历史不该动收藏")

        viewModel.removeFavorite(viewModel.state.value.favorites.single())
        advanceUntilIdle()
        assertTrue(viewModel.state.value.favorites.isEmpty())
        assertTrue(viewModel.state.value.sourceOptions.isEmpty())

        collector.cancel()
    }

    @Test
    fun `clearFavorites empties favorites but keeps history`() = runTest(dispatcher) {
        val store = store()
        val viewModel = MineViewModel(store, testHub())
        val collector = launch { viewModel.state.collect {} }
        advanceUntilIdle()

        store.load()
        store.recordProgress(
            HistoryEntry(providerId = "fake", mediaId = "BV1", title = "看过的", positionMs = 1_000, durationMs = 9_000),
        )
        store.toggleFavorite(
            dev.waylon.weft.core.store.FavoriteEntry(providerId = "fake", mediaId = "BV2", title = "收藏的"),
        )
        advanceUntilIdle()

        viewModel.clearFavorites()
        advanceUntilIdle()

        assertTrue(viewModel.state.value.favorites.isEmpty())
        assertEquals(1, viewModel.state.value.history.size, "清收藏不该动观看记录")
        collector.cancel()
    }

    @Test
    fun `removing a favorite in mine syncs cloud cancel when logged in`() = runTest(dispatcher) {
        val (viewModel, _, provider) = preparedCloudMine()
        val collector = launch { viewModel.state.collect {} }
        advanceUntilIdle()

        // 登录的云收藏源：收藏区出现本地/云端边界说明，且动态带上源显示名。
        assertTrue(viewModel.cloudFavoriteHint.value?.contains("假源") == true)

        viewModel.removeFavorite(viewModel.state.value.favorites.single())
        advanceUntilIdle()

        assertTrue(viewModel.state.value.favorites.isEmpty())
        assertEquals(listOf(false), provider.cloudCalls, "管理页单删语义是取消收藏，要同步移除云端")
        collector.cancel()
    }

    @Test
    fun `removing a favorite stays local when logged out`() = runTest(dispatcher) {
        val (viewModel, _, provider) = preparedCloudMine(loggedIn = false)
        val collector = launch { viewModel.state.collect {} }
        advanceUntilIdle()

        assertNull(viewModel.cloudFavoriteHint.value, "未登录不展示云端边界说明")

        viewModel.removeFavorite(viewModel.state.value.favorites.single())
        advanceUntilIdle()

        assertTrue(viewModel.state.value.favorites.isEmpty())
        assertTrue(provider.cloudCalls.isEmpty(), "未登录只删本地，不发起云端写")
        collector.cancel()
    }

    @Test
    fun `cloud cancel failure keeps local removal and shows notice`() = runTest(dispatcher) {
        val (viewModel, _, provider) =
            preparedCloudMine(provider = CloudFakeProvider(cloudResult = false))
        val collector = launch { viewModel.state.collect {} }
        advanceUntilIdle()

        viewModel.removeFavorite(viewModel.state.value.favorites.single())
        advanceUntilIdle()

        assertTrue(viewModel.state.value.favorites.isEmpty(), "云端失败不能回滚本地删除")
        assertEquals(listOf(false), provider.cloudCalls)
        val notice = viewModel.notice.value
        assertTrue(
            notice?.contains("取消") == true && notice.contains("云端"),
            "云端取消失败要就地说明，实际：$notice",
        )
        collector.cancel()
    }

    @Test
    fun `clearFavorites never calls cloud even when logged in`() = runTest(dispatcher) {
        val (viewModel, _, provider) = preparedCloudMine()
        val collector = launch { viewModel.state.collect {} }
        advanceUntilIdle()

        viewModel.clearFavorites()
        advanceUntilIdle()

        assertTrue(viewModel.state.value.favorites.isEmpty())
        assertTrue(provider.cloudCalls.isEmpty(), "批量清空只清本机，不能批量删云端收藏夹")
        collector.cancel()
    }

    @Test
    fun `removing one history entry keeps the rest in order`() = runTest(dispatcher) {
        val store = store()
        val viewModel = MineViewModel(store, testHub())
        val collector = launch { viewModel.state.collect {} }
        advanceUntilIdle()

        store.load()
        // 更新时刻决定顺序：后看的在前
        store.recordProgress(HistoryEntry(providerId = "fake", mediaId = "A", title = "A", positionMs = 1_000, durationMs = 9_000))
        store.recordProgress(HistoryEntry(providerId = "fake", mediaId = "B", title = "B", positionMs = 1_000, durationMs = 9_000))
        advanceUntilIdle()
        assertEquals(listOf("B", "A"), viewModel.state.value.history.map { it.title })

        viewModel.removeHistory(viewModel.state.value.history.first())
        advanceUntilIdle()
        assertEquals(listOf("A"), viewModel.state.value.history.map { it.title })

        collector.cancel()
    }
}

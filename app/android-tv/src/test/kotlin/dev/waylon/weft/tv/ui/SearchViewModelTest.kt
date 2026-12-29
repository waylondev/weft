package dev.waylon.weft.tv.ui

import dev.waylon.weft.core.ai.IntentParser
import dev.waylon.weft.core.ai.SearchIntent
import dev.waylon.weft.core.model.Capability
import dev.waylon.weft.core.model.Container
import dev.waylon.weft.core.model.FeedPage
import dev.waylon.weft.core.model.FeedSection
import dev.waylon.weft.core.model.MediaDetail
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.model.PlaybackCandidate
import dev.waylon.weft.core.model.PlaybackSpec
import dev.waylon.weft.core.model.Quality
import dev.waylon.weft.core.provider.FilterableSearch
import dev.waylon.weft.core.provider.ProviderHub
import dev.waylon.weft.core.provider.SearchFilter
import dev.waylon.weft.core.provider.VideoProvider
import dev.waylon.weft.core.store.WeftStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okio.Path.Companion.toPath
import kotlin.random.Random
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 搜索页状态机。
 *
 * 这个文件只钉一件事：**AI 只是改写输入，不是第二个数据源**。
 * 一次点按必须只发一次检索请求，失败必须退回原句，约束必须真的落到请求参数上——
 * 这三条一旦破了，用户在电视上感受到的是"按了没反应"，而日志里什么都看不出来。
 */
class SearchViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    // --- 夹具 ---------------------------------------------------------------

    private class RecordingProvider(
        override val id: String = "fake",
        private val fail: Boolean = false,
        private val perPage: Int = 2,
        private val totalPages: Int = 1,
    ) : VideoProvider, FilterableSearch {

        override val displayName: String = "假源"
        override val capabilities: Set<Capability> = setOf(Capability.FEED, Capability.SEARCH)

        val calls = mutableListOf<Pair<String, SearchFilter>>()

        override suspend fun home(): List<FeedSection> = emptyList()

        override suspend fun search(query: String, page: Int): FeedPage = answer(query, page, SearchFilter.Default)

        override suspend fun search(query: String, page: Int, filter: SearchFilter): FeedPage =
            answer(query, page, filter)

        private fun answer(query: String, page: Int, filter: SearchFilter): FeedPage {
            calls += query to filter
            if (fail) error("上游炸了")
            val items = (1..perPage).map { index ->
                MediaItem(
                    id = MediaId(id, "$query-$page-$index"),
                    title = "$query 第 $page 页第 $index 条",
                    // 一半十分钟内、一半一小时外，用来验证本地精筛那条
                    durationMs = if (index % 2 == 0) 20 * 60_000L else 90 * 60_000L,
                )
            }
            return FeedPage(items, nextPage = if (page < totalPages) page + 1 else null)
        }

        override suspend fun detail(id: MediaId): MediaDetail = MediaDetail(id = id, title = id.value)

        override suspend fun resolve(id: MediaId, quality: Quality): PlaybackSpec =
            PlaybackSpec(listOf(PlaybackCandidate("https://x/y.mp4", Container.PROGRESSIVE)))
    }

    /** 只实现关键词搜索、不实现 [FilterableSearch] 的源（对应真实的 A站）。 */
    private class PlainProvider(
        override val id: String = "plain",
        private val perPage: Int = 2,
    ) : VideoProvider {

        override val displayName: String = "普通源"
        override val capabilities: Set<Capability> = setOf(Capability.FEED, Capability.SEARCH)

        val calls = mutableListOf<Pair<String, SearchFilter>>()

        override suspend fun home(): List<FeedSection> = emptyList()

        override suspend fun search(query: String, page: Int): FeedPage {
            calls += query to SearchFilter.Default
            val items = (1..perPage).map { index ->
                MediaItem(
                    id = MediaId(id, "$query-$page-$index"),
                    title = "$query 第 $page 页第 $index 条",
                )
            }
            return FeedPage(items, nextPage = null)
        }

        override suspend fun detail(id: MediaId): MediaDetail = MediaDetail(id = id, title = id.value)

        override suspend fun resolve(id: MediaId, quality: Quality): PlaybackSpec =
            PlaybackSpec(listOf(PlaybackCandidate("https://x/y.mp4", Container.PROGRESSIVE)))
    }

    private class FakeParser(
        private val answer: SearchIntent? = null,
        private val boom: Boolean = false,
        override val available: Boolean = true,
    ) : IntentParser {
        var seen: String? = null
        override suspend fun parse(text: String): SearchIntent? {
            seen = text
            if (boom) error("模型超时")
            return answer
        }
    }

    private fun store() = WeftStore(
        "/tmp/weft-search-test-${Random.nextLong()}".toPath(),
        nowMs = { 0L },
    )

    private fun viewModel(
        provider: VideoProvider = RecordingProvider(),
        parser: IntentParser? = null,
        store: WeftStore = store(),
    ): Pair<SearchViewModel, WeftStore> {
        val hub = ProviderHub(listOf(provider), enabledIds = { setOf(provider.id) })
        return SearchViewModel(hub, store, parser) to store
    }

    // --- AI 路径 ------------------------------------------------------------

    @Test
    fun `ai rewrite becomes the actual query and the server filter`() = runTest(dispatcher) {
        val provider = RecordingProvider()
        val parser = FakeParser(SearchIntent(keywords = "喵星人", maxDurationSec = 1_200))
        val (vm, _) = viewModel(provider, parser)
        advanceUntilIdle()

        vm.onQueryChange("想给四岁孩子看点短的猫咪动画")
        // 回车之前就点 AI：防抖那次请求必须被取消，只留 AI 这一次
        vm.submitWithAi()
        advanceUntilIdle()

        assertEquals("想给四岁孩子看点短的猫咪动画", parser.seen)
        assertEquals("喵星人", vm.state.value.effectiveQuery)
        assertTrue(vm.state.value.aiIntent != null)
        assertFalse(vm.state.value.aiFallback)

        // 只发一次检索，且带上从人话里抽出来的时长
        assertEquals(1, provider.calls.size)
        assertEquals("喵星人", provider.calls.single().first)
        assertEquals(1_200, provider.calls.single().second.maxDurationSec)
        assertEquals(2, vm.state.value.results.size, "结果条数不该因为筛选被截断")
        // 一页两条，一条 20 分钟落在 1200 秒内
        assertEquals(1, vm.state.value.visible.size)
    }

    @Test
    fun `ai failure still searches the raw sentence`() = runTest(dispatcher) {
        val provider = RecordingProvider()
        val (vm, _) = viewModel(provider, FakeParser(boom = true))
        advanceUntilIdle()

        vm.onQueryChange("宫崎骏的夏天")
        vm.submitWithAi()
        advanceUntilIdle()

        assertTrue(vm.state.value.aiFallback, "解析失败要明说降级了，而不是装作理解了")
        assertEquals("宫崎骏的夏天", vm.state.value.effectiveQuery)
        assertEquals(1, provider.calls.size)
        assertEquals(2, vm.state.value.results.size)
    }

    @Test
    fun `unusable intent is treated as a fallback not a rewrite`() = runTest(dispatcher) {
        val provider = RecordingProvider()
        val parser = FakeParser(SearchIntent(keywords = "   "))
        val (vm, _) = viewModel(provider, parser)
        advanceUntilIdle()

        vm.onQueryChange("随便看看")
        vm.submitWithAi()
        advanceUntilIdle()

        assertTrue(vm.state.value.aiFallback)
        assertEquals("随便看看", vm.state.value.effectiveQuery)
    }

    @Test
    fun `manual enter drops the previous ai constraint`() = runTest(dispatcher) {
        val provider = RecordingProvider()
        val (vm, _) = viewModel(provider, FakeParser(SearchIntent(keywords = "猫", maxDurationSec = 600)))
        advanceUntilIdle()
        vm.onQueryChange("猫")
        vm.submitWithAi()
        advanceUntilIdle()
        assertEquals(600, vm.state.value.filter.maxDurationSec)

        vm.submitQuery()
        advanceUntilIdle()
        assertEquals(null, vm.state.value.aiIntent, "回车是关键词搜索，不该继续挂着上一轮的 AI 结论")
    }

    // --- 筛选 ---------------------------------------------------------------

    @Test
    fun `changing duration refetches instead of filtering locally`() = runTest(dispatcher) {
        val provider = RecordingProvider(perPage = 2)
        val (vm, _) = viewModel(provider)
        advanceUntilIdle()

        vm.useKeyword("纪录片")
        advanceUntilIdle()
        assertEquals(1, provider.calls.size)

        vm.setDuration(1_200)
        advanceUntilIdle()

        assertEquals(2, provider.calls.size, "改档位必须重发请求，本地筛不出一整页")
        assertEquals(1_200, provider.calls.last().second.maxDurationSec)
        assertEquals("纪录片", provider.calls.last().first, "重搜用实际检索词，不回退成空")
        assertEquals(1, vm.state.value.withinDuration, "两条里只有 20 分钟那条满足")
    }

    @Test
    fun `setting the same filter twice does not refetch`() = runTest(dispatcher) {
        val provider = RecordingProvider()
        val (vm, _) = viewModel(provider)
        advanceUntilIdle()
        vm.useKeyword("猫")
        advanceUntilIdle()
        val before = provider.calls.size

        vm.setDuration(null)
        advanceUntilIdle()
        assertEquals(before, provider.calls.size, "没变化就别浪费一次请求")
    }

    @Test
    fun `aggregate scope hides filters and never carries a single source filter`() = runTest(dispatcher) {
        val bili = RecordingProvider(id = "bili")
        val acfun = RecordingProvider(id = "acfun")
        val (vm, _) = viewModelWith(listOf(bili, acfun))
        advanceUntilIdle()

        // 先在 B站单源把时长筛上，确认单源下筛选确实下发
        vm.setScope("bili")
        advanceUntilIdle()
        vm.useKeyword("猫")
        advanceUntilIdle()
        vm.setDuration(1_200)
        advanceUntilIdle()
        assertEquals(1_200, bili.calls.last().second.maxDurationSec)
        assertTrue(vm.state.value.filterSupported, "单个可筛选源要显示筛选行")

        // 回到全部源：多源聚合必须回到默认筛选，不能让 B站的时长条件只作用于其中一个源
        vm.setScope(null)
        advanceUntilIdle()
        assertFalse(vm.state.value.filterSupported, "多源聚合不显示 B站专属筛选")
        assertEquals(SearchFilter.Default, bili.calls.last().second)
        assertEquals(SearchFilter.Default, acfun.calls.last().second)
    }

    @Test
    fun `a single source without server filters hides the filter row`() = runTest(dispatcher) {
        val plain = PlainProvider(id = "acfun")
        val (vm, _) = viewModel(plain)
        advanceUntilIdle()

        vm.useKeyword("猫")
        advanceUntilIdle()

        assertFalse(vm.state.value.filterSupported, "不支持排序 / 时长的源不该摆出筛选")
        assertEquals(1, plain.calls.size)
        assertEquals(SearchFilter.Default, plain.calls.single().second)
    }

    // --- 分页 ---------------------------------------------------------------

    @Test
    fun `load more appends and dedupes`() = runTest(dispatcher) {
        val provider = RecordingProvider(perPage = 2, totalPages = 2)
        val (vm, _) = viewModel(provider)
        advanceUntilIdle()
        vm.useKeyword("动画")
        advanceUntilIdle()
        assertTrue(vm.state.value.hasMore)
        assertEquals(2, vm.state.value.results.size)

        vm.loadMore()
        advanceUntilIdle()
        assertEquals(4, vm.state.value.results.size)
        assertEquals(
            vm.state.value.results.size,
            vm.state.value.results.map { it.id.toString() }.distinct().size,
            "跨源分页最容易出的就是这个：同一条被追加两次",
        )
        assertFalse(vm.state.value.hasMore)
    }

    @Test
    fun `paging after an ai search keeps the rewritten query`() = runTest(dispatcher) {
        val provider = RecordingProvider(perPage = 2, totalPages = 2)
        val (vm, _) = viewModel(provider, FakeParser(SearchIntent(keywords = "喵星人")))
        advanceUntilIdle()

        vm.onQueryChange("想给四岁孩子看点短的猫咪动画")
        vm.submitWithAi()
        advanceUntilIdle()
        assertEquals("喵星人", provider.calls.single().first)

        vm.loadMore()
        advanceUntilIdle()

        // 第二页拿原话去请求的话，拼进来的是另一个结果集的第 2 页，用户会看到两批不相关的内容
        assertEquals("喵星人", provider.calls.last().first, "翻页必须接着实际检索词")
        assertEquals(4, vm.state.value.results.size, "两页各两条，拼成四条")
    }

    @Test
    fun `changing the duration after an ai search also keeps the rewritten query`() = runTest(dispatcher) {
        val provider = RecordingProvider()
        val (vm, _) = viewModel(provider, FakeParser(SearchIntent(keywords = "纪录片", maxDurationSec = 1_200)))
        advanceUntilIdle()

        vm.onQueryChange("找点一集二十分钟以内的纪录片看看")
        vm.submitWithAi()
        advanceUntilIdle()

        vm.setSort(dev.waylon.weft.core.provider.SearchSort.Latest)
        advanceUntilIdle()

        assertEquals("纪录片", provider.calls.last().first, "改排序也不能退回原话")
        assertEquals(1_200, provider.calls.last().second.maxDurationSec, "AI 抽出来的时长不该被改排序清掉")
    }

    @Test
    fun `load more is a no-op when there is nothing more`() = runTest(dispatcher) {
        val provider = RecordingProvider(totalPages = 1)
        val (vm, _) = viewModel(provider)
        advanceUntilIdle()
        vm.useKeyword("动画")
        advanceUntilIdle()
        val before = provider.calls.size
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(before, provider.calls.size)
    }

    // --- 错误与最近搜索 ------------------------------------------------------

    @Test
    fun `search failure reads as an error not as no results`() = runTest(dispatcher) {
        val (vm, _) = viewModel(RecordingProvider(fail = true))
        advanceUntilIdle()
        vm.useKeyword("不存在的片子")
        advanceUntilIdle()

        assertFalse(vm.state.value.loading)
        assertTrue(vm.state.value.error != null, "失败必须说失败，不能显示成空结果")
        assertTrue(vm.state.value.results.isEmpty())
    }

    @Test
    fun `only non empty results land in recent searches`() = runTest(dispatcher) {
        val (vm, store) = viewModel(RecordingProvider(fail = true))
        advanceUntilIdle()
        vm.useKeyword("打错的词")
        advanceUntilIdle()
        assertTrue(store.settings.value.recentSearches.isEmpty(), "打错字留下的垃圾词不该反复出现")

        val (okVm, okStore) = viewModel(RecordingProvider())
        advanceUntilIdle()
        okVm.useKeyword("三体")
        advanceUntilIdle()
        assertEquals(listOf("三体"), okStore.settings.value.recentSearches)
    }

    // --- 搜索范围：全部聚合 vs 单源独立搜索 ----------------------------------

    private fun viewModelWith(
        providers: List<RecordingProvider>,
        store: WeftStore = store(),
        parser: IntentParser? = null,
    ): Pair<SearchViewModel, WeftStore> {
        val hub = ProviderHub(providers, enabledIds = { providers.map { it.id }.toSet() })
        return SearchViewModel(hub, store, parser) to store
    }

    @Test
    fun `single source scope searches only that source with its own paging`() = runTest(dispatcher) {
        val bili = RecordingProvider(id = "bili", perPage = 2, totalPages = 2)
        val acfun = RecordingProvider(id = "acfun", perPage = 3, totalPages = 1)
        val (vm, _) = viewModelWith(listOf(bili, acfun))
        advanceUntilIdle()

        // 默认「全部源」：两个源都查，结果合并，hasMore 取各源之或（B站还有第二页）
        vm.useKeyword("猫")
        advanceUntilIdle()
        assertEquals(1, bili.calls.size)
        assertEquals(1, acfun.calls.size)
        assertEquals(5, vm.state.value.results.size)
        assertTrue(vm.state.value.hasMore)
        assertEquals(2, vm.state.value.sourceCounts["bili"], "全部模式要给出各源当前条数")
        assertEquals(3, vm.state.value.sourceCounts["acfun"])

        // 选 A站：不是本地过滤，而是只对 A站 重新发起一次独立搜索
        vm.setScope("acfun")
        advanceUntilIdle()
        assertEquals(1, bili.calls.size, "切到 A站后不该再请求 B站")
        assertEquals(2, acfun.calls.size, "A站要按自己的分页重新搜一次")
        assertEquals(3, vm.state.value.results.size)
        assertTrue(vm.state.value.results.all { it.id.providerId == "acfun" })
        assertEquals(mapOf("acfun" to 3), vm.state.value.sourceCounts, "单源模式只统计当前源")
        assertFalse(vm.state.value.hasMore, "A站只有一页，到底就是 false，不能沿用 B站的 hasMore")

        // 切回 B站：拿到 B站第一页，分页游标重新属于 B站
        vm.setScope("bili")
        advanceUntilIdle()
        assertEquals(2, bili.calls.size)
        assertEquals(2, vm.state.value.results.size)
        assertTrue(vm.state.value.results.all { it.id.providerId == "bili" })
        assertTrue(vm.state.value.hasMore)

        // 单源翻页只翻 B站，追加去重后 4 条
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(3, bili.calls.size)
        assertEquals(4, vm.state.value.results.size)
        assertEquals(
            4,
            vm.state.value.results.map { it.id.toString() }.distinct().size,
            "单源翻页同样不能追加重复卡片",
        )
        assertFalse(vm.state.value.hasMore)

        // 回到全部源：两个源重新一起查
        val biliBeforeAll = bili.calls.size
        val acfunBeforeAll = acfun.calls.size
        vm.setScope(null)
        advanceUntilIdle()
        assertEquals(biliBeforeAll + 1, bili.calls.size)
        assertEquals(acfunBeforeAll + 1, acfun.calls.size)
    }

    @Test
    fun `changing query keeps the selected source scope`() = runTest(dispatcher) {
        val bili = RecordingProvider(id = "bili")
        val acfun = RecordingProvider(id = "acfun")
        val (vm, _) = viewModelWith(listOf(bili, acfun))
        advanceUntilIdle()

        vm.setScope("acfun")
        advanceUntilIdle()
        vm.useKeyword("狗")
        advanceUntilIdle()

        assertEquals("acfun", vm.state.value.sourceFilter, "换词不该偷偷把范围重置回全部")
        assertEquals(1, acfun.calls.size)
        assertTrue(bili.calls.isEmpty(), "选定 A站后换词也只搜 A站")
    }

    @Test
    fun `scope is persisted and restored on a fresh view model`() = runTest(dispatcher) {
        val path = "/tmp/weft-search-scope-${Random.nextLong()}".toPath()
        val bili = RecordingProvider(id = "bili")
        val acfun = RecordingProvider(id = "acfun")

        val firstStore = WeftStore(path, nowMs = { 0L })
        val (vm1, _) = viewModelWith(listOf(bili, acfun), store = firstStore)
        advanceUntilIdle()
        vm1.setScope("bili")
        advanceUntilIdle()
        assertEquals("bili", firstStore.settings.value.searchScopeProvider)

        // 用同一磁盘目录新建 store + VM，模拟下次进入搜索页
        val secondStore = WeftStore(path, nowMs = { 0L })
        val (vm2, _) = viewModelWith(listOf(bili, acfun), store = secondStore)
        advanceUntilIdle()
        assertEquals("bili", vm2.state.value.sourceFilter)
    }
}

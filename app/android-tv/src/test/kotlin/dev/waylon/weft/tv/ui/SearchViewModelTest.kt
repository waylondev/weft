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
import dev.waylon.weft.core.provider.SearchSort
import dev.waylon.weft.core.provider.VideoProvider
import dev.waylon.weft.core.store.WeftStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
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
        private val repeatIgnoredPage: Boolean = false,
        /** 该源实测支持的排序；默认全量（对应 B站），部分能力源（如 PeerTube）显式收窄。 */
        private val supportedSortsOverride: Set<SearchSort>? = null,
    ) : VideoProvider, FilterableSearch {

        override val displayName: String = "假源"
        override val capabilities: Set<Capability> = setOf(Capability.FEED, Capability.SEARCH)
        override val supportedSorts: Set<SearchSort> =
            supportedSortsOverride ?: SearchSort.entries.toSet()

        /** 非空时，页码达到该值的请求直接失败（模拟首屏成功、翻页失败）。 */
        var failFromPage: Int? = null

        /** 大于 0 时，接下来的这么多次检索直接失败（模拟首屏成功、改排序刷新失败），随后恢复。 */
        var failNextCalls: Int = 0

        val calls = mutableListOf<Pair<String, SearchFilter>>()

        override suspend fun home(): List<FeedSection> = emptyList()

        override suspend fun search(query: String, page: Int): FeedPage = answer(query, page, SearchFilter.Default)

        override suspend fun search(query: String, page: Int, filter: SearchFilter): FeedPage =
            answer(query, page, filter)

        private fun answer(query: String, page: Int, filter: SearchFilter): FeedPage {
            calls += query to filter
            if (fail) error("上游炸了")
            if (failFromPage != null && page >= failFromPage!!) error("第 $page 页加载失败")
            if (failNextCalls > 0) {
                failNextCalls--
                error("模拟排序刷新失败")
            }
            // 模拟上游忽略页码：无论请求第几页都返回同一批 id，却仍声称还有下一页。
            val effectivePage = if (repeatIgnoredPage) 1 else page
            val items = (1..perPage).map { index ->
                MediaItem(
                    id = MediaId(id, "$query-$effectivePage-$index"),
                    title = "$query 第 $effectivePage 页第 $index 条",
                    // 一半十分钟内、一半一小时外，用来验证本地精筛那条
                    durationMs = if (index % 2 == 0) 20 * 60_000L else 90 * 60_000L,
                )
            }
            val hasNext = if (repeatIgnoredPage) true else page < totalPages
            return FeedPage(items, nextPage = if (hasNext) page + 1 else null)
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

    /**
     * 可按「词#页」挂起的搜索源：命中 [gates] 的请求停在闸门上，模拟慢源（PeerTube）首屏 / 分页
     * 迟迟不返回；未配置的请求立即给两条，第一页声明有下一页。等待放在 [NonCancellable] 里，
     * 模拟不可中断的网络调用在协程被取消后仍晚到，以验证 VM 的代际校验是最后一道防线。
     */
    private class GatedSearchProvider(
        private val gates: Map<String, CompletableDeferred<FeedPage>> = emptyMap(),
    ) : VideoProvider, FilterableSearch {
        override val id: String = "gate"
        override val displayName: String = "闸门源"
        override val capabilities: Set<Capability> = setOf(Capability.FEED, Capability.SEARCH)
        override val supportedSorts: Set<SearchSort> = SearchSort.entries.toSet()

        val calls = mutableListOf<String>()

        override suspend fun home(): List<FeedSection> = emptyList()

        override suspend fun search(query: String, page: Int): FeedPage =
            search(query, page, SearchFilter.Default)

        override suspend fun search(query: String, page: Int, filter: SearchFilter): FeedPage {
            val key = "$query#$page"
            calls += key
            gates[key]?.let { return withContext(NonCancellable) { it.await() } }
            return FeedPage(
                items = (1..2).map { index ->
                    MediaItem(
                        id = MediaId(id, "$query-$page-$index"),
                        title = "$query p$page #$index",
                    )
                },
                nextPage = if (page == 1) 2 else null,
            )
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

        // 只发一次检索；秒级时长只由本地 IntentFilter 精确过滤，不进服务端参数
        assertEquals(1, provider.calls.size)
        assertEquals("喵星人", provider.calls.single().first)
        assertEquals(2, vm.state.value.results.size, "结果条数不该因为筛选被截断")
        // 一页两条，一条 20 分钟落在 1200 秒内，本地过滤后只剩它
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
        assertEquals(600, vm.state.value.aiIntent?.maxDurationSec)

        vm.submitQuery()
        advanceUntilIdle()
        assertEquals(null, vm.state.value.aiIntent, "回车是关键词搜索，不该继续挂着上一轮的 AI 结论")
    }

    // --- 筛选 ---------------------------------------------------------------

    @Test
    fun `changing sort refetches with the new order`() = runTest(dispatcher) {
        val provider = RecordingProvider(perPage = 2)
        val (vm, _) = viewModel(provider)
        advanceUntilIdle()

        vm.useKeyword("纪录片")
        advanceUntilIdle()
        assertEquals(1, provider.calls.size)

        vm.setSort(dev.waylon.weft.core.provider.SearchSort.Views)
        advanceUntilIdle()

        assertEquals(2, provider.calls.size, "改排序必须重发请求，顺序由服务端给出")
        assertEquals(dev.waylon.weft.core.provider.SearchSort.Views, provider.calls.last().second.sort)
        assertEquals("纪录片", provider.calls.last().first, "重搜用实际检索词，不回退成空")
    }

    @Test
    fun `setting the same sort twice does not refetch`() = runTest(dispatcher) {
        val provider = RecordingProvider()
        val (vm, _) = viewModel(provider)
        advanceUntilIdle()
        vm.useKeyword("猫")
        advanceUntilIdle()
        val before = provider.calls.size

        vm.setSort(dev.waylon.weft.core.provider.SearchSort.Relevance)
        advanceUntilIdle()
        assertEquals(before, provider.calls.size, "没变化就别浪费一次请求")
    }

    @Test
    fun `sort row follows the selected source capability`() = runTest(dispatcher) {
        val bili = RecordingProvider(id = "bili")
        val acfun = PlainProvider(id = "acfun")
        val (vm, _) = viewModelWithProviders(listOf(bili, acfun))
        advanceUntilIdle()

        // 默认落在第一个可搜索源 B站：可排序，排序条件真实下发
        assertEquals("bili", vm.state.value.sourceFilter)
        assertTrue(vm.state.value.filterSupported)
        vm.useKeyword("猫")
        advanceUntilIdle()
        vm.setSort(dev.waylon.weft.core.provider.SearchSort.Views)
        advanceUntilIdle()
        assertEquals(dev.waylon.weft.core.provider.SearchSort.Views, bili.calls.last().second.sort)

        // 切到不支持服务端筛选的 A站：排序隐藏、条件复位，切站带当前词对 A站走无筛选搜索
        val biliCallsBeforeSwitch = bili.calls.size
        vm.setScope("acfun")
        advanceUntilIdle()
        assertFalse(vm.state.value.filterSupported, "不可筛选源不该显示排序")
        assertEquals(SearchFilter.Default, vm.state.value.filter, "A站不该继承 B站的排序")
        assertEquals(1, acfun.calls.size, "切站应带当前词重新搜索 A站")
        assertEquals(SearchFilter.Default, acfun.calls.last().second)
        assertEquals(biliCallsBeforeSwitch, bili.calls.size, "切到 A站后不再请求 B站")

        // 切回 B站：排序回来，之前的排序条件仍作用于 B站
        vm.setScope("bili")
        advanceUntilIdle()
        assertTrue(vm.state.value.filterSupported)
        assertEquals(dev.waylon.weft.core.provider.SearchSort.Views, vm.state.value.filter.sort)
        assertEquals(dev.waylon.weft.core.provider.SearchSort.Views, bili.calls.last().second.sort)
    }

    @Test
    fun `partial sort capability only exposes supported sorts and rejects the rest`() = runTest(dispatcher) {
        // 对应 PeerTube：真实请求只验证了综合/最新/最多播放，没有弹幕排序。
        val pt = RecordingProvider(
            id = "peertube",
            supportedSortsOverride = setOf(
                SearchSort.Relevance,
                SearchSort.Latest,
                SearchSort.Views,
            ),
        )
        val (vm, _) = viewModel(pt)
        advanceUntilIdle()

        // 按枚举固定顺序返回三项（综合/最多播放/最新发布），不露出不支持的弹幕。
        assertEquals(
            listOf(SearchSort.Relevance, SearchSort.Views, SearchSort.Latest),
            vm.state.value.availableSorts,
        )

        vm.useKeyword("linux")
        advanceUntilIdle()
        val callsBefore = pt.calls.size

        // 不支持的弹幕排序被 VM 拒绝：不重发请求、不改选中态。
        vm.setSort(SearchSort.Danmaku)
        advanceUntilIdle()
        assertEquals(callsBefore, pt.calls.size)
        assertEquals(SearchSort.Relevance, vm.state.value.filter.sort)

        // 支持的排序正常下发到三参搜索。
        vm.setSort(SearchSort.Views)
        advanceUntilIdle()
        assertEquals(SearchSort.Views, pt.calls.last().second.sort)
    }

    @Test
    fun `failed sort refresh keeps old wall, reverts highlight and emits a notice`() = runTest(dispatcher) {
        val bili = RecordingProvider(id = "bili")
        val (vm, _) = viewModelWithProviders(listOf(bili))
        advanceUntilIdle()

        vm.useKeyword("猫")
        advanceUntilIdle()
        val oldCount = vm.state.value.results.size
        assertTrue(oldCount > 0)
        assertEquals(dev.waylon.weft.core.provider.SearchSort.Relevance, vm.state.value.filter.sort)

        // 改排序的这次刷新失败：旧结果保留、高亮回退到上次成功的「综合」、给一条不占位的轻提示。
        bili.failNextCalls = 1
        vm.setSort(dev.waylon.weft.core.provider.SearchSort.Views)
        advanceUntilIdle()

        assertEquals(oldCount, vm.state.value.results.size, "排序刷新失败不能清空旧结果墙")
        assertEquals(
            dev.waylon.weft.core.provider.SearchSort.Relevance,
            vm.state.value.filter.sort,
            "失败后排序高亮必须回退到上次成功项，避免高亮与数据不符",
        )
        assertTrue(vm.state.value.notice?.isNotBlank() == true, "失败要给一条瞬时提示")
        vm.consumeNotice()
        assertEquals(null, vm.state.value.notice)

        // 恢复后再选「最多播放」能成功，且新排序真实下发。
        vm.setSort(dev.waylon.weft.core.provider.SearchSort.Views)
        advanceUntilIdle()
        assertEquals(dev.waylon.weft.core.provider.SearchSort.Views, vm.state.value.filter.sort)
        assertEquals(dev.waylon.weft.core.provider.SearchSort.Views, bili.calls.last().second.sort)
    }

    @Test
    fun `a single source without server filters hides the filter row`() = runTest(dispatcher) {
        val plain = PlainProvider(id = "acfun")
        val (vm, _) = viewModel(plain)
        advanceUntilIdle()

        vm.useKeyword("猫")
        advanceUntilIdle()

        assertFalse(vm.state.value.filterSupported, "不支持排序的源不该摆出排序控件")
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
    fun `changing the sort after an ai search also keeps the rewritten query`() = runTest(dispatcher) {
        val provider = RecordingProvider()
        val (vm, _) = viewModel(provider, FakeParser(SearchIntent(keywords = "纪录片", maxDurationSec = 1_200)))
        advanceUntilIdle()

        vm.onQueryChange("找点一集二十分钟以内的纪录片看看")
        vm.submitWithAi()
        advanceUntilIdle()

        vm.setSort(dev.waylon.weft.core.provider.SearchSort.Latest)
        advanceUntilIdle()

        assertEquals("纪录片", provider.calls.last().first, "改排序也不能退回原话")
        assertEquals(
            dev.waylon.weft.core.provider.SearchSort.Latest,
            provider.calls.last().second.sort,
            "排序要真的下发到服务端",
        )
        assertEquals(1_200, vm.state.value.aiIntent?.maxDurationSec, "AI 的秒级时长由本地持有，改排序不该清掉它")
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

    @Test
    fun `load more stops when upstream keeps returning the same page`() = runTest(dispatcher) {
        // 上游忽略页码：每一页都返回第 1 页那两条，却一直声称还有下一页。
        val provider = RecordingProvider(perPage = 2, repeatIgnoredPage = true)
        val (vm, _) = viewModel(provider)
        advanceUntilIdle()
        vm.useKeyword("动画")
        advanceUntilIdle()
        assertEquals(2, vm.state.value.results.size)
        assertTrue(vm.state.value.hasMore)

        vm.loadMore()
        advanceUntilIdle()

        assertEquals(2, vm.state.value.results.size, "重复页不能追加出重复卡片")
        assertFalse(
            vm.state.value.hasMore,
            "整页没有新 id 必须诚实到底，不能被上游的 hasMore 带着无限翻",
        )
        assertFalse(vm.state.value.loadMoreError)
        val callsAfterStop = provider.calls.size
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(callsAfterStop, provider.calls.size, "到底后不应再发请求")
    }

    @Test
    fun `failed load more keeps results and can be retried`() = runTest(dispatcher) {
        val provider = RecordingProvider(perPage = 2, totalPages = 2)
        provider.failFromPage = 2
        val (vm, _) = viewModel(provider)
        advanceUntilIdle()
        vm.useKeyword("动画")
        advanceUntilIdle()
        assertEquals(2, vm.state.value.results.size)
        assertTrue(vm.state.value.hasMore)

        vm.loadMore()
        advanceUntilIdle()
        assertTrue(vm.state.value.loadMoreError, "分页失败要在列表底部给重试，不能静默吞掉")
        assertEquals(2, vm.state.value.results.size, "失败不能清空已经加载的结果")
        assertTrue(vm.state.value.hasMore, "失败后仍可重试同一页，hasMore 不能丢")

        provider.failFromPage = null
        vm.loadMore()
        advanceUntilIdle()
        assertFalse(vm.state.value.loadMoreError)
        assertEquals(4, vm.state.value.results.size)
        assertFalse(vm.state.value.hasMore)
    }

    @Test
    fun `slow first search is discarded when a newer query starts`() = runTest(dispatcher) {
        // 真机复现（PeerTube 慢源）：输入后先闪「没有内容」、没有 loading，一两秒后结果才到。
        // 根因是旧防抖协程被取消后无条件把 loading 复位。这里让旧词首屏挂起，再发新词。
        val oldGate = CompletableDeferred<FeedPage>()
        val provider = GatedSearchProvider(mapOf("旧词#1" to oldGate))
        val (vm, _) = viewModel(provider)
        advanceUntilIdle()

        vm.useKeyword("旧词")
        advanceUntilIdle()
        assertTrue(vm.state.value.loading, "慢源首屏在途必须明确显示 loading，不能闪空态")
        assertTrue(vm.state.value.results.isEmpty())

        vm.useKeyword("新词")
        advanceUntilIdle()
        assertFalse(vm.state.value.loading)
        assertEquals(
            listOf("新词 p1 #1", "新词 p1 #2"),
            vm.state.value.results.map { it.title },
            "新词立即返回后墙上只能是新词结果",
        )

        // 旧词首屏此时才晚到（不可中断网络）：代际校验必须丢弃，不能覆盖新词、不能把 loading 打回。
        oldGate.complete(
            FeedPage(
                listOf(MediaItem(id = MediaId("gate", "old-late"), title = "旧词晚到")),
                nextPage = null,
            ),
        )
        advanceUntilIdle()

        assertEquals(2, vm.state.value.results.size, "过期首屏不得覆盖新词结果")
        assertTrue(vm.state.value.results.none { it.title.contains("旧词") })
        assertFalse(vm.state.value.loading)
    }

    @Test
    fun `debounce window shows pending loading instead of the previous empty state`() = runTest(dispatcher) {
        // 真机复现（PeerTube 慢源）：输入后先闪「没有内容」，一两秒后结果才到，且没有 loading。
        // 打字后 450ms 防抖窗口内请求尚未发出，但状态必须已是 pending：无结果时 UI 显示加载，
        // 不能把上一次搜索的空态当成这一轮的终态。
        val provider = RecordingProvider()
        val (vm, _) = viewModel(provider)
        advanceUntilIdle()

        vm.onQueryChange("三体")

        assertTrue(vm.state.value.pending, "防抖等待窗口必须有明确忙态，不能停留在上一次的空结果")
        assertFalse(vm.state.value.loading, "防抖窗口内请求还没发出，loading 由 submit 正式置位")
        assertEquals(0, provider.calls.size, "450ms 防抖内不应发请求")

        advanceUntilIdle()

        assertFalse(vm.state.value.pending)
        assertFalse(vm.state.value.loading)
        assertEquals(1, provider.calls.size)
        assertEquals(2, vm.state.value.results.size)
    }

    @Test
    fun `debounced typing keeps the old wall while the new query is in flight`() = runTest(dispatcher) {
        // 已有结果时继续打字：防抖自动搜索走后台刷新（refreshing + 顶部细进度条），
        // 新结果返回前保留旧墙，不卸载网格、不闪空态、不丢焦点。
        val dogGate = CompletableDeferred<FeedPage>()
        val provider = GatedSearchProvider(mapOf("狗#1" to dogGate))
        val (vm, _) = viewModel(provider)
        advanceUntilIdle()

        vm.useKeyword("猫")
        advanceUntilIdle()
        assertEquals(2, vm.state.value.results.size)
        val oldIds = vm.state.value.results.map { it.id.toString() }

        vm.onQueryChange("狗")
        // 只推进 450ms 防抖窗口，不能用 advanceUntilIdle：后者会把虚拟时钟快进越过
        // ProviderHub 的 20s 搜索超时；闸门以 NonCancellable 模拟不可中断网络，超时一旦
        // 触发，闸门完成后这次成功会被当成超时取消而丢弃（测试时钟与超时的交互，非生产缺陷）。
        advanceTimeBy(450)
        runCurrent() // 让防抖续体一路执行到「狗」的闸门挂起

        val during = vm.state.value
        assertTrue(during.refreshing, "有旧结果的自动搜索应是后台刷新，而不是整页 loading 拆墙")
        assertFalse(during.loading)
        assertEquals(oldIds, during.results.map { it.id.toString() }, "新结果落地前旧墙必须保留")

        dogGate.complete(
            FeedPage(
                listOf(MediaItem(id = MediaId("gate", "dog-1"), title = "狗")),
                nextPage = null,
            ),
        )
        advanceUntilIdle()

        val after = vm.state.value
        assertEquals(listOf("狗"), after.results.map { it.title })
        assertFalse(after.refreshing)
        assertFalse(after.pending)
    }

    @Test
    fun `in flight paging is discarded when the query changes`() = runTest(dispatcher) {
        // 分页加载更多途中换词 / 切源：旧词第 2 页晚到也不得 merge 进新词结果墙。
        val page2Gate = CompletableDeferred<FeedPage>()
        val provider = GatedSearchProvider(mapOf("旧词#2" to page2Gate))
        val (vm, _) = viewModel(provider)
        advanceUntilIdle()

        vm.useKeyword("旧词")
        advanceUntilIdle()
        assertEquals(2, vm.state.value.results.size)
        assertTrue(vm.state.value.hasMore)

        vm.loadMore()
        advanceUntilIdle()
        assertTrue(vm.state.value.loadingMore, "旧词第 2 页在途，尾部应是加载中")

        vm.useKeyword("新词")
        advanceUntilIdle()
        val switched = vm.state.value
        assertEquals(listOf("新词 p1 #1", "新词 p1 #2"), switched.results.map { it.title })
        assertFalse(switched.loadingMore, "换词后旧分页的 loadingMore 必须复位，否则会卡住后续分页")

        page2Gate.complete(
            FeedPage(
                listOf(MediaItem(id = MediaId("gate", "old-p2"), title = "旧词第二页")),
                nextPage = null,
            ),
        )
        advanceUntilIdle()

        val finalState = vm.state.value
        assertEquals(2, finalState.results.size, "旧词分页晚到不得追加到新词结果")
        assertTrue(finalState.results.none { it.title.contains("旧词") })
        assertFalse(finalState.loadingMore)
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
    ): Pair<SearchViewModel, WeftStore> = viewModelWithProviders(providers, store, parser)

    private fun viewModelWithProviders(
        providers: List<VideoProvider>,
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

        // 默认当前站点是第一个源 B站：只查 B站，不做跨源融合
        vm.useKeyword("猫")
        advanceUntilIdle()
        assertEquals(1, bili.calls.size)
        assertEquals(0, acfun.calls.size)
        assertEquals(2, vm.state.value.results.size)
        assertTrue(vm.state.value.hasMore)

        // 切到 A站：不是本地过滤，而是只对 A站 重新发起一次独立搜索，分页游标属于 A站
        vm.setScope("acfun")
        advanceUntilIdle()
        assertEquals(1, bili.calls.size, "切到 A站后不该再请求 B站")
        assertEquals(1, acfun.calls.size)
        assertEquals(3, vm.state.value.results.size)
        assertTrue(vm.state.value.results.all { it.id.providerId == "acfun" })
        assertFalse(vm.state.value.hasMore, "A站只有一页，到底就是 false，不能沿用 B站的 hasMore")

        // 切回 B站：重新拿 B站第一页，分页游标重新属于 B站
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
        // 选一个非默认源：默认源 bili 与初始值相同会被幂等短路，这里要验证的是「用户切换被记住」
        vm1.setScope("acfun")
        advanceUntilIdle()
        assertEquals("acfun", firstStore.settings.value.searchScopeProvider)

        // 用同一磁盘目录新建 store + VM，模拟下次进入搜索页
        val secondStore = WeftStore(path, nowMs = { 0L })
        val (vm2, _) = viewModelWith(listOf(bili, acfun), store = secondStore)
        advanceUntilIdle()
        assertEquals("acfun", vm2.state.value.sourceFilter)
    }

    @Test
    fun `enabling a search source later updates scopes and allows switching without recreating vm`() = runTest(dispatcher) {
        val store = store()
        store.load()
        // 先关掉 peertube，模拟「源管理里默认没开 / 用户刚打开」的前后变化。
        store.setProviderEnabled("peertube", false)

        val bili = RecordingProvider(id = "bili")
        val pt = RecordingProvider(id = "peertube")
        // 与真实 AppModule 一致：hub 的启用集合实时读 store，而不是构造时固定一份。
        val hub = ProviderHub(listOf(bili, pt), enabledIds = { store.settings.value.enabledProviderIds })
        val vm = SearchViewModel(hub, store, null)
        advanceUntilIdle()

        assertEquals(listOf("bili"), vm.state.value.scopes.map { it.id }, "peertube 关闭时不应出现在搜索作用域")

        store.setProviderEnabled("peertube", true)
        advanceUntilIdle()
        assertEquals(
            listOf("bili", "peertube"),
            vm.state.value.scopes.map { it.id },
            "源管理新开源后，常驻搜索 VM 无需重建即可搜到它",
        )

        vm.setScope("peertube")
        advanceUntilIdle()
        assertEquals("peertube", vm.state.value.sourceFilter)
        vm.useKeyword("linux")
        advanceUntilIdle()
        assertEquals(1, pt.calls.size, "切到新开源后搜索应只打给它")
        assertEquals(0, bili.calls.size)
    }
}

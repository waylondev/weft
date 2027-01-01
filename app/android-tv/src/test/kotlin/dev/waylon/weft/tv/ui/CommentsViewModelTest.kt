package dev.waylon.weft.tv.ui

import dev.waylon.weft.core.model.Capability
import dev.waylon.weft.core.model.CommentPage
import dev.waylon.weft.core.model.Container
import dev.waylon.weft.core.model.FeedPage
import dev.waylon.weft.core.model.FeedSection
import dev.waylon.weft.core.model.MediaComment
import dev.waylon.weft.core.model.MediaDetail
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.model.PlaybackCandidate
import dev.waylon.weft.core.model.PlaybackSpec
import dev.waylon.weft.core.model.Quality
import dev.waylon.weft.core.provider.CommentSort
import dev.waylon.weft.core.provider.ProviderHub
import dev.waylon.weft.core.provider.VideoProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 评论的分页与去重。
 *
 * 上游按热度排序，两次请求之间排序会抖：同一条评论可能出现在第 1 页和第 2 页。
 * 这个去重不做的话，用户按三次「再看一批」就会看到同一批评论重复三遍。
 * 分页游标是不透明字符串（B站最新序是递减大整数），测试用 null 表示首页、"2" 表示第二页。
 */
class CommentsViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private class FakeProvider(
        private val pages: Map<String?, CommentPage> = emptyMap(),
        /** 「最新」序的页；不传就等于这个源给不出最新序。 */
        private val newest: Map<String?, CommentPage> = emptyMap(),
        private val fail: Boolean = false,
        /** 命中这些游标（含首页 null）的请求失败，用来模拟"首页成功、续页失败后恢复"。 */
        val failCursors: MutableSet<String?> = mutableSetOf(),
    ) : VideoProvider {

        /** 依次收到过哪些请求，用来断言"换档会从头重取"。 */
        val requested = mutableListOf<Pair<CommentSort, String?>>()

        override val id: String = "fake"
        override val displayName: String = "假源"
        override val capabilities: Set<Capability> = setOf(Capability.FEED, Capability.COMMENT)

        override suspend fun home(): List<FeedSection> = emptyList()
        override suspend fun search(query: String, page: Int): FeedPage = FeedPage(emptyList())
        override suspend fun detail(id: MediaId): MediaDetail = MediaDetail(id = id, title = id.value)
        override suspend fun resolve(id: MediaId, quality: Quality): PlaybackSpec =
            PlaybackSpec(listOf(PlaybackCandidate("https://x/y.mp4", Container.PROGRESSIVE)))

        override suspend fun comments(id: MediaId, cursor: String?, sort: CommentSort): CommentPage {
            requested += sort to cursor
            if (fail || cursor in failCursors) error("评论炸了")
            val source = if (sort == CommentSort.Newest) newest else pages
            return source[cursor] ?: CommentPage(emptyList(), 0, null)
        }
    }

    private fun comment(id: Long) = MediaComment(
        id = "c$id",
        author = "u$id",
        avatarUrl = "https://x/a.png",
        text = "第 $id 条",
    )

    private fun vm(provider: FakeProvider): CommentsViewModel {
        val hub = ProviderHub(listOf(provider), enabledIds = { setOf(provider.id) })
        return CommentsViewModel(hub, MediaId("fake", "BV1"))
    }

    @Test
    fun `first page loads with total and a next cursor`() = runTest(dispatcher) {
        val provider = FakeProvider(
            mapOf(null to CommentPage(listOf(comment(1), comment(2)), total = 2487, nextCursor = "2")),
        )
        val viewModel = vm(provider)
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(listOf("c1", "c2"), state.items.map { it.id })
        assertEquals(2487, state.total)
        assertEquals("2", state.nextCursor)
        assertTrue(state.canLoadMore)
    }

    @Test
    fun `loading more dedupes items the upstream repeated`() = runTest(dispatcher) {
        // 热度排序抖动：第 1 页的第 2 条又出现在第 2 页
        val provider = FakeProvider(
            mapOf(
                null to CommentPage(listOf(comment(1), comment(2)), total = 10, nextCursor = "2"),
                "2" to CommentPage(listOf(comment(2), comment(3)), total = 10, nextCursor = "3"),
            ),
        )
        val viewModel = vm(provider)
        advanceUntilIdle()

        viewModel.loadMore()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(listOf("c1", "c2", "c3"), state.items.map { it.id }, "重复的评论必须被吞掉")
        assertEquals("3", state.nextCursor)
    }

    @Test
    fun `a page that adds nothing stops even if upstream keeps a cursor`() = runTest(dispatcher) {
        // 假游标 / 精选预览：第二页整页都是首页那两条，且仍给 next。
        // 不去重收口就会拿着同一个游标无限自动续页。
        val provider = FakeProvider(
            mapOf(
                null to CommentPage(listOf(comment(1), comment(2)), total = 4801, nextCursor = "3366"),
                "3366" to CommentPage(listOf(comment(1), comment(2)), total = 4801, nextCursor = "3367"),
            ),
        )
        val viewModel = vm(provider)
        advanceUntilIdle()

        viewModel.loadMore()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(listOf("c1", "c2"), state.items.map { it.id })
        assertNull(state.nextCursor, "整页零新增必须收口，不能继续请求假游标")
        assertTrue(!state.canLoadMore)
    }

    @Test
    fun `a closed comment section shows as empty not as an error`() = runTest(dispatcher) {
        val viewModel = vm(FakeProvider(mapOf(null to CommentPage(emptyList(), total = 0, nextCursor = null))))
        advanceUntilIdle()

        val state = viewModel.state.value
        assertTrue(state.empty, "没人评论和接口挂了是两回事")
        assertNull(state.error)
        assertNull(state.nextCursor, "没有下一页时不能露出「再看一批」")
    }

    @Test
    fun `failure keeps the words human and offers no retry handle`() = runTest(dispatcher) {
        val viewModel = vm(FakeProvider(emptyMap(), fail = true))
        advanceUntilIdle()

        val state = viewModel.state.value
        assertTrue(state.error != null)
        assertNull(state.nextCursor)
        assertTrue(!state.canLoadMore)
    }

    @Test
    fun `failed load more keeps loaded comments and retries from the same cursor`() = runTest(dispatcher) {
        // 首页成功、第二页失败：已加载评论与游标保留，底部给重试；上游恢复后从同一游标接上。
        val provider = FakeProvider(
            pages = mapOf(
                null to CommentPage(listOf(comment(1), comment(2)), total = 10, nextCursor = "2"),
                "2" to CommentPage(listOf(comment(3)), total = 10, nextCursor = "3"),
            ),
            failCursors = mutableSetOf("2"),
        )
        val viewModel = vm(provider)
        advanceUntilIdle()
        assertEquals(listOf("c1", "c2"), viewModel.state.value.items.map { it.id })

        viewModel.loadMore()
        advanceUntilIdle()

        val failed = viewModel.state.value
        assertEquals(listOf("c1", "c2"), failed.items.map { it.id }, "续页失败不能吞掉已加载评论")
        assertEquals("2", failed.nextCursor, "游标保留，重试才能从同一页继续")
        assertTrue(failed.appendError != null, "续页失败要在列表底部给可重试提示")
        assertFalse(failed.loadingMore)
        assertTrue(failed.canLoadMore)

        provider.failCursors.clear()
        viewModel.loadMore()
        advanceUntilIdle()

        val retried = viewModel.state.value
        assertEquals(listOf("c1", "c2", "c3"), retried.items.map { it.id })
        assertNull(retried.appendError)
        assertEquals("3", retried.nextCursor)
    }

    @Test
    fun `load more is ignored when there is no next cursor`() = runTest(dispatcher) {
        val viewModel = vm(FakeProvider(mapOf(null to CommentPage(listOf(comment(1)), total = 1, nextCursor = null))))
        advanceUntilIdle()

        viewModel.loadMore()
        advanceUntilIdle()
        assertEquals(1, viewModel.state.value.items.size)
    }

    @Test
    fun `items survive a media id with unusual characters`() = runTest(dispatcher) {
        // 直播/播单的 id 里带冒号与斜杠，最容易在拼 key 时出错
        val provider = FakeProvider(mapOf(null to CommentPage(listOf(comment(9)), total = 1, nextCursor = null)))
        val hub = ProviderHub(listOf(provider), enabledIds = { setOf(provider.id) })
        val viewModel = CommentsViewModel(hub, MediaId("fake", "live:21654762"))
        advanceUntilIdle()

        assertEquals(listOf("c9"), viewModel.state.value.items.map { it.id })
    }

    @Test
    fun `switching to newest refetches from the first cursor`() = runTest(dispatcher) {
        val provider = FakeProvider(
            mapOf(null to CommentPage(listOf(comment(1), comment(2)), total = 2487, nextCursor = "2")),
            newest = mapOf(null to CommentPage(listOf(comment(7)), total = 300, nextCursor = "2")),
        )
        val viewModel = vm(provider)
        advanceUntilIdle()

        viewModel.select(CommentSort.Newest)
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(CommentSort.Newest, state.sort)
        assertEquals(listOf("c7"), state.items.map { it.id }, "换档不能把热评那批留在屏幕上")
        assertEquals(1, state.items.size, "换档是从头取，不是往后接")
        val expectedRequests: List<Pair<CommentSort, String?>> = listOf(
            CommentSort.Hot to null,
            CommentSort.Newest to null,
        )
        assertEquals(
            expectedRequests,
            provider.requested,
            "换档只该取新档首页（游标 null）",
        )
    }

    @Test
    fun `selecting the sort already shown does not refetch`() = runTest(dispatcher) {
        val provider = FakeProvider(
            mapOf(null to CommentPage(listOf(comment(1)), total = 1, nextCursor = null)),
        )
        val viewModel = vm(provider)
        advanceUntilIdle()

        viewModel.select(CommentSort.Hot)
        advanceUntilIdle()

        assertEquals(1, provider.requested.size, "按已选中的那一档不该再发请求")
    }

    @Test
    fun `early stop copy is honest instead of claiming all comments loaded`() = runTest(dispatcher) {
        // 真机形态：total 几千条，游客/风控会话首页只给几条且没有下一页游标。
        val provider = FakeProvider(
            pages = mapOf(null to CommentPage(listOf(comment(1)), total = 5000, nextCursor = null)),
            newest = mapOf(null to CommentPage(listOf(comment(7)), total = 3, nextCursor = null)),
        )
        val viewModel = vm(provider)
        advanceUntilIdle()

        // total 远大于已加载且无游标：限流/精选预览，不能再笃定引导「切最新」，
        // 也不能写「已经到底了 · 全部 5000 条」。
        val hotLabel = viewModel.state.value.listEndLabel
        assertTrue(hotLabel.contains("精选") || hotLabel.contains("登录"), hotLabel)
        assertFalse(hotLabel.contains("已经到底"))

        viewModel.select(CommentSort.Newest)
        advanceUntilIdle()

        assertEquals(
            "暂时只加载到这些",
            viewModel.state.value.listEndLabel,
            "最新序只拿到部分时也不能谎称全部 3 条已看完",
        )
    }

    @Test
    fun `empty second page keeps known total and does not claim the end`() = runTest(dispatcher) {
        // 线上风控形态（2027-01-01 实测）：首页 3 条、all_count=1134、next=2；
        // 第二页 replies=[] 且不带 all_count（解析 total=0）、next=0。
        // 空续页不能用 0 覆盖总数，否则会误显示「已经到底了」并吞掉登录/精选引导。
        val provider = FakeProvider(
            pages = mapOf(
                null to CommentPage(listOf(comment(1), comment(2), comment(3)), total = 1134, nextCursor = "2"),
                "2" to CommentPage(emptyList(), total = 0, nextCursor = null),
            ),
        )
        val viewModel = vm(provider)
        advanceUntilIdle()

        viewModel.loadMore()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(listOf("c1", "c2", "c3"), state.items.map { it.id })
        assertEquals(1134, state.total, "空续页必须保留首页已知总数")
        assertNull(state.nextCursor)
        assertFalse(state.canLoadMore)
        assertFalse(state.listEndLabel.contains("已经到底"))
        assertTrue(state.listEndLabel.contains("精选") || state.listEndLabel.contains("登录"))
    }

    @Test
    fun `reaching the total says finished`() = runTest(dispatcher) {
        val provider = FakeProvider(
            newest = mapOf(
                null to CommentPage(
                    listOf(comment(1), comment(2), comment(3)),
                    total = 3,
                    nextCursor = null,
                ),
            ),
        )
        val viewModel = vm(provider)
        advanceUntilIdle()
        viewModel.select(CommentSort.Newest)
        advanceUntilIdle()

        assertEquals("已经到底了", viewModel.state.value.listEndLabel)
    }
}

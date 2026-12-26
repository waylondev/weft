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
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 评论的分页与去重。
 *
 * 上游按热度排序，两次请求之间排序会抖：同一条评论可能出现在第 1 页和第 2 页。
 * 这个去重不做的话，用户按三次「再看一批」就会看到同一批评论重复三遍。
 */
class CommentsViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private class FakeProvider(
        private val pages: Map<Int, CommentPage>,
        /** 「最新」序的页；不传就等于这个源给不出最新序。 */
        private val newest: Map<Int, CommentPage> = emptyMap(),
        private val fail: Boolean = false,
    ) : VideoProvider {

        /** 依次收到过哪些请求，用来断言"换档会从头重取"。 */
        val requested = mutableListOf<Pair<CommentSort, Int>>()

        override val id: String = "fake"
        override val displayName: String = "假源"
        override val capabilities: Set<Capability> = setOf(Capability.FEED, Capability.COMMENT)

        override suspend fun home(): List<FeedSection> = emptyList()
        override suspend fun search(query: String, page: Int): FeedPage = FeedPage(emptyList())
        override suspend fun detail(id: MediaId): MediaDetail = MediaDetail(id = id, title = id.value)
        override suspend fun resolve(id: MediaId, quality: Quality): PlaybackSpec =
            PlaybackSpec(listOf(PlaybackCandidate("https://x/y.mp4", Container.PROGRESSIVE)))

        override suspend fun comments(id: MediaId, page: Int, sort: CommentSort): CommentPage {
            requested += sort to page
            if (fail) error("评论炸了")
            val source = if (sort == CommentSort.Newest) newest else pages
            return source[page] ?: CommentPage(emptyList(), 0, null)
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
    fun `first page loads with total and a next page handle`() = runTest(dispatcher) {
        val provider = FakeProvider(
            mapOf(1 to CommentPage(listOf(comment(1), comment(2)), total = 2487, nextPage = 2)),
        )
        val viewModel = vm(provider)
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(listOf("c1", "c2"), state.items.map { it.id })
        assertEquals(2487, state.total)
        assertEquals(2, state.nextPage)
        assertTrue(state.canLoadMore)
    }

    @Test
    fun `loading more dedupes items the upstream repeated`() = runTest(dispatcher) {
        // 热度排序抖动：第 1 页的第 2 条又出现在第 2 页
        val provider = FakeProvider(
            mapOf(
                1 to CommentPage(listOf(comment(1), comment(2)), total = 10, nextPage = 2),
                2 to CommentPage(listOf(comment(2), comment(3)), total = 10, nextPage = 3),
            ),
        )
        val viewModel = vm(provider)
        advanceUntilIdle()

        viewModel.loadMore()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(listOf("c1", "c2", "c3"), state.items.map { it.id }, "重复的评论必须被吞掉")
        assertEquals(3, state.nextPage)
    }

    @Test
    fun `a closed comment section shows as empty not as an error`() = runTest(dispatcher) {
        val viewModel = vm(FakeProvider(mapOf(1 to CommentPage(emptyList(), total = 0, nextPage = null))))
        advanceUntilIdle()

        val state = viewModel.state.value
        assertTrue(state.empty, "没人评论和接口挂了是两回事")
        assertNull(state.error)
        assertNull(state.nextPage, "没有下一页时不能露出「再看一批」")
    }

    @Test
    fun `failure keeps the words human and offers no retry handle`() = runTest(dispatcher) {
        val viewModel = vm(FakeProvider(emptyMap(), fail = true))
        advanceUntilIdle()

        val state = viewModel.state.value
        assertTrue(state.error != null)
        assertNull(state.nextPage)
        assertTrue(!state.canLoadMore)
    }

    @Test
    fun `load more is ignored when there is no next page`() = runTest(dispatcher) {
        val viewModel = vm(FakeProvider(mapOf(1 to CommentPage(listOf(comment(1)), total = 1, nextPage = null))))
        advanceUntilIdle()

        viewModel.loadMore()
        advanceUntilIdle()
        assertEquals(1, viewModel.state.value.items.size)
    }

    @Test
    fun `items survive a media id with unusual characters`() = runTest(dispatcher) {
        // 直播/播单的 id 里带冒号与斜杠，最容易在拼 key 时出错
        val provider = FakeProvider(mapOf(1 to CommentPage(listOf(comment(9)), total = 1, nextPage = null)))
        val hub = ProviderHub(listOf(provider), enabledIds = { setOf(provider.id) })
        val viewModel = CommentsViewModel(hub, MediaId("fake", "live:21654762"))
        advanceUntilIdle()

        assertEquals(listOf("c9"), viewModel.state.value.items.map { it.id })
    }

    @Test
    fun `switching to newest refetches from the first page`() = runTest(dispatcher) {
        val provider = FakeProvider(
            mapOf(1 to CommentPage(listOf(comment(1), comment(2)), total = 2487, nextPage = 2)),
            newest = mapOf(1 to CommentPage(listOf(comment(7)), total = 300, nextPage = 2)),
        )
        val viewModel = vm(provider)
        advanceUntilIdle()

        viewModel.select(CommentSort.Newest)
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(CommentSort.Newest, state.sort)
        assertEquals(listOf("c7"), state.items.map { it.id }, "换档不能把热评那批留在屏幕上")
        assertEquals(1, state.items.size, "换档是从头取，不是往后接")
        assertEquals(
            listOf(CommentSort.Hot to 1, CommentSort.Newest to 1),
            provider.requested,
            "换档只该取新档第 1 页",
        )
    }

    @Test
    fun `selecting the sort already shown does not refetch`() = runTest(dispatcher) {
        val provider = FakeProvider(
            mapOf(1 to CommentPage(listOf(comment(1)), total = 1, nextPage = null)),
        )
        val viewModel = vm(provider)
        advanceUntilIdle()

        viewModel.select(CommentSort.Hot)
        advanceUntilIdle()

        assertEquals(1, provider.requested.size, "按已选中的那一档不该再发请求")
    }

    @Test
    fun `newest list reaching its end says so instead of pretending more hot comments exist`() =
        runTest(dispatcher) {
            val provider = FakeProvider(
                mapOf(1 to CommentPage(listOf(comment(1)), total = 5000, nextPage = null)),
                newest = mapOf(1 to CommentPage(listOf(comment(7)), total = 3, nextPage = null)),
            )
            val viewModel = vm(provider)
            advanceUntilIdle()
            viewModel.select(CommentSort.Newest)
            advanceUntilIdle()

            assertEquals("已经到底了 · 全部 3 条", viewModel.state.value.listEndLabel)
        }
}

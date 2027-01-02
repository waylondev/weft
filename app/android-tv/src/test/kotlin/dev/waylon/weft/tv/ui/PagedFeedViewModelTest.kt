package dev.waylon.weft.tv.ui

import dev.waylon.weft.core.model.FeedPage
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.provider.ProviderHub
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
 * 公共分页状态机 [PagedFeedViewModel] 的契约测试。
 *
 * 合集分集页与作者合集 / 系列页共用同一套加载、去重、续页失败保留与重试约定，
 * 这里用一个不依赖具体 Provider 的测试子类固定行为，避免两个页面各自踩坑。
 */
class PagedFeedViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun item(id: String) = MediaItem(id = MediaId("fake", id), title = "视频 $id")

    private fun page(vararg ids: String, next: Int? = null) =
        FeedPage(ids.map { item(it) }, nextPage = next)

    private class TestViewModel(
        private val pages: Map<Int, FeedPage>,
        private val failPages: MutableSet<Int> = mutableSetOf(),
    ) : PagedFeedViewModel(
        ProviderHub(emptyList(), enabledIds = { emptySet() }),
        "fake",
    ) {
        /** 实际请求过的页码，用来断言失败后重试是否停在同一页。 */
        val requestedPages = mutableListOf<Int>()

        override suspend fun loadPage(page: Int, limit: Int): FeedPage {
            requestedPages += page
            if (page in failPages) error("page $page failed")
            return pages[page] ?: FeedPage(emptyList(), null)
        }
    }

    @Test
    fun `first page loads items and exposes next page`() = runTest(dispatcher) {
        val vm = TestViewModel(mapOf(1 to page("a", "b", next = 2)))
        advanceUntilIdle()

        val state = vm.state.value
        assertFalse(state.loading)
        assertEquals(listOf("a", "b"), state.items.map { it.id.value })
        assertTrue(state.hasMore)
        assertTrue(state.canLoadMore)
        assertFalse(state.loadingMore)
        assertNull(state.error)
        assertEquals(listOf(1), vm.requestedPages)
    }

    @Test
    fun `empty first page is an empty state not an error`() = runTest(dispatcher) {
        val vm = TestViewModel(mapOf(1 to page(next = null)))
        advanceUntilIdle()

        val state = vm.state.value
        assertTrue(state.empty)
        assertNull(state.error)
        assertFalse(state.hasMore)
        assertFalse(state.canLoadMore)
    }

    @Test
    fun `first page failure shows full error and load retries from page one`() = runTest(dispatcher) {
        val failPages = mutableSetOf(1)
        val vm = TestViewModel(mapOf(1 to page("a", next = null)), failPages)
        advanceUntilIdle()

        val failed = vm.state.value
        assertFalse(failed.loading)
        assertTrue(failed.items.isEmpty())
        assertTrue(failed.error != null)
        assertFalse(failed.empty, "首屏报错时不能同时显示空态")
        assertFalse(failed.canLoadMore)

        failPages.clear()
        vm.load()
        advanceUntilIdle()

        val retried = vm.state.value
        assertNull(retried.error)
        assertEquals(listOf("a"), retried.items.map { it.id.value })
        assertEquals(listOf(1, 1), vm.requestedPages, "整页重试必须从第一页重新请求")
    }

    @Test
    fun `load more appends and dedupes repeated cards`() = runTest(dispatcher) {
        val vm = TestViewModel(
            mapOf(
                1 to page("a", "b", next = 2),
                2 to page("b", "c", next = null),
            ),
        )
        advanceUntilIdle()

        vm.loadMore()
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(listOf("a", "b", "c"), state.items.map { it.id.value }, "翻页抖动重复的卡片要吞掉")
        assertFalse(state.hasMore)
        assertFalse(state.canLoadMore)
        assertNull(state.loadMoreFailure)
        assertEquals(listOf(1, 2), vm.requestedPages)
    }

    @Test
    fun `failed load more keeps items and page and manual retry succeeds`() = runTest(dispatcher) {
        // 回归：续页失败后墙尾「重试」按钮调的是 loadMore()，旧实现被 loadMoreFailure
        // 的防重入判断直接挡回，焦点送到重试按钮却按不动。
        val failPages = mutableSetOf(2)
        val vm = TestViewModel(
            mapOf(
                1 to page("a", "b", next = 2),
                2 to page("c", next = 3),
            ),
            failPages,
        )
        advanceUntilIdle()

        vm.loadMore()
        advanceUntilIdle()

        val failed = vm.state.value
        assertEquals(listOf("a", "b"), failed.items.map { it.id.value }, "续页失败不能吞掉已加载内容")
        assertFalse(failed.loadingMore)
        assertTrue(failed.loadMoreFailure != null, "墙尾要给出可重试的错误态")
        assertFalse(failed.canLoadMore, "失败后关闭自动触底，避免失败→自动重试循环")
        assertEquals(listOf(1, 2), vm.requestedPages)

        failPages.clear()
        vm.loadMore()
        advanceUntilIdle()

        val retried = vm.state.value
        assertEquals(listOf("a", "b", "c"), retried.items.map { it.id.value })
        assertNull(retried.loadMoreFailure)
        assertTrue(retried.hasMore)
        assertEquals(
            listOf(1, 2, 2),
            vm.requestedPages,
            "手动重试必须从失败的第 2 页继续，不能跳到第 3 页",
        )
    }

    @Test
    fun `load more is ignored when there is no next page`() = runTest(dispatcher) {
        val vm = TestViewModel(mapOf(1 to page("a", next = null)))
        advanceUntilIdle()

        vm.loadMore()
        advanceUntilIdle()

        assertEquals(listOf(1), vm.requestedPages)
        assertEquals(1, vm.state.value.items.size)
    }

    @Test
    fun `load resets items and page and clears append failure`() = runTest(dispatcher) {
        val failPages = mutableSetOf(2)
        val vm = TestViewModel(
            mapOf(
                1 to page("a", next = 2),
                2 to page("b", next = null),
            ),
            failPages,
        )
        advanceUntilIdle()

        vm.loadMore()
        advanceUntilIdle()
        assertTrue(vm.state.value.loadMoreFailure != null)
        assertEquals(listOf("a"), vm.state.value.items.map { it.id.value })

        failPages.clear()
        vm.load()
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(listOf("a"), state.items.map { it.id.value })
        assertNull(state.loadMoreFailure)
        assertNull(state.error)
        assertTrue(state.hasMore, "重置回第一页后仍可继续翻页")
        assertEquals(listOf(1, 2, 1), vm.requestedPages)
    }

    @Test
    fun `repeated load more while loading is ignored`() = runTest(dispatcher) {
        val vm = TestViewModel(
            mapOf(
                1 to page("a", next = 2),
                2 to page("b", next = null),
            ),
        )
        advanceUntilIdle()

        // loadMore 在 launch 前已同步把 loadingMore 置 true，紧接着的重复触发必须被挡。
        vm.loadMore()
        vm.loadMore()
        advanceUntilIdle()

        assertEquals(listOf(1, 2), vm.requestedPages)
        assertEquals(listOf("a", "b"), vm.state.value.items.map { it.id.value })
    }
}

package dev.waylon.weft.tv.ui

import dev.waylon.weft.core.model.Capability
import dev.waylon.weft.core.model.Container
import dev.waylon.weft.core.model.Episode
import dev.waylon.weft.core.model.FeedPage
import dev.waylon.weft.core.model.FeedSection
import dev.waylon.weft.core.model.MediaDetail
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.model.PlaybackCandidate
import dev.waylon.weft.core.model.PlaybackSpec
import dev.waylon.weft.core.model.PagedState
import dev.waylon.weft.core.model.ProviderError
import dev.waylon.weft.core.model.Quality
import dev.waylon.weft.core.model.RelatedPage
import dev.waylon.weft.core.provider.CloudFavoriteProvider
import dev.waylon.weft.core.provider.ProviderHub
import dev.waylon.weft.core.provider.RelatedProvider
import dev.waylon.weft.core.provider.VideoProvider
import dev.waylon.weft.core.store.HistoryEntry
import dev.waylon.weft.core.store.WeftStore
import kotlinx.coroutines.Dispatchers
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
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 详情页：主体与"锦上添花"的边界。
 *
 * 相关推荐、评论入口这些是附加能力，它们的失败不该让详情页变成错误页——
 * 这条边界最容易在重构里被抹掉，所以钉在这里。
 */
class DetailViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private class FakeProvider(
        private val detailFails: ProviderError? = null,
        private val relatedFails: Boolean = false,
        private val related: List<MediaItem> = emptyList(),
        private val relatedMore: List<MediaItem> = emptyList(),
        private val relatedNext: Int? = null,
        private val comment: Boolean = true,
        private val cloudResult: Boolean = true,
        private val cloudThrows: Boolean = false,
    ) : VideoProvider, RelatedProvider, CloudFavoriteProvider {

        /** 每次云端收藏同步的目标状态（true=收藏，false=取消）。 */
        val cloudCalls = mutableListOf<Boolean>()

        /** 第 2 页前 N 次请求抛网络异常，用于模拟「翻页失败后重试成功」。 */
        var secondPageFailures = 0

        override val id: String = "fake"
        override val displayName: String = "假源"
        override val capabilities: Set<Capability> =
            if (comment) setOf(Capability.FEED, Capability.COMMENT) else setOf(Capability.FEED)

        override suspend fun home(): List<FeedSection> = emptyList()
        override suspend fun search(query: String, page: Int): FeedPage = FeedPage(emptyList())

        override suspend fun detail(id: MediaId): MediaDetail {
            detailFails?.let { throw it }
            return MediaDetail(
                id = id,
                title = "某部片子",
                summary = "简介",
                episodes = listOf(Episode("e1", "第 1 话", 1), Episode("e2", "第 2 话", 2)),
            )
        }

        override suspend fun resolve(id: MediaId, quality: Quality): PlaybackSpec =
            PlaybackSpec(listOf(PlaybackCandidate("https://x/y.mp4", Container.PROGRESSIVE)))

        override suspend fun relatedPage(id: MediaId, page: Int, limit: Int): RelatedPage {
            if (relatedFails) error("相关推荐炸了")
            if (page == 2 && secondPageFailures > 0) {
                secondPageFailures--
                throw ProviderError.Network("page2 down")
            }
            val items = when (page) {
                1 -> related
                2 -> relatedMore
                else -> emptyList()
            }
            // 只模拟「第 1 页声明有下一页、第 2 页到底」；page>2 不再给游标。
            val next = if (page == 1) relatedNext else null
            return RelatedPage(items, next)
        }

        override suspend fun setCloudFavorite(id: MediaId, added: Boolean): Boolean {
            cloudCalls += added
            if (cloudThrows) error("云端收藏炸了")
            return cloudResult
        }
    }

    private fun store() = WeftStore(
        "/tmp/weft-detail-test-${Random.nextLong()}".toPath(),
        nowMs = { 5_000L },
    )

    private fun vm(
        provider: FakeProvider = FakeProvider(),
        store: WeftStore = store(),
        id: MediaId = MediaId("fake", "BV1"),
    ): Triple<DetailViewModel, WeftStore, FakeProvider> {
        val hub = ProviderHub(listOf(provider), enabledIds = { setOf(provider.id) })
        return Triple(DetailViewModel(hub, store, id), store, provider)
    }

    @Test
    fun `detail loads with resume point and comment capability`() = runTest(dispatcher) {
        val store = store()
        store.load()
        store.recordProgress(
            HistoryEntry(
                providerId = "fake",
                mediaId = "BV1",
                title = "某部片子",
                episodeId = "e2",
                positionMs = 120_000,
                durationMs = 600_000,
            ),
        )

        val (viewModel, _) = vm(store = store)
        advanceUntilIdle()

        val state = viewModel.state.value
        assertFalse(state.loading)
        assertNotNull(state.detail)
        assertEquals(120_000, state.resumeMs, "从历史进详情页要给「继续看」的位置")
        assertTrue(state.commentsSupported, "源声明了评论能力，入口就该出现")
        assertEquals("e1", state.detail.playableId, "有分集时播放的是第一集，不是容器 id")
    }

    @Test
    fun `finished content resumes from the start`() = runTest(dispatcher) {
        val store = store()
        store.load()
        // 看到片尾 = 看完了，下次从头
        store.recordProgress(
            HistoryEntry(
                providerId = "fake",
                mediaId = "BV1",
                title = "某部片子",
                positionMs = 599_000,
                durationMs = 600_000,
            ),
        )

        val (viewModel, _) = vm(store = store)
        advanceUntilIdle()
        assertEquals(0, viewModel.state.value.resumeMs)
    }

    @Test
    fun `detail failure is translated into human words`() = runTest(dispatcher) {
        val (viewModel, _) = vm(FakeProvider(detailFails = ProviderError.RegionBlocked("地区")))
        advanceUntilIdle()

        val state = viewModel.state.value
        assertFalse(state.loading)
        assertNull(state.detail)
        // 地区受限统一走 ContentMessages：「当前地区暂时无法访问该内容。」，不把 -10403 甩给用户。
        assertTrue(state.error!!.contains("无法访问"), "别把上游的 -10403 直接甩给用户，实际：${state.error}")
    }

    @Test
    fun `related failing does not break the page`() = runTest(dispatcher) {
        val (viewModel, _) = vm(FakeProvider(relatedFails = true))
        advanceUntilIdle()

        val state = viewModel.state.value
        assertNotNull(state.detail, "相关推荐是附加能力，它挂了详情页照样要能看")
        assertNull(state.error)
        assertTrue(state.related.isEmpty())
    }

    @Test
    fun `related never contains the item itself`() = runTest(dispatcher) {
        val self = MediaItem(MediaId("fake", "BV1"), "它自己")
        val other = MediaItem(MediaId("fake", "BV2"), "别的片子")
        val (viewModel, _) = vm(FakeProvider(related = listOf(self, other)))
        advanceUntilIdle()

        assertEquals(listOf("别的片子"), viewModel.state.value.related.map { it.title })
    }

    @Test
    fun `related paging appends dedupes and reaches end`() = runTest(dispatcher) {
        val first = listOf(
            MediaItem(MediaId("fake", "r1"), "一"),
            MediaItem(MediaId("fake", "r2"), "二"),
        )
        // r2 在第二页重复出现，验证按 id 去重；r3 是新内容。
        val second = listOf(
            MediaItem(MediaId("fake", "r2"), "二重复"),
            MediaItem(MediaId("fake", "r3"), "三"),
        )
        val (viewModel, _, _) = vm(
            FakeProvider(related = first, relatedMore = second, relatedNext = 2),
        )
        advanceUntilIdle()
        assertEquals(listOf("一", "二"), viewModel.state.value.related.map { it.title })
        assertEquals(2, viewModel.state.value.relatedNextPage)

        viewModel.loadMoreRelated()
        advanceUntilIdle()

        assertEquals(listOf("一", "二", "三"), viewModel.state.value.related.map { it.title })
        assertNull(viewModel.state.value.relatedNextPage)
        assertTrue(viewModel.state.value.relatedPaged is PagedState.End)
    }

    @Test
    fun `related paging failure keeps rows and retries`() = runTest(dispatcher) {
        val first = listOf(MediaItem(MediaId("fake", "r1"), "一"))
        val second = listOf(MediaItem(MediaId("fake", "r2"), "二"))
        val provider = FakeProvider(related = first, relatedMore = second, relatedNext = 2)
        provider.secondPageFailures = 1
        val (viewModel, _, _) = vm(provider)
        advanceUntilIdle()

        viewModel.loadMoreRelated()
        advanceUntilIdle()

        val failed = viewModel.state.value
        assertEquals(listOf("一"), failed.related.map { it.title }, "翻页失败不能卸掉已加载横条")
        assertTrue(failed.relatedPaged is PagedState.Error, "翻页失败要在尾部给错误态")
        assertEquals(2, failed.relatedNextPage, "失败后游标保留，重试仍取第 2 页")

        viewModel.loadMoreRelated()
        advanceUntilIdle()

        val retried = viewModel.state.value
        assertEquals(listOf("一", "二"), retried.related.map { it.title })
        assertTrue(retried.relatedPaged is PagedState.End)
    }

    @Test
    fun `favorite toggles both ways and persists`() = runTest(dispatcher) {
        val (viewModel, store) = vm()
        advanceUntilIdle()

        viewModel.toggleFavorite()
        advanceUntilIdle()
        assertTrue(viewModel.state.value.favorite)
        assertTrue("fake:BV1" in store.favoriteKeys())

        viewModel.toggleFavorite()
        advanceUntilIdle()
        assertFalse(viewModel.state.value.favorite)
        assertTrue(store.favoriteKeys().isEmpty())
    }

    @Test
    fun `favorite needs the detail to be loaded first`() = runTest(dispatcher) {
        val (viewModel, store) = vm(FakeProvider(detailFails = ProviderError.NotFound("没了")))
        advanceUntilIdle()

        viewModel.toggleFavorite()
        advanceUntilIdle()
        assertTrue(store.favoriteKeys().isEmpty(), "详情没拿到就没有可收藏的标题，不该写脏数据")
    }

    @Test
    fun `logged in favorite syncs to cloud on add and remove`() = runTest(dispatcher) {
        val store = store()
        store.load()
        store.setProviderSession("fake", "SESSDATA=x; bili_jct=y")
        val (viewModel, _, provider) = vm(store = store)
        advanceUntilIdle()

        viewModel.toggleFavorite()
        advanceUntilIdle()
        assertTrue(viewModel.state.value.favorite)
        assertEquals(listOf(true), provider.cloudCalls, "收藏这一下要同步到云端")

        viewModel.toggleFavorite()
        advanceUntilIdle()
        assertFalse(viewModel.state.value.favorite)
        assertEquals(listOf(true, false), provider.cloudCalls, "取消收藏也要同步移除")
    }

    @Test
    fun `anonymous favorite stays local and never calls cloud`() = runTest(dispatcher) {
        val (viewModel, _, provider) = vm()
        advanceUntilIdle()

        viewModel.toggleFavorite()
        advanceUntilIdle()
        assertTrue(viewModel.state.value.favorite)
        assertTrue(provider.cloudCalls.isEmpty(), "未登录只写本地，不发起云端写")
    }

    @Test
    fun `cloud failure keeps local favorite and shows a notice`() = runTest(dispatcher) {
        val store = store()
        store.load()
        store.setProviderSession("fake", "SESSDATA=x; bili_jct=y")
        val (viewModel, _, _) = vm(FakeProvider(cloudResult = false), store)
        advanceUntilIdle()

        viewModel.toggleFavorite()
        advanceUntilIdle()
        assertTrue(viewModel.state.value.favorite, "云端失败不能回滚本地收藏")
        assertTrue("fake:BV1" in store.favoriteKeys())
        val notice = viewModel.state.value.notice
        assertNotNull(notice)
        assertTrue(notice.contains("云端"), "失败要就地说明，实际：$notice")
    }

    @Test
    fun `cloud exception does not break local favorite`() = runTest(dispatcher) {
        val store = store()
        store.load()
        store.setProviderSession("fake", "SESSDATA=x; bili_jct=y")
        val (viewModel, _, _) = vm(FakeProvider(cloudThrows = true), store)
        advanceUntilIdle()

        viewModel.toggleFavorite()
        advanceUntilIdle()
        assertTrue(viewModel.state.value.favorite)
        assertNotNull(viewModel.state.value.notice)
    }
}

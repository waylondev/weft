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
import dev.waylon.weft.core.model.ProviderError
import dev.waylon.weft.core.model.Quality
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
        private val comment: Boolean = true,
    ) : VideoProvider, RelatedProvider {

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

        override suspend fun related(id: MediaId, limit: Int): List<MediaItem> {
            if (relatedFails) error("相关推荐炸了")
            return related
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
    ): Pair<DetailViewModel, WeftStore> {
        val hub = ProviderHub(listOf(provider), enabledIds = { setOf(provider.id) })
        return DetailViewModel(hub, store, id) to store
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
        assertEquals("e1", state.detail?.playableId, "有分集时播放的是第一集，不是容器 id")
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
        assertTrue(state.error!!.contains("不可访问"), "别把上游的 -10403 直接甩给用户，实际：${state.error}")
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
}

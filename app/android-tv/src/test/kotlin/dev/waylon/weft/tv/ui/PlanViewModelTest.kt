package dev.waylon.weft.tv.ui

import dev.waylon.weft.core.ai.Curator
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
 * 「一句话片单」的状态机。
 *
 * 这个页面最容易骗人的地方，是把模型的"想象"当成"结果"：
 * 三种失败必须给出三句不同的话，用户才知道该改什么——
 * 没配密钥去配密钥、拆不出词就换个说法、搜不到就换句话但不是配置问题。
 * 三条都糊成"生成失败"，用户只能反复按同一个按钮。
 */
class PlanViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private class FakeCurator(
        override val available: Boolean = true,
        private val intents: List<SearchIntent>? = listOf(SearchIntent(keywords = "科普")),
    ) : Curator {
        override suspend fun plan(request: String): List<SearchIntent>? = intents
    }

    /** 按关键词返回固定结果；[throwOn] 里的词直接抛错，模拟单个词把接口打挂。 */
    private class FakeProvider(
        private val hits: Map<String, List<String>>,
        private val throwOn: Set<String> = emptySet(),
    ) : VideoProvider {
        override val id: String = "fake"
        override val displayName: String = "假源"
        override val capabilities: Set<Capability> = setOf(Capability.FEED, Capability.SEARCH)

        override suspend fun home(): List<FeedSection> = emptyList()

        override suspend fun search(query: String, page: Int): FeedPage {
            if (query in throwOn) error("搜索炸了")
            val ids = hits[query].orEmpty().drop((page - 1) * 20).take(20)
            return FeedPage(ids.map { MediaItem(MediaId(id, it), "$query-$it") })
        }

        override suspend fun detail(id: MediaId): MediaDetail = MediaDetail(id = id, title = id.value)

        override suspend fun resolve(id: MediaId, quality: Quality): PlaybackSpec =
            PlaybackSpec(listOf(PlaybackCandidate("https://x/y.mp4", Container.PROGRESSIVE)))
    }

    private fun vm(
        curator: Curator,
        hits: Map<String, List<String>> = emptyMap(),
        throwOn: Set<String> = emptySet(),
    ): PlanViewModel {
        val provider = FakeProvider(hits, throwOn)
        val hub = ProviderHub(listOf(provider), enabledIds = { setOf("fake") })
        return PlanViewModel(hub, curator)
    }

    @Test
    fun `without an api key the page tells you where to configure it`() = runTest(dispatcher) {
        val model = vm(FakeCurator(available = false))
        model.run()
        advanceUntilIdle()

        val state = model.state.value
        assertFalse(state.running)
        assertFalse(state.ran, "没跑起来不该被记成「生成过」")
        assertTrue(state.message.orEmpty().contains("AI 助手"), "要指到具体那一页，不能只说「未配置」")
        assertFalse(model.available, "未配置时界面不该出现生成按钮")
    }

    @Test
    fun `an empty sentence asks for one instead of calling the model`() = runTest(dispatcher) {
        val model = vm(FakeCurator())
        model.setInput("   ")
        model.run()
        advanceUntilIdle()

        assertTrue(model.state.value.message.orEmpty().contains("先说一句"))
        assertFalse(model.state.value.ran)
    }

    @Test
    fun `intents that cannot be turned into keywords say so`() = runTest(dispatcher) {
        val model = vm(FakeCurator(intents = null))
        model.run()
        advanceUntilIdle()

        val state = model.state.value
        assertFalse(state.running)
        assertTrue(state.rows.isEmpty())
        assertTrue(state.message.orEmpty().contains("没拆成"), "这是「换说法」而不是「去配置」")
    }

    @Test
    fun `keywords that find nothing do not become an empty shelf`() = runTest(dispatcher) {
        val model = vm(FakeCurator(intents = listOf(SearchIntent(keywords = "不存在的词"))))
        model.run()
        advanceUntilIdle()

        val state = model.state.value
        assertTrue(state.ran)
        assertTrue(state.rows.isEmpty(), "搜不到就是空片单，不许拿占位卡补")
        assertTrue(state.message.orEmpty().contains("都没搜到"))
    }

    @Test
    fun `each row comes from a real search and duplicates across rows are dropped`() =
        runTest(dispatcher) {
            val curator = FakeCurator(
                intents = listOf(
                    SearchIntent(keywords = "科普", reason = "轻松的科普"),
                    SearchIntent(keywords = "解压", reason = "时长短的解压"),
                ),
            )
            // 两个词都搜到 b1：跨行去重后只能出现一次
            val model = vm(
                curator,
                hits = mapOf(
                    "科普" to listOf("b1", "b2"),
                    "解压" to listOf("b1", "b3"),
                ),
            )
            model.run()
            advanceUntilIdle()

            val state = model.state.value
            assertEquals(2, state.rows.size)
            assertEquals(listOf("b1", "b2"), state.rows[0].items.map { it.id.value })
            assertEquals(listOf("b3"), state.rows[1].items.map { it.id.value }, "同一个片子不该在两行里重复出现")
            assertNull(state.message)
            assertEquals("轻松的科普", state.rows[0].title, "行标题用模型给的理由，没有才退回关键词")
        }

    @Test
    fun `one broken keyword only loses its own row`() = runTest(dispatcher) {
        val curator = FakeCurator(
            intents = listOf(
                SearchIntent(keywords = "会炸的词"),
                SearchIntent(keywords = "好的词"),
            ),
        )
        val model = vm(curator, hits = mapOf("好的词" to listOf("g1")), throwOn = setOf("会炸的词"))
        model.run()
        advanceUntilIdle()

        val state = model.state.value
        assertEquals(1, state.rows.size, "一个词挂了不能让整张片单消失")
        assertEquals(listOf("g1"), state.rows.single().items.map { it.id.value })
    }

    @Test
    fun `samples never repeat what the input already pre-filled`() = runTest(dispatcher) {
        val model = vm(FakeCurator())
        val first = model.state.value.input
        assertTrue(model.samples.isNotEmpty())
        assertFalse(first in model.samples, "输入框里已经预填的场景，列表里不能再出现一次")
    }
}

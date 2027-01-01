package dev.waylon.weft.tv.player

import dev.waylon.weft.core.model.Capability
import dev.waylon.weft.core.model.Container
import dev.waylon.weft.core.model.DanmakuComment
import dev.waylon.weft.core.model.FeedSection
import dev.waylon.weft.core.model.MediaDetail
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.PlaybackCandidate
import dev.waylon.weft.core.model.PlaybackSpec
import dev.waylon.weft.core.model.Quality
import dev.waylon.weft.core.model.RelatedPage
import dev.waylon.weft.core.model.SubtitleCue
import dev.waylon.weft.core.model.SubtitleDocument
import dev.waylon.weft.core.playback.PlaybackFailure
import dev.waylon.weft.core.provider.DanmakuProvider
import dev.waylon.weft.core.provider.ProviderHub
import dev.waylon.weft.core.provider.RelatedProvider
import dev.waylon.weft.core.provider.SubtitleProvider
import java.net.UnknownHostException
import dev.waylon.weft.core.provider.VideoProvider
import dev.waylon.weft.core.store.WeftStore
import dev.waylon.weft.tv.di.PlayerEpisode
import dev.waylon.weft.tv.di.PlayerRequest
import kotlinx.coroutines.CoroutineScope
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
 * 播放页状态机。
 *
 * 这里钉的是几条"错了用户就直接看不了"的规矩：
 * 续播位置不能被降级冲掉、播完必须落 0 而不是片尾、直播不该写进度、
 * 设置里的清晰度上限必须真的传下去。这些都不需要设备就能证明。
 */
class PlayerViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private class FakeProvider(
        private val heights: List<Int> = listOf(1080, 720, 480),
        private val resolveFails: Boolean = false,
        private val live: Boolean = false,
        private val danmaku: List<DanmakuComment> = emptyList(),
        private val subtitles: List<SubtitleDocument> = emptyList(),
        /** 模拟断网 / DNS 失败：弹幕、字幕、相关推荐等附加请求一律抛 UnknownHostException。 */
        private val networkFails: Boolean = false,
    ) : VideoProvider, DanmakuProvider, SubtitleProvider, RelatedProvider {

        override val id: String = "fake"
        override val displayName: String = "假源"
        override val capabilities: Set<Capability> = setOf(Capability.FEED, Capability.DANMAKU, Capability.SUBTITLE)

        var lastQuality: Quality? = null
        var danmakuCalls: Int = 0

        override suspend fun home(): List<FeedSection> = emptyList()

        override suspend fun search(query: String, page: Int) = dev.waylon.weft.core.model.FeedPage(emptyList())
        override suspend fun detail(id: MediaId): MediaDetail = MediaDetail(id = id, title = id.value)

        override suspend fun resolve(id: MediaId, quality: Quality): PlaybackSpec {
            lastQuality = quality
            if (resolveFails) error("取流失败")
            return PlaybackSpec(
                candidates = heights.map {
                    PlaybackCandidate("https://x/$it.mp4", Container.PROGRESSIVE, height = it)
                },
                durationMs = 600_000,
                isLive = live,
                subtitles = emptyList(),
            )
        }

        override suspend fun danmaku(id: MediaId): List<DanmakuComment> {
            danmakuCalls++
            if (networkFails) throw UnknownHostException("Unable to resolve host")
            return danmaku
        }

        override suspend fun subtitles(id: MediaId): List<SubtitleDocument> {
            if (networkFails) throw UnknownHostException("Unable to resolve host")
            return subtitles
        }

        override suspend fun relatedPage(id: MediaId, page: Int, limit: Int): RelatedPage {
            if (networkFails) throw UnknownHostException("Unable to resolve host")
            return RelatedPage(emptyList(), null)
        }
    }

    private fun store() = WeftStore(
        "/tmp/weft-player-test-${Random.nextLong()}".toPath(),
        nowMs = { 1_000L },
    )

    private fun request(positionMs: Long = 0, episodes: List<PlayerEpisode> = emptyList(), episodeId: String? = null) =
        PlayerRequest(
            mediaId = MediaId("fake", "BV1"),
            episodeId = episodeId,
            title = "测试片",
            positionMs = positionMs,
            episodes = episodes,
        )

    private fun vm(
        provider: FakeProvider = FakeProvider(),
        request: PlayerRequest = request(),
        store: WeftStore = store(),
    ): Triple<PlayerViewModel, WeftStore, FakeProvider> {
        val hub = ProviderHub(listOf(provider), enabledIds = { setOf(provider.id) })
        // 落盘作用域跟页面生命周期解耦了，测试里挂到同一个测试调度器上才能 advanceUntilIdle
        return Triple(
            PlayerViewModel(hub, store, request, writeScope = CoroutineScope(dispatcher)),
            store,
            provider,
        )
    }

    // --- 起播 ---------------------------------------------------------------

    @Test
    fun `candidates arrive high to low and the playhead is honored`() = runTest(dispatcher) {
        val (viewModel, _, _) = vm(request = request(positionMs = 120_000))
        advanceUntilIdle()

        val state = viewModel.state.value
        assertFalse(state.loading)
        assertEquals(listOf(1080, 720, 480), state.candidates.map { it.height }, "必须从高到低排，播放器按序试")
        assertEquals(0, state.index, "默认从最高档起播")
        assertEquals(120_000, state.startPositionMs, "从历史点进来要接着看，不是从头")
        assertEquals("1080p", state.qualityLabel)
    }

    @Test
    fun `the quality setting actually reaches the provider`() = runTest(dispatcher) {
        val store = store()
        val (viewModel, _, provider) = vm(store = store)
        advanceUntilIdle()
        // 用户改成 720p 之后再进页面
        store.load()
        store.updateSettings { it.copy(maxQuality = Quality.HD) }
        viewModel.load()
        advanceUntilIdle()

        assertEquals(Quality.HD, provider.lastQuality, "设置里的清晰度上限以前是摆设，现在必须真的传下去")
        assertEquals(listOf(720, 480), viewModel.state.value.candidates.map { it.height })
    }

    @Test
    fun `resolve failure is reported instead of showing an empty player`() = runTest(dispatcher) {
        val (viewModel, _, _) = vm(FakeProvider(resolveFails = true))
        advanceUntilIdle()

        val state = viewModel.state.value
        assertFalse(state.loading)
        assertNotNull(state.error, "取流失败必须说出来，不能留一块黑屏")
        assertTrue(state.candidates.isEmpty())
    }

    @Test
    fun `dns failure in queue danmaku or subtitles never crashes playback`() = runTest(dispatcher) {
        // 真机回归（357）：断网后从「我的-缓存」打开，相关推荐 archive/related 抛
        // UnknownHostException 且未捕获，异常打到主线程，系统记 data_app_crash 后 SIGKILL 闪退。
        // 弹幕、字幕是同一类"失败应静默"的增强请求，一并钉住。
        val (viewModel, _, _) = vm(FakeProvider(networkFails = true))
        advanceUntilIdle()

        val state = viewModel.state.value
        assertFalse(state.loading, "取流本身成功，loading 必须结束")
        assertNull(state.error, "附加信息网络失败不能变成播放错误")
        assertTrue(state.candidates.isNotEmpty(), "播放候选必须就绪，画面照常起播")
        assertEquals(1, state.queue.size, "相关推荐失败时连播队列退化为仅当前项，不能崩也不能空")
        assertTrue(state.danmaku.isEmpty(), "弹幕失败按无弹幕处理")
        assertTrue(state.subtitleDocuments.isEmpty(), "字幕失败按无字幕处理")
    }

    // --- 降级 ---------------------------------------------------------------

    @Test
    fun `falling back keeps the playhead where the user was`() = runTest(dispatcher) {
        val (viewModel, _, _) = vm()
        advanceUntilIdle()
        viewModel.updatePosition(95_000)

        // 网络错误先在同一条上自愈一次，再失败才换候选——这是刻意的，别改成一次就换
        viewModel.onFailure(PlaybackFailure.NETWORK)
        advanceUntilIdle()
        assertEquals(0, viewModel.state.value.index, "同一条候选先重试一次")
        assertEquals(1, viewModel.state.value.attempt)

        viewModel.onFailure(PlaybackFailure.NETWORK)
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(1, state.index, "重试也用完了才换下一条候选")
        assertEquals(95_000, state.startPositionMs, "降级不能把进度冲回 0")
        assertNull(state.error, "还有候选可试时不该报错")
    }

    @Test
    fun `manual quality switch resets the attempt counter`() = runTest(dispatcher) {
        val (viewModel, _, _) = vm()
        advanceUntilIdle()
        viewModel.onFailure(PlaybackFailure.DECODER_INIT)
        advanceUntilIdle()

        viewModel.selectCandidate(2)
        advanceUntilIdle()

        assertEquals(2, viewModel.state.value.index)
        assertEquals(0, viewModel.state.value.attempt, "用户自己选的档位要重新试满次数")
    }

    @Test
    fun `drm failure says so instead of blaming the network`() = runTest(dispatcher) {
        val (viewModel, _, _) = vm(FakeProvider(heights = listOf(1080)))
        advanceUntilIdle()

        viewModel.onFailure(PlaybackFailure.DRM)
        advanceUntilIdle()

        val message = assertNotNull(viewModel.state.value.error)
        assertTrue(message.contains("DRM"), "受保护内容要明说，实际：$message")
    }

    // --- 进度写入 ------------------------------------------------------------

    @Test
    fun `finishing writes full progress but resumes from the head`() = runTest(dispatcher) {
        val (viewModel, store, _) = vm()
        advanceUntilIdle()

        viewModel.markFinished(durationMs = 600_000)
        advanceUntilIdle()

        val entry = store.history.value.single()
        // 写满进度：这样"看完了"和"一秒没看"在数据上才分得开，首页才能把看过的收起来
        assertEquals(600_000, entry.positionMs)
        assertEquals(1f, entry.progress)
        // 但续播仍然是 0：离片尾 5 秒内即算看完、从头开始
        assertEquals(0, entry.resumePosition(), "续播位置必须是片头，否则一进去就结束")
        assertEquals(600_000, entry.durationMs)
        assertEquals("测试片", entry.title)
    }

    @Test
    fun `dispose after finishing must not write the finished entry back to zero`() = runTest(dispatcher) {
        val (viewModel, store, _) = vm()
        advanceUntilIdle()

        viewModel.markFinished(durationMs = 600_000)
        advanceUntilIdle()
        // 切下一条时 PlayerScreen 会 dispose，旧 VM 的 saveProgress 拿到的是新播放器的 0
        viewModel.saveProgress(positionMs = 0, durationMs = 0)
        viewModel.saveProgress(positionMs = 1_200, durationMs = 600_000)
        advanceUntilIdle()

        val entry = store.history.value.single()
        assertEquals(600_000, entry.positionMs, "播完的记录不能被 dispose 覆盖成低进度")
        assertEquals(0, entry.resumePosition())
    }

    @Test
    fun `progress writes are throttled but not to the point of losing the position`() = runTest(dispatcher) {
        val (viewModel, store, _) = vm()
        advanceUntilIdle()

        viewModel.saveProgress(positionMs = 10_000, durationMs = 600_000)
        advanceUntilIdle()
        assertEquals(10_000, store.history.value.single().positionMs)

        // 三秒内的抖动不写盘
        viewModel.saveProgress(positionMs = 11_500, durationMs = 600_000)
        advanceUntilIdle()
        assertEquals(10_000, store.history.value.single().positionMs)

        viewModel.saveProgress(positionMs = 20_000, durationMs = 600_000)
        advanceUntilIdle()
        assertEquals(20_000, store.history.value.single().positionMs)
    }

    @Test
    fun `live streams never write progress`() = runTest(dispatcher) {
        val (viewModel, store, _) = vm(FakeProvider(live = true))
        advanceUntilIdle()
        assertTrue(viewModel.state.value.isLive)
        assertFalse(
            viewModel.state.value.seekable,
            "直播不可寻址：快进 / 拖动 / 倍速的公共门控应关闭",
        )

        viewModel.saveProgress(positionMs = 30_000, durationMs = 600_000)
        viewModel.markFinished(durationMs = 600_000)
        advanceUntilIdle()

        assertTrue(store.history.value.isEmpty(), "直播没有「看到哪」这回事，写进历史只会污染首页")
    }

    // --- 连播 ---------------------------------------------------------------

    @Test
    fun `autoplay hands over the next episode only when enabled`() = runTest(dispatcher) {
        val episodes = listOf(PlayerEpisode("e1", "第 1 话"), PlayerEpisode("e2", "第 2 话"))
        val (viewModel, store, _) = vm(request = request(episodeId = "e1", episodes = episodes))
        advanceUntilIdle()
        assertTrue(viewModel.state.value.hasNext, "有下一集时结束面板要给入口")

        val next = assertNotNull(viewModel.nextRequest())
        assertEquals("e2", next.episodeId)
        assertEquals(0, next.positionMs, "下一集从头开始")

        store.load()
        store.updateSettings { it.copy(autoplayNext = false) }
        viewModel.load()
        advanceUntilIdle()
        assertNull(viewModel.nextRequest(), "关掉自动连播就不该自己切")
    }

    @Test
    fun `live playlist channels form the zapping queue and up-down switches channels`() = runTest(dispatcher) {
        // M3U 播单：episodes 是整份频道表（id 形如「播单id#频道下标」），直播不会播完。
        val channels = listOf(
            PlayerEpisode("p1#0", "CCTV-1"),
            PlayerEpisode("p1#1", "CCTV-2"),
            PlayerEpisode("p1#2", "湖南卫视"),
        )
        val (viewModel, _, _) = vm(
            provider = FakeProvider(live = true),
            request = request(episodeId = "p1#1", episodes = channels),
        )
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(3, state.queue.size, "直播播单的频道表就是上下换台队列")
        assertEquals(1, state.queueIndex, "下标必须定位到当前频道，否则第一次按上下会跳错台")
        assertEquals("CCTV-2", state.queue[1].title)

        val next = viewModel.switchTarget(1)
        assertEquals(MediaId("fake", "p1#2"), next?.id, "队列项要带完整频道 MediaId，重建播放页后才能解析取流")
        assertEquals(2, viewModel.state.value.queueIndex)

        val prev = viewModel.switchTarget(-1)
        assertEquals(MediaId("fake", "p1#1"), prev?.id)
        assertEquals(1, viewModel.state.value.queueIndex)

        viewModel.switchTarget(-1) // 1 -> 0
        assertNull(viewModel.switchTarget(-1), "到第一个频道再按上不应循环回最后一个")
    }

    @Test
    fun `vod episodes keep the related queue instead of becoming a zapping list`() = runTest(dispatcher) {
        // 点播多 P 的手动上下仍走相关推荐队列（本假源无相关推荐，故只有当前项）；
        // 「下一集」由 nextRequest()/播完连播负责，这里锁定最小改动、不改变既有焦点与连播语义。
        val episodes = listOf(PlayerEpisode("e1", "第 1 话"), PlayerEpisode("e2", "第 2 话"))
        val (viewModel, _, _) = vm(
            provider = FakeProvider(live = false),
            request = request(episodeId = "e1", episodes = episodes),
        )
        advanceUntilIdle()
        assertEquals(1, viewModel.state.value.queue.size)
    }

    // --- 弹幕与字幕 ----------------------------------------------------------

    @Test
    fun `danmaku fills hot moments once the real duration is known`() = runTest(dispatcher) {
        // 600 秒的视频，弹幕在第 5 分钟堆了一大坨
        val comments = (0 until 60).map {
            DanmakuComment(progressMs = 300_000L + it * 100, text = "高能 $it")
        } + (0 until 5).map { DanmakuComment(progressMs = 20_000L + it * 100, text = "开场 $it") }

        val (viewModel, _, _) = vm(FakeProvider(danmaku = comments))
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(comments.size, state.danmaku.size)
        assertTrue(state.hotMoments.isNotEmpty(), "弹幕密度差这么明显，热点不该是空的")
        assertTrue(
            state.hotMoments.first().startMs in 290_000..300_000,
            "热点应落在第 5 分钟那一窗（落点会往前让 3 秒），实际 ${state.hotMoments.first().startMs}",
        )
    }

    @Test
    fun `turning danmaku off still fetches once for hot moments`() = runTest(dispatcher) {
        // 0.58.7 改了取舍：关弹幕只关"飘屏"，不关"高能时间点"。
        // 用户把弹幕关掉多半是嫌挡画面，但"这一集哪儿最热闹"仍是独立需求；
        // 不拉这一次数据，播放页那条「高能」整行就永远是空的。
        val store = store()
        store.load()
        store.setDanmakuEnabled(false)

        val (viewModel, _, provider) = vm(
            FakeProvider(
                danmaku = listOf(
                    DanmakuComment(progressMs = 120_000, text = "a"),
                    DanmakuComment(progressMs = 125_000, text = "b"),
                    DanmakuComment(progressMs = 128_000, text = "c"),
                    DanmakuComment(progressMs = 320_000, text = "d"),
                ),
            ),
            store = store,
        )
        advanceUntilIdle()

        assertEquals(1, provider.danmakuCalls, "为了算高能，弹幕数据仍只拉一次")
        assertFalse(viewModel.state.value.danmakuEnabled, "显示开关保持关闭，别把飘屏放出来")
        assertTrue(viewModel.state.value.hotMoments.isNotEmpty(), "关了弹幕也要有高能时间点")
    }

    @Test
    fun `subtitle documents land in state and resolve by time`() = runTest(dispatcher) {
        val document = SubtitleDocument(
            language = "zh",
            label = "中文",
            cues = listOf(SubtitleCue(1_000, 3_000, "第一句"), SubtitleCue(5_000, 7_000, "第二句")),
        )
        val (viewModel, _, _) = vm(FakeProvider(subtitles = listOf(document)))
        advanceUntilIdle()

        val docs = viewModel.state.value.subtitleDocuments
        assertEquals(1, docs.size)
        assertEquals("第一句", docs.single().cueAt(2_000)?.text)
        assertNull(docs.single().cueAt(4_000), "字幕之间的空档不该显示上一条")
    }
}

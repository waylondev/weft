package dev.waylon.weft.tv.ui

import dev.waylon.weft.core.model.Capability
import dev.waylon.weft.core.model.Container
import dev.waylon.weft.core.model.FeedPage
import dev.waylon.weft.core.model.FeedSection
import dev.waylon.weft.core.model.MediaDetail
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.PlaybackCandidate
import dev.waylon.weft.core.model.PlaybackSpec
import dev.waylon.weft.core.model.Quality
import dev.waylon.weft.core.provider.ProviderHub
import dev.waylon.weft.core.provider.VideoProvider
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 源管理与播单。
 *
 * 纯遥控器操作：没有输入法纠错，地址填错了必须当场说清楚——
 * 存进去之后在首页发现是空的，用户根本不知道该改哪。
 */
class SourcesViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private class FakeProvider(override val id: String) : VideoProvider {
        override val displayName: String = "假源 $id"
        override val capabilities: Set<Capability> = setOf(Capability.FEED)
        override suspend fun home(): List<FeedSection> = emptyList()
        override suspend fun search(query: String, page: Int): FeedPage = FeedPage(emptyList())
        override suspend fun detail(id: MediaId): MediaDetail = MediaDetail(id = id, title = id.value)
        override suspend fun resolve(id: MediaId, quality: Quality): PlaybackSpec =
            PlaybackSpec(listOf(PlaybackCandidate("https://x/y.mp4", Container.PROGRESSIVE)))
    }

    private fun store() = WeftStore(
        "/tmp/weft-sources-test-${Random.nextLong()}".toPath(),
        nowMs = { 3_000L },
    )

    private fun vm(store: WeftStore = store()): Pair<SourcesViewModel, WeftStore> {
        val hub = ProviderHub(
            listOf(FakeProvider("demo"), FakeProvider("playlist"), FakeProvider("bili")),
            enabledIds = { store.settings.value.enabledProviderIds },
        )
        return SourcesViewModel(hub, store) to store
    }

    @Test
    fun `providers list carries the enabled switch state`() = runTest(dispatcher) {
        val (viewModel, _) = vm()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(listOf("demo", "playlist", "bili"), state.providers.map { it.id })
        assertEquals(3, state.enabled.size)
        assertTrue(state.enabled["bili"] == true, "主内容源 B 站默认开，否则首屏就是空的")
    }

    @Test
    fun `reachable built-in sources are on by default while dead or self-built containers stay off`() = runTest(dispatcher) {
        val (viewModel, store) = vm()
        advanceUntilIdle()

        // 免登录且国内实测可达的内置源默认开，装完首屏即有内容。
        assertTrue(store.settings.value.isProviderEnabled("bili"))
        assertTrue(store.settings.value.isProviderEnabled("acfun"))
        assertTrue(store.settings.value.isProviderEnabled("peertube"))
        // 国内持续超时的 Archive、需要先填地址的自建容器默认关；能力与开关仍保留在源管理。
        assertFalse(store.settings.value.isProviderEnabled("archive"))
        assertFalse(store.settings.value.isProviderEnabled("playlist"))
        assertFalse(store.settings.value.isProviderEnabled("subscription"))

        // 手动打开默认关的源后立即生效并进入启用集合（首页切换器据此出现）。
        viewModel.toggleProvider("archive", true)
        advanceUntilIdle()
        assertTrue(store.settings.value.isProviderEnabled("archive"))
        assertTrue(store.settings.value.enabledProviderIds.contains("archive"))
    }

    @Test
    fun `toggling a provider persists and reflects back`() = runTest(dispatcher) {
        val (viewModel, store) = vm()
        advanceUntilIdle()

        viewModel.toggleProvider("bili", true)
        advanceUntilIdle()
        assertTrue(viewModel.state.value.enabled["bili"] == true)
        assertTrue(store.settings.value.isProviderEnabled("bili"))

        viewModel.toggleProvider("bili", false)
        advanceUntilIdle()
        assertTrue(viewModel.state.value.enabled["bili"] == false)
        assertTrue(!store.settings.value.isProviderEnabled("bili"))
    }

    @Test
    fun `a bare name is rejected before it becomes a dead playlist`() = runTest(dispatcher) {
        val (viewModel, store) = vm()
        advanceUntilIdle()

        viewModel.onInputChange("cctv.m3u8")
        viewModel.addPlaylist()
        advanceUntilIdle()

        val message = viewModel.state.value.message
        assertTrue(message != null && message.contains("http"), "地址不完整要当场说，实际：$message")
        assertTrue(store.settings.value.playlists.isEmpty(), "不能把错误地址存下来")
    }

    @Test
    fun `adding a playlist enables the playlist source in one step`() = runTest(dispatcher) {
        val (viewModel, store) = vm()
        advanceUntilIdle()

        viewModel.onInputChange("  https://example.com/list.m3u  ")
        viewModel.addPlaylist()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(1, state.playlists.size)
        assertEquals("https://example.com/list.m3u", state.playlists.single().url, "首尾空格要自己 trim")
        assertTrue(state.enabled["playlist"] == true, "加了播单却还要用户再去打开开关，等于多一步白走")
        assertTrue(state.message!!.contains("已添加"))
        assertEquals("", state.input, "提交后清空输入框，遥控器上重新删字很麻烦")
    }

    @Test
    fun `suggested lists are added by one tap`() = runTest(dispatcher) {
        val (viewModel, _) = vm()
        advanceUntilIdle()

        viewModel.addSuggested("https://example.com/iptv.m3u")
        advanceUntilIdle()

        assertEquals(1, viewModel.state.value.playlists.size)
        assertTrue(viewModel.state.value.enabled["playlist"] == true)
    }

    @Test
    fun `removing the last playlist does not crash the empty state`() = runTest(dispatcher) {
        val (viewModel, store) = vm()
        advanceUntilIdle()
        viewModel.addSuggested("https://example.com/a.m3u")
        advanceUntilIdle()
        val id = viewModel.state.value.playlists.single().id

        viewModel.removePlaylist(id)
        advanceUntilIdle()

        assertTrue(viewModel.state.value.playlists.isEmpty())
        assertTrue(store.settings.value.playlists.isEmpty())
    }

    @Test
    fun `message can be dismissed`() = runTest(dispatcher) {
        val (viewModel, _) = vm()
        advanceUntilIdle()
        viewModel.addPlaylist()
        advanceUntilIdle()
        assertTrue(viewModel.state.value.message != null)

        viewModel.clearMessage()
        assertNull(viewModel.state.value.message)
    }
}

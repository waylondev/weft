package dev.waylon.weft.core.provider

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
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class FakeProvider(
    override val id: String,
    private val sectionTitle: String = "行",
    private val delayMs: Long = 0,
    private val fail: Boolean = false,
    override val capabilities: Set<Capability> = setOf(Capability.FEED, Capability.SEARCH),
) : VideoProvider {

    override val displayName: String = id

    override suspend fun home(): List<FeedSection> {
        if (delayMs > 0) delay(delayMs)
        if (fail) error("boom")
        return listOf(
            FeedSection(
                key = "trending",
                title = sectionTitle,
                items = listOf(item("1")),
            ),
        )
    }

    override suspend fun search(query: String, page: Int): FeedPage =
        FeedPage(listOf(item("s-$query")))

    override suspend fun detail(id: MediaId): MediaDetail =
        MediaDetail(id = id, title = id.value)

    override suspend fun resolve(id: MediaId, quality: Quality): PlaybackSpec =
        PlaybackSpec(listOf(PlaybackCandidate("https://x/y.m3u8", Container.HLS)))

    private fun item(value: String) = MediaItem(
        id = MediaId(id, value),
        title = "$id-$value",
    )
}


private class HotProvider(
    override val id: String,
    private val words: List<String>,
    private val fail: Boolean = false,
) : VideoProvider, SearchDiscovery {

    private val inner = FakeProvider(id)

    override val displayName: String = id

    override val capabilities: Set<Capability> = setOf(Capability.SEARCH)

    override suspend fun home(): List<FeedSection> = emptyList()

    override suspend fun search(query: String, page: Int): FeedPage = inner.search(query, page)

    override suspend fun detail(id: MediaId): MediaDetail = inner.detail(id)

    override suspend fun resolve(id: MediaId, quality: Quality): PlaybackSpec = inner.resolve(id, quality)

    override suspend fun hotKeywords(limit: Int): List<String> {
        if (fail) error("boom")
        return words.take(limit)
    }
}

class ProviderHubTest {

    @Test
    fun home_prefixesKeysAndKeepsProviderOrder() = runTest {
        val hub = ProviderHub(listOf(FakeProvider("a"), FakeProvider("b")), enabledIds = { setOf("a", "b") })
        val sections = hub.home()
        assertEquals(listOf("a/trending", "b/trending"), sections.map { it.key })
    }

    @Test
    fun home_failingProviderDoesNotBreakOthers() = runTest {
        val hub = ProviderHub(
            listOf(FakeProvider("bad", fail = true), FakeProvider("good")),
            enabledIds = { setOf("bad", "good") },
        )
        assertEquals(listOf("good/trending"), hub.home().map { it.key })
    }

    @Test
    fun home_slowProviderIsDroppedByTimeout() = runTest {
        val hub = ProviderHub(
            listOf(FakeProvider("slow", delayMs = 10_000), FakeProvider("fast")),
            enabledIds = { setOf("slow", "fast") },
            homeTimeoutMs = 100,
        )
        assertEquals(listOf("fast/trending"), hub.home().map { it.key })
    }

    @Test
    fun home_disabledProviderIsSkipped() = runTest {
        val hub = ProviderHub(listOf(FakeProvider("a"), FakeProvider("b")), enabledIds = { setOf("b") })
        assertEquals(listOf("b/trending"), hub.home().map { it.key })
    }

    @Test
    fun search_mergesOnlySearchableProviders() = runTest {
        val noSearch = FakeProvider("nosearch", capabilities = setOf(Capability.FEED))
        val hub = ProviderHub(
            listOf(FakeProvider("a"), noSearch),
            enabledIds = { setOf("a", "nosearch") },
        )
        val results = hub.search("dune")
        assertEquals(1, results.size)
        assertTrue(results.single().title.startsWith("a"))
    }

    @Test
    fun search_blankQueryReturnsEmpty() = runTest {
        val hub = ProviderHub(listOf(FakeProvider("a")), enabledIds = { setOf("a") })
        assertTrue(hub.search("   ").isEmpty())
    }

    @Test
    fun hotKeywords_mergesSourcesDedupesAndSkipsFailures() = runTest {
        val hub = ProviderHub(
            listOf(
                HotProvider("a", listOf("三体", "流浪地球")),
                HotProvider("b", listOf("流浪地球", "狂飙")),
                HotProvider("c", listOf("不该出现"), fail = true),
            ),
            enabledIds = { setOf("a", "b", "c") },
        )

        // 失败的源只是缺席，不能把整块热搜拖垮
        assertEquals(listOf("三体", "流浪地球", "狂飙"), hub.hotKeywords())
    }

    @Test
    fun hotKeywords_respectsLimitAndEnabledSources() = runTest {
        val hub = ProviderHub(
            listOf(
                HotProvider("a", listOf("1", "2", "3")),
                HotProvider("b", listOf("4")),
            ),
            enabledIds = { setOf("a") },
        )

        assertEquals(listOf("1", "2"), hub.hotKeywords(limit = 2))
        assertEquals(emptyList(), hub.hotKeywords(limit = 0))
    }

    @Test
    fun hotKeywords_emptyWhenNoProviderSupportsIt() = runTest {
        val hub = ProviderHub(listOf(FakeProvider("a")), enabledIds = { setOf("a") })
        assertEquals(emptyList(), hub.hotKeywords())
    }
}

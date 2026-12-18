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
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private class FakeProvider(
    override val id: String,
    private val sectionTitle: String = "行",
    private val delayMs: Long = 0,
    private val fail: Boolean = false,
    private val hasNextPage: Boolean = false,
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

    override suspend fun search(query: String, page: Int): FeedPage {
        if (fail) error("boom")
        return FeedPage(listOf(item("s-$query")), nextPage = if (hasNextPage) page + 1 else null)
    }

    override suspend fun detail(id: MediaId): MediaDetail =
        MediaDetail(id = id, title = id.value)

    override suspend fun resolve(id: MediaId, quality: Quality): PlaybackSpec =
        PlaybackSpec(listOf(PlaybackCandidate("https://x/y.m3u8", Container.HLS)))

    private fun item(value: String) = MediaItem(
        id = MediaId(id, value),
        title = "$id-$value",
    )
}


/** 只实现 [FilterableSearch] 的源：用来固定"约束只发给认它的源"这一条语义。 */
private class FilterableFakeProvider(
    override val id: String,
) : VideoProvider, FilterableSearch {

    override val displayName: String = id
    var lastFilter: SearchFilter? = null
    var plainCalls: Int = 0

    override val capabilities: Set<Capability> = setOf(Capability.FEED, Capability.SEARCH)

    override suspend fun home(): List<FeedSection> = emptyList()

    override suspend fun search(query: String, page: Int): FeedPage {
        plainCalls++
        return FeedPage(listOf(MediaItem(MediaId(id, "plain"), title = "plain")))
    }

    override suspend fun search(query: String, page: Int, filter: SearchFilter): FeedPage {
        lastFilter = filter
        return FeedPage(listOf(MediaItem(MediaId(id, "filtered"), title = "filtered")))
    }

    override suspend fun detail(id: MediaId): MediaDetail = MediaDetail(id = id, title = id.value)

    override suspend fun resolve(id: MediaId, quality: Quality): PlaybackSpec =
        PlaybackSpec(listOf(PlaybackCandidate("https://x/y.m3u8", Container.HLS)))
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
    fun `all sources failing is an error not an empty result`() = runTest {
        val hub = ProviderHub(
            listOf(FakeProvider("a", fail = true), FakeProvider("b", fail = true)),
            enabledIds = { setOf("a", "b") },
        )
        // 全部挂了却返回空列表，界面会说"没有结果"——用户会以为片库里真没有
        assertFailsWith<IllegalStateException> { hub.searchPaged("动画") }
    }

    @Test
    fun `one source failing does not take down the other`() = runTest {
        val hub = ProviderHub(
            listOf(FakeProvider("dead", fail = true), FakeProvider("alive")),
            enabledIds = { setOf("dead", "alive") },
        )
        val page = hub.searchPaged("动画")
        assertEquals(1, page.items.size)
        assertTrue(page.items.single().id.value.startsWith("s-动画"))
    }

    @Test
    fun `filter only reaches providers that declare support`() = runTest {
        val filterable = FilterableFakeProvider("f")
        val plain = FakeProvider("p")
        val hub = ProviderHub(listOf(filterable, plain), enabledIds = { setOf("f", "p") })
        val page = hub.searchPaged("动画", page = 1, filter = SearchFilter(maxDurationSec = 600))
        // 认约束的源拿到 filter，不认的源照常出结果——谁都不能因此消失
        assertEquals(SearchFilter(maxDurationSec = 600), filterable.lastFilter)
        assertEquals(0, filterable.plainCalls)
        assertEquals(2, page.items.size)
        assertTrue(page.items.any { it.id.value == "filtered" })
    }

    @Test
    fun `default filter keeps the plain search path`() = runTest {
        val filterable = FilterableFakeProvider("f")
        val hub = ProviderHub(listOf(filterable), enabledIds = { setOf("f") })
        hub.searchPaged("动画", page = 1)
        assertEquals(1, filterable.plainCalls)
        assertEquals(null, filterable.lastFilter, "没有约束时不该走带参重载")
    }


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

    @Test
    fun searchPaged_hasMoreIsOrAcrossSources() = runTest {
        // 一个源到底了、另一个还有下一页：整体仍算「有更多」，
        // 取「与」会让先到底的那个源把整页提前截断
        val hub = ProviderHub(
            listOf(FakeProvider("a"), FakeProvider("b", hasNextPage = true)),
            enabledIds = { setOf("a", "b") },
        )

        val page = hub.searchPaged("x")
        assertEquals(2, page.items.size)
        assertTrue(page.hasMore)

        val done = ProviderHub(listOf(FakeProvider("a")), enabledIds = { setOf("a") }).searchPaged("x")
        assertEquals(false, done.hasMore)
    }

    @Test
    fun search_rethrowsCancellationInsteadOfSwallowingIt() = runTest {
        // 取消被 runCatching 吃掉会让页面切走后仍在后台拼结果
        val hub = ProviderHub(listOf(CancellingProvider("a")), enabledIds = { setOf("a") })
        assertFailsWith<kotlinx.coroutines.CancellationException> { hub.search("x") }
    }
}

private class CancellingProvider(override val id: String) : VideoProvider {
    override val displayName: String = id

    override val capabilities: Set<Capability> = setOf(Capability.SEARCH)

    override suspend fun home(): List<FeedSection> = emptyList()

    override suspend fun search(query: String, page: Int): FeedPage =
        throw kotlinx.coroutines.CancellationException("page left")

    override suspend fun detail(id: MediaId): MediaDetail = MediaDetail(id = id, title = id.value)

    override suspend fun resolve(id: MediaId, quality: Quality): PlaybackSpec =
        PlaybackSpec(listOf(PlaybackCandidate("https://x/y.m3u8", Container.HLS)))
}

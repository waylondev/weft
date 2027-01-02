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
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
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

/** 同时实现 [CollectionProvider] 的源：用来固定「合集能力只转发给认它的源」。 */
private class CollectionFakeProvider(
    override val id: String,
) : VideoProvider, CollectionProvider {

    override val displayName: String = id
    override val capabilities: Set<Capability> = setOf(Capability.FEED)

    var lastCollectionId: String? = null
    var lastPage: Int = -1

    override suspend fun home(): List<FeedSection> = emptyList()

    override suspend fun search(query: String, page: Int): FeedPage = FeedPage(emptyList())

    override suspend fun detail(id: MediaId): MediaDetail = MediaDetail(id = id, title = id.value)

    override suspend fun resolve(id: MediaId, quality: Quality): PlaybackSpec =
        PlaybackSpec(listOf(PlaybackCandidate("https://x/y.m3u8", Container.HLS)))

    override suspend fun collectionPage(collectionId: String, page: Int, limit: Int): FeedPage {
        lastCollectionId = collectionId
        lastPage = page
        return FeedPage(
            listOf(MediaItem(MediaId(id, "c-$collectionId"), title = "合集集")),
            nextPage = page + 1,
        )
    }
}

/** 同时实现 [AuthorCollectionProvider] 的源：固定「作者合集能力只转发给认它的源」。 */
private class AuthorCollectionFakeProvider(
    override val id: String,
) : VideoProvider, AuthorCollectionProvider {

    override val displayName: String = id
    override val capabilities: Set<Capability> = setOf(Capability.FEED)

    var lastAuthorId: String? = null
    var lastPage: Int = -1

    override suspend fun home(): List<FeedSection> = emptyList()

    override suspend fun search(query: String, page: Int): FeedPage = FeedPage(emptyList())

    override suspend fun detail(id: MediaId): MediaDetail = MediaDetail(id = id, title = id.value)

    override suspend fun resolve(id: MediaId, quality: Quality): PlaybackSpec =
        PlaybackSpec(listOf(PlaybackCandidate("https://x/y.m3u8", Container.HLS)))

    override suspend fun authorCollections(authorId: String, page: Int, limit: Int): FeedPage {
        lastAuthorId = authorId
        lastPage = page
        return FeedPage(
            listOf(MediaItem(MediaId(id, "a-$authorId"), title = "作者合集")),
            nextPage = page + 1,
        )
    }
}

class ProviderHubTest {

    @Test
    fun `collection page is capability gated and forwarded`() = runTest {
        val plain = FakeProvider("plain")
        val coll = CollectionFakeProvider("coll")
        val hub = ProviderHub(listOf(plain, coll), { emptySet() })

        // 不支持 CollectionProvider 的源：能力缺失，诚实返回空页，不抛异常。
        val unsupported = hub.collectionPage("plain", "c1", page = 1, limit = 20)
        assertTrue(unsupported.items.isEmpty())
        assertNull(unsupported.nextPage)

        // 未知源同样空页。
        val unknown = hub.collectionPage("nope", "c1")
        assertTrue(unknown.items.isEmpty())

        // 支持的源：collectionId / page 原样转发，并透传分页。
        val page = hub.collectionPage("coll", "335692980_457642", page = 2, limit = 20)
        assertEquals(1, page.items.size)
        assertEquals(3, page.nextPage)
        assertEquals("335692980_457642", coll.lastCollectionId)
        assertEquals(2, coll.lastPage)
    }

    @Test
    fun `author collections page is capability gated and forwarded`() = runTest {
        val plain = FakeProvider("plain")
        val author = AuthorCollectionFakeProvider("author")
        val hub = ProviderHub(listOf(plain, author), { emptySet() })

        // 不支持 AuthorCollectionProvider 的源：能力缺失，诚实返回空页，不抛异常。
        val unsupported = hub.authorCollections("plain", "335692980", page = 1, limit = 20)
        assertTrue(unsupported.items.isEmpty())
        assertNull(unsupported.nextPage)

        // 未知源同样空页。
        val unknown = hub.authorCollections("nope", "1")
        assertTrue(unknown.items.isEmpty())

        // 支持的源：authorId / page 原样转发，并透传分页。
        val page = hub.authorCollections("author", "335692980", page = 2, limit = 10)
        assertEquals(1, page.items.size)
        assertEquals(3, page.nextPage)
        assertEquals("335692980", author.lastAuthorId)
        assertEquals(2, author.lastPage)
    }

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
        val page = hub.searchPaged("动画", page = 1, filter = SearchFilter(sort = SearchSort.Views))
        // 认约束的源拿到 filter，不认的源照常出结果——谁都不能因此消失
        assertEquals(SearchFilter(sort = SearchSort.Views), filterable.lastFilter)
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

    @Test
    fun searchIn_queriesOnlyTheNamedSourceAndPassesItsPaging() = runTest {
        val a = FakeProvider("a", hasNextPage = true)
        val b = FakeProvider("b")
        val hub = ProviderHub(listOf(a, b), enabledIds = { setOf("a", "b") })

        val pageA = hub.searchIn("a", "猫")
        assertEquals(1, pageA.items.size)
        assertEquals("a", pageA.items.single().id.providerId, "单源搜索不能混进别的源")
        assertTrue(pageA.hasMore, "该源自己的下一页游标要原样透传，不能被别的源决定")

        val pageB = hub.searchIn("b", "猫")
        assertEquals("b", pageB.items.single().id.providerId)
        assertFalse(pageB.hasMore)
    }

    @Test
    fun searchIn_returnsEmptyForUnknownDisabledOrNonSearchableSource() = runTest {
        val a = FakeProvider("a")
        val disabled = FakeProvider("disabled")
        val noSearch = FakeProvider("nosearch", capabilities = setOf(Capability.FEED))
        val hub = ProviderHub(
            listOf(a, disabled, noSearch),
            enabledIds = { setOf("a", "nosearch") },
        )

        assertFalse(hub.searchIn("disabled", "猫").hasMore, "未启用的源不查")
        assertTrue(hub.searchIn("disabled", "猫").items.isEmpty())
        assertTrue(hub.searchIn("ghost", "猫").items.isEmpty(), "不存在的源兜底为空页而不是抛错")
        assertTrue(hub.searchIn("nosearch", "猫").items.isEmpty(), "没声明 SEARCH 的源不查")
        assertTrue(hub.searchIn("a", "   ").items.isEmpty(), "空关键词直接空页")
    }

    @Test
    fun searchIn_passesFilterOnlyToFilterableSource() = runTest {
        val filterable = FilterableFakeProvider("f")
        val plain = FakeProvider("p")
        val hub = ProviderHub(listOf(filterable, plain), enabledIds = { setOf("f", "p") })
        val filter = SearchFilter(sort = SearchSort.Views)

        val filtered = hub.searchIn("f", "猫", filter = filter)
        assertEquals(filter, filterable.lastFilter)
        assertEquals(0, filterable.plainCalls)
        assertEquals("filtered", filtered.items.single().id.value)

        // 不支持筛选的源：带约束也走普通搜索，不能因为多了参数就崩
        val plainPage = hub.searchIn("p", "猫", filter = filter)
        assertEquals("p", plainPage.items.single().id.providerId)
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

/**
 * 首屏不再等最慢的那个源。
 *
 * 以前 `home()` 是 awaitAll：一个源卡到 12s 超时，整页空等 12s，
 * 用户看到的是"打开 App 什么都没有"。现在每源独立发车，先回来的先上屏。
 * 顺序仍按声明顺序，慢源回来后插回自己的位置——但上层要不要重排是上层的事。
 */
class ProviderHubStreamTest {

    private fun hub(vararg providers: VideoProvider, timeoutMs: Long = 5_000) = ProviderHub(
        providers.toList(),
        enabledIds = { providers.map { it.id }.toSet() },
        homeTimeoutMs = timeoutMs,
    )

    @Test
    fun `fast source shows up before the slow one returns`() = runTest {
        val fast = FakeProvider("fast", delayMs = 100)
        val slow = FakeProvider("slow", delayMs = 3_000)
        val seen = hub(fast, slow).homeUpdates().toList()

        val first = seen.first()
        assertEquals(listOf("fast/trending"), first.sections.map { it.key }, "慢源没回来之前，快源的内容必须已经能看")
        assertEquals(listOf("slow"), first.pending, "还没回来的源要明确标成 pending，界面才知道还要不要等")
        assertFalse(first.done)

        val last = seen.last()
        assertEquals(listOf("fast/trending", "slow/trending"), last.sections.map { it.key }, "两源都到齐时顺序按声明顺序，不按到达顺序")
        assertTrue(last.done)
        assertTrue(last.failed.isEmpty())
    }

    @Test
    fun `a failing source is named instead of silently missing`() = runTest {
        val ok = FakeProvider("ok", delayMs = 0)
        val dead = FakeProvider("dead", delayMs = 0, fail = true)
        val last = hub(ok, dead).homeUpdates().toList().last()

        assertEquals(listOf("ok/trending"), last.sections.map { it.key })
        assertEquals(listOf("dead"), last.failed, "源挂了要能指名道姓，界面才有东西可提示")
        assertTrue(last.done)
    }

    @Test
    fun `a hung source times out by itself and stops holding the page`() = runTest {
        val ok = FakeProvider("ok", delayMs = 0)
        val hung = FakeProvider("hung", delayMs = 60_000)
        val seen = hub(ok, hung, timeoutMs = 2_000).homeUpdates().toList()

        assertEquals(listOf("ok/trending"), seen.first().sections.map { it.key })
        assertEquals(listOf("hung"), seen.last().failed, "超时等于这一轮这个源没内容，不是永远卡住")
        assertTrue(seen.last().done)
    }

    @Test
    fun `no enabled source finishes immediately with an empty page`() = runTest {
        val hub = ProviderHub(listOf(FakeProvider("x")), enabledIds = { emptySet() })
        val seen = hub.homeUpdates().toList()
        assertEquals(1, seen.size)
        assertTrue(seen.single().done)
        assertTrue(seen.single().sections.isEmpty())
    }
}

package dev.waylon.weft.tv.ui

import dev.waylon.weft.core.model.FeedSection
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.MediaItem
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 首页该先给谁看。
 *
 * 这里每一条都对应真机上"第一眼就是废的"的那类情况：
 * 门面是演示测试片、门面没有封面、门面是一张塞满弹幕的直播截图、真实内容被挤到屏幕外。
 */
class HomeOrderingTest {

    private fun item(
        id: String,
        poster: String? = null,
        backdrop: String? = null,
        live: Boolean = false,
    ) = MediaItem(
        id = MediaId("bilibili", id),
        title = id,
        posterUrl = poster,
        backdropUrl = backdrop,
        live = live,
    )

    private fun liveItem(id: String, poster: String? = null) =
        item(id = id, poster = poster, live = true)

    private fun demoItem(id: String) = MediaItem(id = MediaId("demo", id), title = id)

    private fun section(key: String, vararg items: MediaItem) =
        FeedSection(key = key, title = key, items = items.toList())

    private val mixed = listOf(
        section("demo/featured", demoItem("BigBuckBunny")),
        section("demo/formats", demoItem("hls")),
        section("bili/live", liveItem("L1", poster = "p1")),
        section("bili/popular", item("P1", poster = "p2")),
        section("bili/rank_all", item("R1", poster = "p3")),
    )

    @Test
    fun `vod comes before live before demo, groups keep source order`() {
        assertEquals(
            listOf("bili/popular", "bili/rank_all", "bili/live", "demo/featured", "demo/formats"),
            HomeOrdering.sections(mixed).map { it.key },
            "点播先于直播，演示源永远最后",
        )
    }

    @Test
    fun `hero never picks the demo item when real content exists`() {
        assertEquals("P1", HomeOrdering.hero(mixed)?.title, "门面必须是真实点播内容，不能是测试片")
    }

    @Test
    fun `hero prefers vod over live even when only the live one has artwork`() {
        val sections = listOf(
            section("bili/live", liveItem("fancy-live", poster = "p")),
            section("bili/popular", item("plain-vod")),
        )
        assertEquals(
            "plain-vod",
            HomeOrdering.hero(sections)?.title,
            "宁可门面没图，也不要把直播截图铺满第一屏",
        )
    }

    @Test
    fun `hero falls back to live when there is no vod at all`() {
        assertEquals("room", HomeOrdering.hero(listOf(section("bili/live", liveItem("room", poster = "p"))))?.title)
    }

    @Test
    fun `hero prefers the first vod item that actually has artwork`() {
        val sections = listOf(section("bili/popular", item("noart-1"), item("withposter", poster = "p")))
        assertEquals("withposter", HomeOrdering.hero(sections)?.title)
    }

    @Test
    fun `backdrop counts as artwork`() {
        assertEquals(
            "backdrop-only",
            HomeOrdering.hero(listOf(section("bili/popular", item("backdrop-only", backdrop = "b"))))?.title,
        )
    }

    @Test
    fun `falls back through real-without-art then demo`() {
        val realNoArt = listOf(section("bili/popular", item("noart")))
        assertEquals("noart", HomeOrdering.hero(realNoArt)?.title, "没图也要用真实内容，别退回演示片")

        val onlyDemo = listOf(section("demo/featured", demoItem("bbb")))
        assertEquals("bbb", HomeOrdering.hero(onlyDemo)?.title, "只有演示源时只能用它")
    }

    @Test
    fun `empty home yields no hero instead of a placeholder`() {
        assertNull(HomeOrdering.hero(emptyList()))
        assertTrue(HomeOrdering.sections(emptyList()).isEmpty())
    }

    @Test
    fun `live is read from the item, key is only the empty-section fallback`() {
        assertTrue(HomeOrdering.isLive(section("bili/live", liveItem("x"))))
        assertFalse(HomeOrdering.isLive(section("bili/popular", item("y"))))
        // 空分区不能崩：退回看 key
        assertTrue(HomeOrdering.isLive(section("bili/live")))
        assertFalse(HomeOrdering.isLive(section("bili/popular")))
    }

    @Test
    fun `provider is read from the section key prefix`() {
        assertEquals("bili", HomeOrdering.providerOf(section("bili/popular")))
        assertEquals("demo", HomeOrdering.providerOf(section("demo/featured")))
        // 没有斜杠时整串当 provider，不能崩
        assertEquals("plain", HomeOrdering.providerOf(section("plain")))
    }

    @Test
    fun `demo detection is shared by sections and hero`() {
        assertTrue(HomeOrdering.isDemo(section("demo/featured")))
        assertFalse(HomeOrdering.isDemo(section("bili/popular")))
    }
}

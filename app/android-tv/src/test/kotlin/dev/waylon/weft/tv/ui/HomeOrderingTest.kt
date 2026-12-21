package dev.waylon.weft.tv.ui

import dev.waylon.weft.core.model.FeedSection
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.MediaItem
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 首页该先给谁看。
 *
 * 首页只有分类行，顺序就是用户最常看的东西的先后：
 * 真实点播在前、直播在后、演示源垫底，源内相对顺序不动。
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
    fun `empty home yields no sections instead of a placeholder`() {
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

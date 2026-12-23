package dev.waylon.weft.tv.ui

import dev.waylon.weft.core.model.FeedSection
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 首页一级切分：推荐 / 热门。
 *
 * 这里钉住的是"哪个分区算推荐"和"chip 上写什么"，因为这两条决定了用户能不能
 * 在首页找到他记得的那个分区——标签写错就是"明明有这个分区却认不出来"。
 */
class HomeTabsTest {

    private fun section(key: String, title: String) =
        FeedSection(key = key, title = title, items = emptyList(), providerId = "bili")

    @Test
    fun `recommend feed is recommend, never popular`() {
        assertTrue(HomeTabs.isRecommend(section("bili/recommend", "推荐")))
        assertTrue(HomeTabs.isRecommend(section("recommend", "推荐")))
        // 热门是全站同一张榜，不是"给你挑的"——不许拿它冒充推荐
        assertFalse(HomeTabs.isRecommend(section("bili/popular", "热门")))
        assertFalse(HomeTabs.isRecommend(section("bili/rank_all", "全站排行")))
        assertFalse(HomeTabs.isRecommend(section("bili/rank_anime", "动画排行")))
    }

    @Test
    fun `recommend and hot split keeps every section`() {
        val all = listOf(
            section("bili/recommend", "推荐"),
            section("bili/popular", "热门"),
            section("bili/rank_anime", "动画排行"),
            section("bili/rank_all", "全站排行"),
            section("playlist/playlists", "我的播单"),
        )
        assertEquals("bili/recommend", HomeTabs.recommendOf(all)?.key)
        assertEquals(
            listOf("bili/popular", "bili/rank_anime", "bili/rank_all", "playlist/playlists"),
            HomeTabs.hotOf(all).map { it.key },
        )
    }

    @Test
    fun `provider prefix, ranking suffix and live wording are stripped`() {
        assertEquals("热门", HomeTabs.labelOf(section("bili/popular", "哔哩哔哩 · 热门")))
        assertEquals("动画", HomeTabs.labelOf(section("bili/rank_anime", "动画排行")))
        assertEquals("全站", HomeTabs.labelOf(section("bili/rank_all", "全站排行")))
        assertEquals("直播", HomeTabs.labelOf(section("bili/live", "正在直播")))
    }

    @Test
    fun `other sources keep their own title`() {
        assertEquals("我的播单", HomeTabs.labelOf(section("playlist/playlists", "我的播单")))
        assertEquals("archive.org 精选", HomeTabs.labelOf(section("archive/featured", "archive.org 精选")))
    }

    @Test
    fun `empty title falls back to the key tail`() {
        assertEquals("rank_game", HomeTabs.labelOf(section("bili/rank_game", "  ")))
    }

    @Test
    fun `no recommend section means no recommend feed`() {
        // 拿不到推荐就空着，不拿热门顶——顶上去用户看到的是别人的榜单
        assertNull(HomeTabs.recommendOf(listOf(section("bili/popular", "热门"), section("playlist/playlists", "我的播单"))))
    }
}

package dev.waylon.weft.provider.peertube

import dev.waylon.weft.core.model.ProviderError
import dev.waylon.weft.core.network.WeftHttp
import dev.waylon.weft.core.provider.SearchSort
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * PeerTube 搜索排序只允许上游实测生效的参数（2026-12-31 对 sepiasearch.org 真实请求验证：
 * `-createdAt` 日期降序、`-views` 播放量降序；综合为联邦相关度，不传 sort）。
 * 弹幕排序上游不支持，必须 fail-closed，而不是静默降级成综合（那等于假排序）。
 */
class PeerTubeSearchSortTest {

    private val api = PeerTubeApi(WeftHttp())

    @Test
    fun sortMappingMatchesVerifiedSepiaSearchParams() {
        assertNull(PeerTubeProvider.searchSortParam(SearchSort.Relevance))
        assertEquals("-createdAt", PeerTubeProvider.searchSortParam(SearchSort.Latest))
        assertEquals("-views", PeerTubeProvider.searchSortParam(SearchSort.Views))
    }

    @Test
    fun danmakuSortFailsClosedInsteadOfSilentFallback() {
        try {
            PeerTubeProvider.searchSortParam(SearchSort.Danmaku)
            fail("PeerTube 无弹幕排序，不应静默降级为综合")
        } catch (e: ProviderError.Unsupported) {
            assertTrue(e.message?.contains("弹幕") == true)
        }
    }

    @Test
    fun searchUrlCarriesVerifiedSortAndKeepsPaging() {
        val relevance = api.searchUrl("科技", count = 20, start = 0, sort = null)
        assertTrue(relevance.startsWith("https://sepiasearch.org/api/v1/search/videos?"))
        assertTrue(relevance.contains("count=20&start=0&nsfw=false&isLive=false"))
        assertFalse(relevance.contains("sort="), "综合排序不应带 sort 参数")
        assertTrue(relevance.contains("search="))

        val newest = api.searchUrl("tech", count = 20, start = 20, sort = "-createdAt")
        assertTrue(newest.contains("start=20"))
        assertTrue(newest.endsWith("&sort=-createdAt"))

        val views = api.searchUrl("tech", count = 20, start = 0, sort = "-views")
        assertTrue(views.endsWith("&sort=-views"))
    }
}

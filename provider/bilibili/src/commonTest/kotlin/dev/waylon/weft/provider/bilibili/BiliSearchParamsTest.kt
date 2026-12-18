package dev.waylon.weft.provider.bilibili

import dev.waylon.weft.core.provider.SearchFilter
import dev.waylon.weft.core.provider.SearchSort
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 搜索参数映射。
 *
 * 这几条边界值错了，用户看到的是"筛选没生效"，而归因链条上没有任何线索，
 * 所以档位边界（正好 10 分钟、10 分 1 秒……）全部钉在测试里。
 */
class BiliSearchParamsTest {

    @Test
    fun `duration bucket boundaries`() {
        assertEquals(null, BiliSearchParams.durationBucket(null))
        assertEquals(1, BiliSearchParams.durationBucket(60))
        assertEquals(1, BiliSearchParams.durationBucket(600), "正好 10 分钟仍属于第一档")
        assertEquals(2, BiliSearchParams.durationBucket(601))
        assertEquals(2, BiliSearchParams.durationBucket(1_800))
        assertEquals(3, BiliSearchParams.durationBucket(1_801))
        assertEquals(3, BiliSearchParams.durationBucket(3_600))
        assertEquals(null, BiliSearchParams.durationBucket(3_601), "超过一小时没有更细的档，交给本地精筛")
    }

    @Test
    fun `ai duration limit becomes a server-side bucket`() {
        // AI 说「二十分钟以内」→ 档 2，服务端先粗筛，本地再用 1200 秒精修
        assertEquals(2, BiliSearchParams.durationBucket(1_200))
    }

    @Test
    fun `sort maps to order param`() {
        assertEquals(null, BiliSearchParams.order(SearchSort.Relevance), "综合就是不带 order")
        assertEquals("click", BiliSearchParams.order(SearchSort.Views))
        assertEquals("pubdate", BiliSearchParams.order(SearchSort.Latest))
        assertEquals("dm", BiliSearchParams.order(SearchSort.Danmaku))
    }

    @Test
    fun `default filter adds nothing`() {
        assertTrue(BiliSearchParams.extraParams(SearchFilter.Default).isEmpty())
    }

    @Test
    fun `combined filter yields both params`() {
        val params = BiliSearchParams.extraParams(SearchFilter(maxDurationSec = 1_200, sort = SearchSort.Views))
        assertEquals("2", params["duration"])
        assertEquals("click", params["order"])
    }
}

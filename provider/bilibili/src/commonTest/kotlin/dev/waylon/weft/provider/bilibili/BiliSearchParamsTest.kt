package dev.waylon.weft.provider.bilibili

import dev.waylon.weft.core.provider.SearchFilter
import dev.waylon.weft.core.provider.SearchSort
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 搜索参数映射。
 *
 * 这里钉住"排序映射正确、默认筛选不产生多余参数"，避免筛选静默失效。
 */
class BiliSearchParamsTest {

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
    fun `sort and category ride together`() {
        val params = BiliSearchParams.extraParams(
            SearchFilter(sort = SearchSort.Views, categoryId = 2),
        )
        assertEquals("click", params["order"])
        assertEquals("2", params["tids"])
    }
}

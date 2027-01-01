package dev.waylon.weft.provider.bilibili

import dev.waylon.weft.core.network.HttpTransport
import dev.waylon.weft.core.network.TransportRequest
import dev.waylon.weft.core.network.TransportResponse
import dev.waylon.weft.core.network.WeftHttp
import dev.waylon.weft.core.provider.SearchFilter
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 搜索末页判底回归（真机 361 发现）：
 * `order=click` 等少页排序 `numPages=1`、本页只有 9 条时，旧逻辑「本页非空就给 page+1」
 * 仍去请求第 2 页；末页 `code=0` 但无 `result` 的空降级体又被当成软风控重试，
 * 最终在列表尾部误报「加载失败，点此重试」。
 */
class BiliSearchPagingTest {

    private class ScriptedTransport(
        private val searchBody: (page: Int) -> String,
    ) : HttpTransport {
        var searchCalls = 0
        val pages = mutableListOf<Int>()

        override suspend fun execute(request: TransportRequest): TransportResponse {
            val url = request.url
            val body = when {
                url.contains("finger/spi") ->
                    """{"code":0,"data":{"b_3":"b3","b_4":"b4"}}"""

                url.contains("web-interface/nav") ->
                    """{"code":-101,"data":{"wbi_img":{
                      "img_url":"https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png",
                      "sub_url":"https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"}}}""".trimIndent()

                url.contains("wbi/search/type") -> {
                    searchCalls++
                    val page = Regex("[?&]page=(\\d+)")
                        .find(url)?.groupValues?.get(1)?.toIntOrNull() ?: 1
                    pages += page
                    searchBody(page)
                }

                else -> """{"code":0,"data":{}}"""
            }
            return TransportResponse(200, body.encodeToByteArray())
        }
    }

    private fun videoArray(n: Int): String =
        (1..n).joinToString(",") { i ->
            """{"bvid":"BV1xx411c7m$i","title":"视频$i","duration":"12:34",
               "pubdate":1700000000,"author":"UP","play":1,"cid":1}"""
        }

    @Test
    fun `nextPage trusts server numPages and never probes beyond last page`() {
        // 即使本页取满 20 条，numPages=1 也必须判底（真机少页排序的关键回归）。
        assertNull(BiliSearchPaging.nextPage(current = 1, numPages = 1, returned = 20))
        assertEquals(2, BiliSearchPaging.nextPage(1, 3, 20))
        assertEquals(3, BiliSearchPaging.nextPage(2, 3, 20))
        assertNull(BiliSearchPaging.nextPage(3, 3, 20))

        // 缺总页数时回退满页启发式：满页才续，短页 / 空页立即到底。
        assertEquals(2, BiliSearchPaging.nextPage(1, null, 20))
        assertNull(BiliSearchPaging.nextPage(1, null, 9))
        assertNull(BiliSearchPaging.nextPage(1, null, 0))
    }

    @Test
    fun `searchPage reads numPages from data`() = runTest {
        val transport = ScriptedTransport {
            """{"code":0,"data":{"numResults":9,"numPages":1,"result":[${videoArray(9)}]}}"""
        }
        val api = BiliApi(WeftHttp(transport))

        val page = api.searchPage("三体", 1)

        assertEquals(9, page.videos.size)
        assertEquals(1, page.numPages)
    }

    @Test
    fun `continuation page missing result is treated as end without retry`() = runTest {
        // p1 正常且 numPages=1；p2 是末页空降级体（code=0、无 result、无 v_voucher）。
        // 续页不应抛 RateLimited、不应退避重试，直接按空末页收尾，避免尾部「加载失败」。
        val transport = ScriptedTransport { page ->
            if (page == 1) {
                """{"code":0,"data":{"numPages":1,"result":[${videoArray(9)}]}}"""
            } else {
                """{"code":0,"data":{}}"""
            }
        }
        val api = BiliApi(WeftHttp(transport))

        val first = api.searchPage("三体", 1)
        assertEquals(1, first.numPages)
        val second = api.searchPage("三体", 2)

        assertTrue(second.videos.isEmpty())
        assertEquals(2, transport.searchCalls, "首页 + 续页各请求一次；续页空体不得重试")
        assertEquals(listOf(1, 2), transport.pages)
    }

    @Test
    fun `provider search stops when numPages is one even if page is full`() = runTest {
        val transport = ScriptedTransport {
            """{"code":0,"data":{"numPages":1,"result":[${videoArray(20)}]}}"""
        }
        val provider = BiliProvider(WeftHttp(transport))

        val page = provider.search("三体", 1, SearchFilter.Default)

        assertEquals(20, page.items.size)
        assertNull(page.nextPage, "numPages=1 时 nextPage 必须为 null，不能再发第 2 页")
    }
}

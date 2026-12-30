package dev.waylon.weft.provider.acfun

import dev.waylon.weft.core.network.HttpTransport
import dev.waylon.weft.core.network.TransportRequest
import dev.waylon.weft.core.network.TransportResponse
import dev.waylon.weft.core.network.WeftHttp
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 频道/搜索分页决策回归（不碰网络，传输层按请求页码回放裁剪响应）。
 *
 * 真实接口 2026-12-30 实测：游戏 cid=59 首页稳定 28 条，page=2/3 为 30/29 条且首条不同，
 * 越界 page=9999 回 result=21、feed=[]；响应不返回 hasMore/游标，每页条数在 28/29/30 间波动，
 * total 封顶 10000。旧实现用“本页满 30 条”推断下一页，导致 28 条的首页直接判底、第二页永不请求。
 */
class AcFunProviderPagingTest {

    private fun feedJson(n: Int, result: Int = 0): String {
        if (n == 0) return """{"result":$result,"total":10000,"feed":[]}"""
        val items = (1..n).joinToString(",") {
            """{"dougaId":"491306$it","title":"视频$it","coverUrl":"https://x/$it.jpg",
               "user":{"name":"up$it"},"durationMillis":1000,"viewCount":100}"""
        }
        return """{"result":$result,"total":10000,"feed":[$items]}"""
    }

    private fun provider(responder: (requestBody: String) -> String): AcFunProvider {
        val transport = object : HttpTransport {
            override suspend fun execute(request: TransportRequest): TransportResponse =
                TransportResponse(200, responder(request.body?.decodeToString().orEmpty()).encodeToByteArray())
        }
        return AcFunProvider(WeftHttp(transport))
    }

    @Test
    fun first_page_with_28_items_still_has_next_page() = runBlocking {
        val p = provider { body -> if (body.contains("page=1")) feedJson(28) else feedJson(30) }

        val first = p.section("c59", 1)!!
        assertEquals(28, first.items.size)
        assertEquals(2, first.nextPage, "不足 30 条的首页也必须给出下一页，不能提前判底")

        val second = p.section("c59", 2)!!
        assertEquals(30, second.items.size)
        assertEquals(3, second.nextPage)
    }

    @Test
    fun section_page_delegates_to_paged_channel_feed() = runBlocking {
        // HomeViewModel 续页只调 sectionPage：它必须和 section 一样走页码接口，
        // 不能落到接口默认的空页（否则首屏后立刻判底）。
        val p = provider { body -> if (body.contains("page=2")) feedJson(30) else feedJson(28) }

        val page2 = p.sectionPage("c59", 2)
        assertEquals(30, page2.items.size)
        assertEquals(3, page2.nextPage)
    }

    @Test
    fun out_of_range_empty_feed_ends_paging() = runBlocking {
        val p = provider { feedJson(0, result = 21) }

        val page = p.section("c59", 4)!!
        assertEquals(0, page.items.size)
        assertNull(page.nextPage)
    }

    @Test
    fun search_without_total_keeps_paging_while_non_empty() = runBlocking {
        // 缺 totalNum/pageNum 时，非空页也给下一页，不再要求“满 30 条”。
        val p = provider {
            val items = (1..2).joinToString(",") {
                """{"contentId":"s$it","title":"t$it","coverUrl":"u"}"""
            }
            """{"result":0,"videoList":[$items]}"""
        }

        val page = p.search("测试", 1)
        assertEquals(2, page.items.size)
        assertEquals(2, page.nextPage)
    }
}

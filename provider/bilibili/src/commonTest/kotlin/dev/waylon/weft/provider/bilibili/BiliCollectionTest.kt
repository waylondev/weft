package dev.waylon.weft.provider.bilibili

import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.ProviderError
import dev.waylon.weft.core.network.HttpTransport
import dev.waylon.weft.core.network.TransportRequest
import dev.waylon.weft.core.network.TransportResponse
import dev.waylon.weft.core.network.WeftHttp
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 合集（UGC season）链路：`view` 取合集摘要、`seasons_archives_list` 真分页、
 * [CollectionProvider] 能力契约，以及非法 id / 上游风控的处理。
 *
 * 字段结构来自 2027-01-02 家用宽带匿名实测（样本 mid=335692980 / season_id=457642，
 * 合集《历史年度混剪》ep_count=14）；载荷为精简构造，只固定「上游这么返回时我们这么读」。
 */
class BiliCollectionTest {

    private class FakeTransport(private val routes: List<Pair<String, String>>) : HttpTransport {
        val calls = mutableListOf<TransportRequest>()

        override suspend fun execute(request: TransportRequest): TransportResponse {
            calls += request
            val body = routes.firstOrNull { request.url.contains(it.first) }?.second
                ?: return TransportResponse(404, ByteArray(0))
            return TransportResponse(200, body.encodeToByteArray())
        }
    }

    private val finger = "x/frontend/finger/spi" to
        """{"code":0,"data":{"b_3":"b3","b_4":"b4"}}"""

    private fun transport(vararg routes: Pair<String, String>): FakeTransport =
        FakeTransport(listOf(finger) + routes.toList())

    private fun provider(t: FakeTransport): BiliProvider = BiliProvider(WeftHttp(t))

    /** 构造 archives 响应：[count] 条视频，[total] 为 data.page.total（null 表示缺失）。 */
    private fun archivesBody(count: Int, total: Int?): String {
        val items = (1..count).joinToString(",") { i ->
            """{"bvid":"BV1000000$i","title":"合集视频$i","pic":"http://i0.hdslb.com/$i.jpg",""" +
                """"owner":{"name":"UP"},"stat":{"view":$i},"duration":"01:0$i"}"""
        }
        val page = if (total != null) {
            """"page":{"total":$total,"page_num":1,"page_size":5},"""
        } else {
            ""
        }
        return """{"code":0,"data":{$page"archives":[$items]}}"""
    }

    private fun viewBody(hasSeason: Boolean): String {
        val season = if (hasSeason) {
            ""","ugc_season":{"id":457642,"title":"历史年度混剪","ep_count":14,"sections":[]}"""
        } else {
            ""
        }
        return """{"code":0,"data":{
            "bvid":"BV1cv1ZzeER8","aid":1,"cid":123,"title":"合集样本","pic":"http://i0.hdslb.com/x.jpg",
            "owner":{"mid":335692980,"name":"百万剪辑狮"},"stat":{"view":100,"danmaku":1,"like":2},
            "pubdate":1760000000,"duration":120$season}}"""
    }

    private val pagesBody =
        """{"code":0,"data":[{"cid":123,"page":1,"part":"正片","duration":120}]}"""

    @Test
    fun `collection page maps items and asks next page from total`() = runTest {
        val t = transport("seasons_archives_list" to archivesBody(count = 5, total = 14))
        val page = provider(t).collectionPage("335692980_457642", page = 1, limit = 5)

        assertEquals(5, page.items.size)
        assertEquals("BV10000001", page.items.first().id.value)
        assertEquals("B站", page.items.first().badge)
        assertEquals(2, page.nextPage, "5/14，第 1 页之后还有第 2 页")
        val url = t.calls.last().url
        assertTrue(url.contains("mid=335692980"))
        assertTrue(url.contains("season_id=457642"))
        assertTrue(url.contains("page_num=1"))
        assertTrue(url.contains("page_size=5"))
    }

    @Test
    fun `last page computed from total has no next`() = runTest {
        val t = transport("seasons_archives_list" to archivesBody(count = 4, total = 14))
        val page = provider(t).collectionPage("335692980_457642", page = 3, limit = 5)

        assertEquals(4, page.items.size)
        assertNull(page.nextPage, "3*5=15 >= total 14，已是最后一页")
    }

    @Test
    fun `missing total uses full-page heuristic and short page ends`() = runTest {
        val full = transport("seasons_archives_list" to archivesBody(count = 5, total = null))
        assertEquals(2, provider(full).collectionPage("335692980_457642", page = 1, limit = 5).nextPage)

        val short = transport("seasons_archives_list" to archivesBody(count = 3, total = null))
        assertNull(
            provider(short).collectionPage("335692980_457642", page = 1, limit = 5).nextPage,
            "总数缺失时不满一页即到底",
        )
    }

    @Test
    fun `invalid collection id returns empty without request`() = runTest {
        val t = transport()
        val page = provider(t).collectionPage("garbage", page = 1, limit = 20)

        assertTrue(page.items.isEmpty())
        assertNull(page.nextPage)
        assertTrue(t.calls.none { it.url.contains("seasons_archives_list") }, "坏 id 不应发请求")
    }

    @Test
    fun `upstream risk control propagates instead of faking empty`() = runTest {
        val t = transport(
            "seasons_archives_list" to """{"code":-412,"message":"request was banned"}""",
        )
        assertFailsWith<ProviderError.RateLimited> {
            provider(t).collectionPage("335692980_457642", page = 1, limit = 20)
        }
    }

    @Test
    fun `detail carries collection info from ugc_season`() = runTest {
        val t = transport(
            "x/player/pagelist" to pagesBody,
            "x/web-interface/view" to viewBody(hasSeason = true),
        )
        val detail = provider(t).detail(MediaId(BiliProvider.ID, "BV1cv1ZzeER8"))

        val collection = requireNotNull(detail.collection)
        assertEquals("335692980_457642", collection.id)
        assertEquals("历史年度混剪", collection.title)
        assertEquals(14, collection.total)
        assertEquals("百万剪辑狮", detail.author)
        assertEquals("335692980", detail.authorId)
    }

    @Test
    fun `detail without ugc_season has no collection entry`() = runTest {
        val t = transport(
            "x/player/pagelist" to pagesBody,
            "x/web-interface/view" to viewBody(hasSeason = false),
        )
        val detail = provider(t).detail(MediaId(BiliProvider.ID, "BV1cv1ZzeER8"))

        assertNull(detail.collection)
    }
}

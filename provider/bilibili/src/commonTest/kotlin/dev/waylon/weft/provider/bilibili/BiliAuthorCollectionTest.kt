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
 * 作者「合集 / 系列」聚合链路：
 * - `seasons_series_list`（wbi 签名、合集在前系列在后的混合真分页）解析；
 * - `x/series/archives` 视频系列分集（精简结构、整数秒 duration、pn/ps）；
 * - [BiliProvider.collectionPage] 按 `series_` 前缀把系列 id 路由到正确接口，旧 `<mid>_<seasonId>` 不变；
 * - 非法作者 id 不发请求、上游风控原样抛出。
 *
 * 字段结构来自 2027-01-02 家用宽带匿名实测（样本 mid=335692980，season=457642，series=1890134）；
 * 载荷为精简构造，只固定「上游这么返回时我们这么读」。
 */
class BiliAuthorCollectionTest {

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

    // nav 即使 code=-101（未登录）也下发 wbi_img；key() 不判 code，签名只依赖这两张图。
    private val nav = "x/web-interface/nav" to
        """{"code":-101,"data":{"wbi_img":{
            "img_url":"https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png",
            "sub_url":"https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"}}}"""

    private fun transport(vararg routes: Pair<String, String>): FakeTransport =
        FakeTransport(listOf(finger, nav) + routes.toList())

    private fun provider(t: FakeTransport): BiliProvider = BiliProvider(WeftHttp(t))

    private fun authorListBody(total: Int, seasonCount: Int, seriesCount: Int): String {
        val seasons = (1..seasonCount).joinToString(",") { i ->
            """{"meta":{"season_id":${457640 + i},"title":"合集标题$i","name":"合集·合集标题$i",
                "cover":"http://i0.hdslb.com/s$i.jpg","total":${10 + i}}}"""
        }
        val series = (1..seriesCount).joinToString(",") { i ->
            """{"meta":{"series_id":${1890130 + i},"name":"系列标题$i",
                "cover":"http://i0.hdslb.com/x$i.jpg","total":${4 + i}}}"""
        }
        return """{"code":0,"data":{"items_lists":{
            "page":{"page_num":1,"page_size":10,"total":$total},
            "seasons_list":[$seasons],
            "series_list":[$series]}}}"""
    }

    @Test
    fun `author collections merge seasons then series with type badge and route id`() = runTest {
        val t = transport("seasons_series_list" to authorListBody(total = 2, seasonCount = 1, seriesCount = 1))
        val page = provider(t).authorCollections("335692980", page = 1, limit = 20)

        assertEquals(2, page.items.size)
        // 顺序照上游：合集在前、系列在后。
        val season = page.items[0]
        assertEquals("合集", season.badge)
        assertEquals("335692980_457641", season.id.value)
        // 干净标题取 meta.title；meta.name 的「合集·」前缀只作兜底，这里不应出现前缀。
        assertEquals("合集标题1", season.title)
        assertEquals("11 集", season.subtitle)
        assertTrue(season.posterUrl?.contains("s1.jpg") == true)

        val series = page.items[1]
        assertEquals("系列", series.badge)
        assertEquals("series_335692980_1890131", series.id.value)
        assertEquals("系列标题1", series.title)
        assertEquals("5 集", series.subtitle)

        // 页长被钳到上游稳定值 10；wbi 签名参数齐全。
        val url = t.calls.last().url
        assertTrue(url.contains("mid=335692980"))
        assertTrue(url.contains("page_num=1"))
        assertTrue(url.contains("page_size=10"))
        assertTrue(url.contains("w_rid=") && url.contains("wts="))
    }

    @Test
    fun `author collections paginate by mixed total`() = runTest {
        val first = transport("seasons_series_list" to authorListBody(total = 13, seasonCount = 10, seriesCount = 0))
        val p1 = provider(first).authorCollections("335692980", page = 1, limit = 20)
        assertEquals(10, p1.items.size)
        assertEquals(2, p1.nextPage, "10/13，第 1 页后还有第 2 页")

        val second = transport("seasons_series_list" to authorListBody(total = 13, seasonCount = 0, seriesCount = 3))
        val p2 = provider(second).authorCollections("335692980", page = 2, limit = 20)
        assertEquals(3, p2.items.size)
        assertNull(p2.nextPage, "2*10=20 >= total 13，已是最后一页")
    }

    @Test
    fun `series id routes to series archives and parses compact fields`() = runTest {
        val body = """{"code":0,"data":{"page":{"num":1,"size":20,"total":4},"archives":[
            {"bvid":"BV1s1","title":"系列视频1","pic":"http://i0.hdslb.com/a.jpg",
             "duration":214,"stat":{"view":100},"upMid":335692980,"pubdate":1760000000},
            {"bvid":"BV1s2","title":"系列视频2","pic":"http://i0.hdslb.com/b.jpg",
             "duration":30,"stat":{"view":5},"upMid":335692980}
        ]}}"""
        val t = transport("x/series/archives" to body)
        val page = provider(t).collectionPage("series_335692980_1890134", page = 1, limit = 20)

        assertEquals(2, page.items.size)
        assertEquals("BV1s1", page.items.first().id.value)
        // 整数秒 duration 正确换算成毫秒。
        assertEquals(214_000L, page.items.first().durationMs)
        // 精简结构没有 owner.name，作者留空而不是造假。
        assertNull(page.items.first().author)
        assertNull(page.nextPage, "total=4 小于一页 20，到底")

        val url = t.calls.last().url
        assertTrue(url.contains("series_id=1890134"))
        assertTrue(url.contains("pn=1"))
        assertTrue(url.contains("ps=20"))
        assertTrue(!url.contains("seasons_archives_list"))
    }

    @Test
    fun `invalid author id returns empty without request`() = runTest {
        val t = transport()
        val page = provider(t).authorCollections("not-a-mid", page = 1, limit = 20)
        assertTrue(page.items.isEmpty())
        assertNull(page.nextPage)
        assertTrue(t.calls.none { it.url.contains("seasons_series_list") }, "坏 authorId 不应发请求")
    }

    @Test
    fun `author list upstream risk control propagates`() = runTest {
        val t = transport(
            "seasons_series_list" to """{"code":-412,"message":"request was banned"}""",
        )
        assertFailsWith<ProviderError.RateLimited> {
            provider(t).authorCollections("335692980", page = 1, limit = 20)
        }
    }
}

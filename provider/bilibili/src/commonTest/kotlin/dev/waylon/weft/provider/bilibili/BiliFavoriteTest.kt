package dev.waylon.weft.provider.bilibili

import dev.waylon.weft.core.network.HttpTransport
import dev.waylon.weft.core.network.TransportRequest
import dev.waylon.weft.core.network.TransportResponse
import dev.waylon.weft.core.network.WeftHttp
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 收藏写入 `x/v3/fav/resource/deal` 的请求拼装。
 *
 * 真机 Cookie 已验证 add/del 都返回 code=0、`favoured` 状态正确翻转；这里把"发对请求"
 * 钉住：rid 必须是数字 aid（不是 bvid）、type=2、默认夹走 add/del_media_ids、
 * csrf=bili_jct，且带 Origin/Referer，否则 Web 写接口 -400。
 */
class BiliFavoriteTest {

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
    private val nav = "x/web-interface/nav" to
        """{"code":0,"data":{"mid":123,"uname":"t","isLogin":true}}"""
    private val folders = "fav/folder/created/list-all" to
        """{"code":0,"data":{"list":[{"id":2447973570,"title":"默认收藏夹","media_count":4}]}}"""
    private val deal = "fav/resource/deal" to
        """{"code":0,"message":"OK","data":{"success_num":0}}"""

    private fun api(transport: FakeTransport): BiliApi =
        BiliApi(WeftHttp(transport)).apply {
            setSession("SESSDATA=sess; bili_jct=jct; DedeUserID=123")
        }

    @Test
    fun `add favorite posts aid to default folder with csrf and origin`() = runTest {
        val transport = FakeTransport(listOf(finger, nav, folders, deal))
        val ok = api(transport).favorite(aid = 117863281069904L, added = true)

        assertTrue(ok)
        val req = transport.calls.first { it.url.contains("fav/resource/deal") }
        assertEquals("POST", req.method)
        val form = req.body!!.decodeToString()
        assertTrue(form.contains("rid=117863281069904"), "rid 必须是数字 aid：$form")
        assertTrue(form.contains("type=2"))
        assertTrue(form.contains("add_media_ids=2447973570"))
        assertTrue(form.contains("del_media_ids="))
        assertTrue(form.contains("csrf=jct"))
        assertEquals("https://www.bilibili.com", req.headers["Origin"])
        assertTrue(req.headers["Referer"]!!.contains("av117863281069904"))
    }

    @Test
    fun `remove favorite moves folder into del_media_ids`() = runTest {
        val transport = FakeTransport(listOf(finger, nav, folders, deal))
        val bili = api(transport)

        assertTrue(bili.favorite(117863281069904L, true))
        assertTrue(bili.favorite(117863281069904L, false))

        val deals = transport.calls.filter { it.url.contains("fav/resource/deal") }
        assertEquals(2, deals.size)
        val remove = deals.last().body!!.decodeToString()
        assertTrue(remove.contains("del_media_ids=2447973570"))
        assertTrue(remove.contains("add_media_ids="))
    }

    @Test
    fun `anonymous favorite never writes`() = runTest {
        val transport = FakeTransport(listOf(finger, nav, folders, deal))
        val bili = BiliApi(WeftHttp(transport)) // 不 setSession

        assertFalse(bili.favorite(117863281069904L, true))
        assertTrue(transport.calls.none { it.url.contains("fav/resource/deal") })
    }
}

package dev.waylon.weft.provider.bilibili

import dev.waylon.weft.core.model.Container
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 直播解析。夹具来自线上真实响应（`index/getList` 与 `getRoomPlayInfo`）。
 *
 * 这里最值钱的一条断言是"没开播不能当成错误"：接口对未开播房间照样返回 200，
 * 只是没有码流。要是把这当成网络失败，用户会在一个永远不会通的地址上反复重试。
 */
class BiliLiveTest {

    private fun resource(name: String): String {
        val stream = requireNotNull(this::class.java.classLoader.getResourceAsStream(name)) {
            "缺少测试夹具 $name"
        }
        return stream.use { it.readBytes().decodeToString() }
    }

    @Test
    fun `room list flattens modules and dedupes by room id`() {
        val rooms = BiliLiveParser.parseRooms(resource("live_list_sample.json"))
        assertTrue(rooms.isNotEmpty(), "真实首页应该有房间")
        assertEquals(rooms.size, rooms.map { it.roomId }.distinct().size, "同一房间不能出现两次")
        val first = rooms.first()
        assertTrue(first.roomId > 0)
        assertTrue(first.title.isNotBlank())
        assertTrue(first.cover.startsWith("https://"), "封面必须升级成 https")
        // 按在线人数降序：电视端一屏只有几张卡，热的必须在前
        assertEquals(rooms.map { it.online }.sortedDescending(), rooms.map { it.online })
    }

    @Test
    fun `stream picks hls fmp4 over other transports`() {
        val stream = BiliLiveParser.parseStream(resource("live_stream_sample.json"))
        requireNotNull(stream)
        assertTrue(stream.url.startsWith("https://"), "拉流地址必须是完整的 https 地址：${stream.url}")
        assertTrue(stream.url.contains("m3u8"), "应优先选 HLS：${stream.url}")
        assertEquals(Container.HLS, stream.container)
    }

    @Test
    fun `never-live room yields null instead of a broken url`() {
        // 夹具是格式化过的 JSON，冒号后有空格，用正则避免"替换没命中却以为测了"
        val body = resource("live_stream_sample.json")
            .replace(Regex("\"live_status\"\\s*:\\s*1"), "\"live_status\": 0")
        assertNull(BiliLiveParser.parseStream(body))
    }

    @Test
    fun `empty stream list yields null`() {
        val body = """{"code":0,"data":{"live_status":1,"playurl_info":{"playurl":{"stream":[]}}}}"""
        assertNull(BiliLiveParser.parseStream(body))
    }

    @Test
    fun `non-zero code is not a crash`() {
        assertTrue(BiliLiveParser.parseRooms("""{"code":-352,"message":"-352"}""").isEmpty())
        assertNull(BiliLiveParser.parseStream("""{"code":-352,"message":"-352"}"""))
    }
}

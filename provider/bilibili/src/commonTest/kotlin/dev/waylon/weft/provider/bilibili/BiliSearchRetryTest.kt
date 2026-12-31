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
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * B 站搜索风控（HTTP 200 + code=-412）的退避重试：
 * 连续切排序/翻页时登录态也会被限流，等一下、换新签名再试一次通常能过；
 * 但绝不能无限重试去放大风控。
 */
class BiliSearchRetryTest {

    private class CountingTransport(
        private val failFirst: Int,
        /** 搜索响应 code=0 但 data 整体缺失 / 缺少 result（软风控或接口降级）。 */
        private val missingResult: Boolean = false,
        /** 搜索正常但 result 是空数组（真实的「无结果」）。 */
        private val emptyResult: Boolean = false,
    ) : HttpTransport {
        var searchCalls = 0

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
                    when {
                        emptyResult -> """{"code":0,"data":{"result":[]}}"""
                        missingResult -> """{"code":0,"data":{}}"""
                        searchCalls <= failFirst ->
                            """{"code":-412,"message":"request was banned"}"""
                        else -> """{"code":0,"data":{"result":[
                          {"bvid":"BV1xx411c7mD","title":"三体","duration":"12:34",
                           "pubdate":1700000000,"author":"UP","play":1,"cid":1}]}}"""
                    }
                }

                else -> """{"code":0,"data":{}}"""
            }
            return TransportResponse(200, body.encodeToByteArray())
        }
    }

    @Test
    fun `search retries once after rate limited then succeeds`() = runTest {
        val transport = CountingTransport(failFirst = 1)
        val api = BiliApi(WeftHttp(transport))

        val videos = api.search("三体", 1)

        assertEquals(1, videos.size)
        assertEquals(2, transport.searchCalls, "首次 412 后应退避重试一次")
    }

    @Test
    fun `search gives up after max attempts and surfaces rate limited`() = runTest {
        val transport = CountingTransport(failFirst = 99)
        val api = BiliApi(WeftHttp(transport))

        assertFailsWith<ProviderError.RateLimited> { api.search("三体", 1) }
        assertEquals(2, transport.searchCalls, "最多尝试两次，不能无限重试放大风控")
    }

    @Test
    fun `code zero without result array is retried as rate limited rather than empty`() = runTest {
        // 真机软风控形态：HTTP 200、code=0，但 data 里既没有 result 也没有 v_voucher。
        // 这不是「这组词没结果」，必须按可重试限流处理，避免搜索页先闪空态、稍后又出内容。
        val transport = CountingTransport(failFirst = 99, missingResult = true)
        val api = BiliApi(WeftHttp(transport))

        assertFailsWith<ProviderError.RateLimited> { api.search("三体", 1) }
        assertEquals(2, transport.searchCalls, "缺字段同样走退避重试，最多两次")
    }

    @Test
    fun `empty result array is a genuine empty page and does not retry`() = runTest {
        val transport = CountingTransport(failFirst = 99, emptyResult = true)
        val api = BiliApi(WeftHttp(transport))

        val videos = api.search("生僻到不可能存在的词", 1)

        assertEquals(0, videos.size)
        assertEquals(1, transport.searchCalls, "result=[] 是正常空结果，不该重试")
    }

    @Test
    fun `bili live room has no danmaku support while a video does`() {
        // 源级实现了 DanmakuProvider，但直播间 live:<roomId> 没有视频 cid 弹幕锚点：
        // 内容级 supports() 关闭后，播放页不渲染弹幕入口、也不发弹幕请求。
        val provider = BiliProvider(WeftHttp(CountingTransport(failFirst = 0)))

        assertTrue(provider.supports(MediaId("bili", "BV1xx411c7mD|1")))
        assertFalse(provider.supports(MediaId("bili", "live:123456")))
    }
}

package dev.waylon.weft.provider.bilibili

import dev.waylon.weft.core.model.ProviderError
import dev.waylon.weft.core.network.HttpTransport
import dev.waylon.weft.core.network.TransportRequest
import dev.waylon.weft.core.network.TransportResponse
import dev.waylon.weft.core.network.WeftHttp
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * B 站搜索风控（HTTP 200 + code=-412）的退避重试：
 * 连续切排序/翻页时登录态也会被限流，等一下、换新签名再试一次通常能过；
 * 但绝不能无限重试去放大风控。
 */
class BiliSearchRetryTest {

    private class CountingTransport(private val failFirst: Int) : HttpTransport {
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
                    if (searchCalls <= failFirst) {
                        """{"code":-412,"message":"request was banned"}"""
                    } else {
                        """{"code":0,"data":{"result":[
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
}

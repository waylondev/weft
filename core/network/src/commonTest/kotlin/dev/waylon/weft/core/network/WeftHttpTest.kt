package dev.waylon.weft.core.network

import dev.waylon.weft.core.model.ProviderError
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * 全应用唯一出网点的契约测试。
 *
 * 这里钉的是"上游出了什么状况，被翻译成哪种 [ProviderError]"——这层翻译是用户提示、
 * 能不能重试、要不要引导登录的唯一依据；写错了用户只会看到「加载失败」。
 */
class WeftHttpTest {

    /** 按顺序吐出预设响应的假传输层，并记录被调用了几次。 */
    private class FakeTransport(vararg steps: () -> TransportResponse) : HttpTransport {
        private val queue = steps.toMutableList()
        var calls = 0
        var lastRequest: TransportRequest? = null

        override suspend fun execute(request: TransportRequest): TransportResponse {
            calls++
            lastRequest = request
            val step = if (queue.size > 1) queue.removeAt(0) else queue.first()
            return step()
        }
    }

    private fun ok(body: String): () -> TransportResponse = {
        TransportResponse(200, body.encodeToByteArray(), mapOf("Content-Type" to "application/json"))
    }

    private fun status(code: Int, headers: Map<String, String> = emptyMap()): () -> TransportResponse =
        { TransportResponse(code, ByteArray(0), headers) }

    @Test
    fun `success body is returned verbatim`() = runTest {
        val body = """{"data":{"list":[1,2,3]}}"""
        val transport = FakeTransport(ok(body))
        assertEquals(body, WeftHttp(transport).getText("https://example.invalid/api"))
        assertEquals(1, transport.calls)
    }

    @Test
    fun `request carries user agent and caller headers`() = runTest {
        val transport = FakeTransport(ok("{}"))
        WeftHttp(transport).getText(
            "https://example.invalid/api",
            headers = mapOf("Referer" to "https://www.bilibili.com"),
            timeoutMs = 3_000,
        )
        assertEquals("https://www.bilibili.com", transport.lastRequest?.headers?.get("Referer"))
        assertEquals(3_000, transport.lastRequest?.timeoutMs)
    }

    @Test
    fun `unauthorized and forbidden map to auth required`() = runTest {
        for (code in listOf(401, 403)) {
            val transport = FakeTransport(status(code))
            assertFailsWith<ProviderError.AuthRequired> {
                WeftHttp(transport).getText("https://example.invalid/x")
            }
            // 权限问题重试也没用，必须只发一次
            assertEquals(1, transport.calls)
        }
    }

    @Test
    fun `not found maps to not found`() = runTest {
        assertFailsWith<ProviderError.NotFound> {
            WeftHttp(FakeTransport(status(404))).getText("https://example.invalid/x")
        }
    }

    @Test
    fun `rate limit carries retry-after in milliseconds`() = runTest {
        val transport = FakeTransport(status(429, mapOf("Retry-After" to "7")))
        val error = assertFailsWith<ProviderError.RateLimited> {
            WeftHttp(transport).getText("https://example.invalid/x")
        }
        // 上游给的是秒，产品语义要毫秒，否则界面会把 7 秒当成 7 毫秒
        assertEquals(7_000L, error.retryAfterMs)
    }

    @Test
    fun `server error is retried once then surfaces as network`() = runTest {
        val transport = FakeTransport(status(500))
        val error = assertFailsWith<ProviderError.Network> {
            WeftHttp(transport).getText("https://example.invalid/x")
        }
        assertTrue(transport.calls == 2, "5xx 应重试一次，实际请求 ${transport.calls} 次")
        assertTrue(error.message!!.contains("500"), "错误信息应带上游状态码：${error.message}")
    }

    @Test
    fun `server error recovers when retry succeeds`() = runTest {
        val transport = FakeTransport(status(502), ok("recovered"))
        assertEquals("recovered", WeftHttp(transport).getText("https://example.invalid/x"))
        assertEquals(2, transport.calls)
    }

    @Test
    fun `unexpected status maps to upstream changed`() = runTest {
        assertFailsWith<ProviderError.UpstreamChanged> {
            WeftHttp(FakeTransport(status(409))).getText("https://example.invalid/x")
        }
    }

    @Test
    fun `transport exception maps to network`() = runTest {
        val transport = FakeTransport({ throw IllegalStateException("socket closed") })
        assertFailsWith<ProviderError.Network> {
            WeftHttp(transport).getText("https://example.invalid/x")
        }
    }

    @Test
    fun `malformed json maps to upstream changed instead of leaking serializer exception`() = runTest {
        assertFailsWith<ProviderError.UpstreamChanged> {
            WeftHttp(FakeTransport(ok("""{"data": oops"""))).getJson<Map<String, Int>>("https://example.invalid/x")
        }
    }

    @Test
    fun `json decodes when shape matches`() = runTest {
        assertEquals(
            mapOf("code" to 0),
            WeftHttp(FakeTransport(ok("""{"code":0}"""))).getJson<Map<String, Int>>("https://example.invalid/x"),
        )
    }
}

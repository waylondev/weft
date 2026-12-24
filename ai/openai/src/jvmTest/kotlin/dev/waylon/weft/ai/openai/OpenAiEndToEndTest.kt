package dev.waylon.weft.ai.openai

import com.sun.net.httpserver.HttpServer
import dev.waylon.weft.core.network.WeftHttp
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 真 HTTP 链路的回归：本地起一个 OpenAI 兼容服务，用**真实**的 [WeftHttp] 打过去。
 *
 * `OpenAiIntentParserTest` 用假 transport 验证的是"我们发了什么、怎么解释回来的"；
 * 这里验证的是它之外那一段——端点拼装、Bearer 头、请求体、超时、响应解析串起来真的能通。
 * 用户配的就是一个自填地址，这一段断了，界面上只会显示"AI 没接上"，没有人能看出断在哪。
 */
class OpenAiEndToEndTest {

    private class MockServer(private val response: String) : AutoCloseable {
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        var lastAuth: String? = null
        var lastBody: String? = null
        val baseUrl: String get() = "http://127.0.0.1:${server.address.port}/v1"

        init {
            server.createContext("/v1/chat/completions") { exchange ->
                lastAuth = exchange.requestHeaders.getFirst("Authorization")
                lastBody = exchange.requestBody.readBytes().decodeToString()
                val bytes = response.encodeToByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            server.start()
        }

        override fun close() = server.stop(0)
    }

    private val okBody =
        """{"choices":[{"message":{"content":"{\"keywords\":\"幼儿 动画\",\"maxDurationSec\":1200}"}}]}"""

    @Test
    fun `a self hosted compatible endpoint is enough to get an intent`(): Unit = runBlocking {
        MockServer(okBody).use { server ->
            val parser = OpenAiIntentParser(WeftHttp(), timeoutMs = 5_000) {
                AiConfig(
                    baseUrl = server.baseUrl,
                    model = "qwen2.5",
                    apiKey = "sk-local",
                    enabled = true,
                )
            }
            val intent = parser.parse("给四岁孩子看二十分钟以内的动画")
            assertEquals("幼儿 动画", intent?.keywords)
            assertEquals(1200, intent?.maxDurationSec)
            assertEquals("Bearer sk-local", server.lastAuth)
            assertTrue(server.lastBody!!.contains("\"model\":\"qwen2.5\""))
        }
    }

    @Test
    fun `a dead endpoint degrades to null instead of throwing`(): Unit = runBlocking {
        // 端口关掉之后再去连：这就是"用户填了个错地址"的真实形状，搜索必须照旧可用。
        val server = MockServer(okBody)
        val base = server.baseUrl
        server.close()
        val parser = OpenAiIntentParser(WeftHttp(), timeoutMs = 2_000) {
            AiConfig(baseUrl = base, model = "qwen2.5", apiKey = "sk-local", enabled = true)
        }
        assertNull(parser.parse("随便来点科幻"))
    }
}

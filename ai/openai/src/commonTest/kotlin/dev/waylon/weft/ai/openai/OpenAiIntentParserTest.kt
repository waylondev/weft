package dev.waylon.weft.ai.openai

import dev.waylon.weft.core.network.HttpTransport
import dev.waylon.weft.core.network.TransportRequest
import dev.waylon.weft.core.network.TransportResponse
import dev.waylon.weft.core.network.WeftHttp
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OpenAiIntentParserTest {

    private class FakeTransport(
        private val status: Int = 200,
        private val body: String = "",
        private val delayMs: Long = 0,
    ) : HttpTransport {
        var last: TransportRequest? = null

        override suspend fun execute(request: TransportRequest): TransportResponse {
            last = request
            if (delayMs > 0) delay(delayMs)
            return TransportResponse(status, body.encodeToByteArray())
        }
    }

    private fun config(base: String = "https://api.example.com/v1", enabled: Boolean = true) =
        AiConfig(baseUrl = base, model = "gpt-4o-mini", apiKey = "sk-test", enabled = enabled)

    private val okBody =
        """{"choices":[{"message":{"content":"{\"keywords\":\"幼儿 动画\",\"maxDurationSec\":1200}"}}]}"""

    @Test
    fun `posts to chat completions with bearer auth`(): Unit = runTest {
        val transport = FakeTransport(body = okBody)
        val parser = OpenAiIntentParser(WeftHttp(transport)) { config() }
        val intent = parser.parse("给四岁孩子看二十分钟以内的动画")
        assertEquals("幼儿 动画", intent?.keywords)
        assertEquals(1200, intent?.maxDurationSec)
        val request = requireNotNull(transport.last)
        assertEquals("POST", request.method)
        assertEquals("https://api.example.com/v1/chat/completions", request.url)
        assertEquals("Bearer sk-test", request.headers["Authorization"])
        assertTrue(request.body!!.decodeToString().contains("\"model\":\"gpt-4o-mini\""))
    }

    @Test
    fun `base url already pointing at the endpoint is not doubled`() {
        assertEquals(
            "https://x/v1/chat/completions",
            OpenAiIntentParser.endpoint("https://x/v1/chat/completions"),
        )
        // 尾部斜杠是用户最常见的输入
        assertEquals("https://x/v1/chat/completions", OpenAiIntentParser.endpoint("https://x/v1/"))
    }

    @Test
    fun `unusable config never sends a request`(): Unit = runTest {
        val transport = FakeTransport(body = okBody)
        val parser = OpenAiIntentParser(WeftHttp(transport)) { config(enabled = false) }
        assertTrue(!parser.available)
        assertNull(parser.parse("随便"))
        assertNull(transport.last)
    }

    @Test
    fun `http error degrades to null instead of throwing`(): Unit = runTest {
        val transport = FakeTransport(status = 401, body = """{"error":"bad key"}""")
        val parser = OpenAiIntentParser(WeftHttp(transport)) { config() }
        assertNull(parser.parse("动画"))
    }

    @Test
    fun `slow model is abandoned at the deadline`(): Unit = runTest {
        // 1.5 秒是产品红线：超时后必须立刻回到关键词搜索
        val transport = FakeTransport(body = okBody, delayMs = 5_000)
        val parser = OpenAiIntentParser(WeftHttp(transport), timeoutMs = 1_500) { config() }
        assertNull(parser.parse("动画"))
    }
}

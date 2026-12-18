package dev.waylon.weft.core.ai

import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.MediaItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 意图解析的容错边界。
 *
 * 这些用例全部来自"模型不会乖乖只输出 JSON"这一现实：围栏、废话前缀、字段给字符串、
 * 时长带单位。每一条防的都是"用户看到 AI 搜不出东西"这种无法归因的失败。
 */
class IntentPromptTest {

    private fun envelope(content: String): String =
        """{"choices":[{"message":{"role":"assistant","content":${quote(content)}}}]}"""

    private fun quote(raw: String): String = buildString {
        append('"')
        raw.forEach {
            when (it) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                else -> append(it)
            }
        }
        append('"')
    }

    @Test
    fun `plain json is parsed`() {
        val body = envelope(
            """{"keywords":"幼儿 动画 启蒙","maxDurationSec":1200,"minDurationSec":null,"section":"动画","reason":"按 20 分钟以内找动画"}""",
        )
        val intent = IntentPrompt.parseResponse(body)!!
        assertEquals("幼儿 动画 启蒙", intent.keywords)
        assertEquals(1200, intent.maxDurationSec)
        assertNull(intent.minDurationSec)
        assertEquals("动画", intent.section)
        assertEquals("按 20 分钟以内找动画", intent.reason)
    }

    @Test
    fun `markdown fence and chatter are tolerated`() {
        val body = envelope(
            "好的，我理解为：\n```json\n{\"keywords\":\"星空 纪录片\",\"maxDurationSec\":null}\n```\n需要我换个说法吗？",
        )
        val intent = IntentPrompt.parseResponse(body)!!
        assertEquals("星空 纪录片", intent.keywords)
        assertNull(intent.maxDurationSec)
    }

    @Test
    fun `duration as string or with unit is understood`() {
        assertEquals(1200, IntentPrompt.parseResponse(envelope("""{"keywords":"a","maxDurationSec":"1200"}"""))!!.maxDurationSec)
        assertEquals(1800, IntentPrompt.parseResponse(envelope("""{"keywords":"a","maxDurationSec":"30 分钟"}"""))!!.maxDurationSec)
        // 超出一天的上限视为模型胡写，不采信
        assertNull(IntentPrompt.parseResponse(envelope("""{"keywords":"a","maxDurationSec":999999}"""))!!.maxDurationSec)
    }

    @Test
    fun `null-ish strings are treated as absent`() {
        val intent = IntentPrompt.parseResponse(
            envelope("""{"keywords":"钢琴","section":"null","reason":"null"}"""),
        )!!
        assertNull(intent.section)
        assertNull(intent.reason)
    }

    @Test
    fun `refusals and broken bodies yield null`() {
        // 模型改成闲聊、内容不是 JSON
        assertNull(IntentPrompt.parseResponse(envelope("抱歉，我无法判断你想看什么。")))
        // 缺 keywords 等于没法搜
        assertNull(IntentPrompt.parseResponse(envelope("""{"maxDurationSec":600}""")))
        // 空关键词
        assertNull(IntentPrompt.parseResponse(envelope("""{"keywords":"   "}""")))
        // 响应本身不是合法 JSON（部分网关会回 HTML 错误页）
        assertNull(IntentPrompt.parseResponse("<html>502 Bad Gateway</html>"))
        // 结构缺 choices
        assertNull(IntentPrompt.parseResponse("""{"error":{"message":"invalid api key"}}"""))
    }

    @Test
    fun `request body carries model, system prompt and user text`() {
        val body = IntentPrompt.requestBody("gpt-4o-mini", "给四岁孩子看二十分钟以内的动画")
        assertTrue(body.contains("\"model\":\"gpt-4o-mini\""))
        assertTrue(body.contains("检索意图解析器"))
        assertTrue(body.contains("给四岁孩子看二十分钟以内的动画"))
    }
}

class IntentFilterTest {

    private fun item(durationSec: Int?, id: String = "x"): MediaItem = MediaItem(
        id = MediaId("bili", id),
        title = id,
        durationMs = durationSec?.times(1000L),
    )

    @Test
    fun `unknown duration is kept`() {
        val items = listOf(item(60, "a"), item(null, "b"), item(0, "c"))
        val out = IntentFilter.apply(items, SearchIntent(keywords = "动画", maxDurationSec = 120))
        assertEquals(listOf("a", "b", "c"), out.map { it.id.value })
    }

    @Test
    fun `too long items are dropped`() {
        val items = listOf(item(60, "a"), item(600, "b"))
        val out = IntentFilter.apply(items, SearchIntent(keywords = "动画", maxDurationSec = 120))
        assertEquals(listOf("a"), out.map { it.id.value })
    }

    @Test
    fun `empty result falls back to the full list`() {
        val items = listOf(item(600, "a"))
        val out = IntentFilter.apply(items, SearchIntent(keywords = "动画", maxDurationSec = 120))
        assertEquals(1, out.size, "AI 判断错一次不该让用户看到空屏")
    }

    @Test
    fun `no rule means untouched`() {
        val items = listOf(item(60, "a"), item(600, "b"))
        assertEquals(items, IntentFilter.apply(items, SearchIntent(keywords = "动画")))
        assertEquals(items, IntentFilter.apply(items, null))
    }

    @Test
    fun `describe renders human readable constraints`() {
        val label = IntentFilter.describe(
            SearchIntent(keywords = "x", maxDurationSec = 1200, section = "动画"),
        )
        assertEquals("20 分钟以内 · 动画", label)
        assertNull(IntentFilter.describe(SearchIntent(keywords = "x")))
    }
}

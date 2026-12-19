package dev.waylon.weft.core.ai

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 场景片单的提示词层。
 *
 * 这一层守的是"片单里没有编出来的东西"：模型只能交词，不能交片子。
 * 它要是硬塞一个 bvid 进来，解析层必须把它丢掉。
 */
class CuratorPromptTest {

    private fun response(content: String): String = JsonObject(
        mapOf(
            "choices" to JsonArray(
                listOf(
                    JsonObject(
                        mapOf("message" to JsonObject(mapOf("content" to JsonPrimitive(content)))),
                    ),
                ),
            ),
        ),
    ).toString()

    @Test
    fun `parses a plain array of intents`() {
        val body = response(
            """[
                {"keywords":"治愈系短片","maxDurationSec":600,"section":"生活","reason":"先放松一下"},
                {"keywords":"宇宙 纪录片","section":"纪录片","reason":"再往深处走"}
            ]""",
        )
        val intents = assertNotNull(CuratorPrompt.parseResponse(body))
        assertEquals(2, intents.size)
        assertEquals("治愈系短片", intents[0].keywords)
        assertEquals(600, intents[0].maxDurationSec)
        assertEquals("纪录片", intents[1].section)
        assertEquals("先放松一下", intents[0].reason)
    }

    @Test
    fun `invented bvid and title fields are dropped`() {
        val body = response(
            """[{"keywords":"番剧 推荐","bvid":"BV1xx411c7mD","title":"不存在的番","cover":"http://x/y.jpg"}]""",
        )
        val intents = assertNotNull(CuratorPrompt.parseResponse(body))
        // SearchIntent 里根本没有这些字段，能编的入口在类型上就不存在
        assertEquals("番剧 推荐", intents.single().keywords)
    }

    @Test
    fun `book-title decoration is stripped`() {
        assertEquals("地球脉动", CuratorPrompt.sanitizeKeywords("《地球脉动》"))
        assertEquals("宇宙", CuratorPrompt.sanitizeKeywords("“宇宙”"))
        assertEquals("纪录片", CuratorPrompt.sanitizeKeywords("纪录片。"))
        // 一条里塞多个词时只取第一段，否则整串进搜索框等于没搜
        assertEquals("猫", CuratorPrompt.sanitizeKeywords("猫；狗"))
    }

    @Test
    fun `duplicate keywords collapse and the list is capped`() {
        val body = response(
            (1..8).joinToString(",", "[", "]") { """{"keywords":"同一批"}""" },
        )
        val intents = assertNotNull(CuratorPrompt.parseResponse(body))
        assertEquals(1, intents.size, "同样的词搜两遍，片单会出现两行一样的内容")

        val many = response(
            (1..9).joinToString(",", "[", "]") { """{"keywords":"词$it"}""" },
        )
        assertEquals(CuratorPrompt.MAX_INTENTS, assertNotNull(CuratorPrompt.parseResponse(many)).size)
    }

    @Test
    fun `empty or unusable output returns null instead of an empty plan`() {
        assertNull(CuratorPrompt.parseResponse(response("[]")))
        assertNull(CuratorPrompt.parseResponse(response("""[{"keywords":"   "}]""")))
        assertNull(CuratorPrompt.parseResponse(response("我给你推荐几部吧")))
    }

    @Test
    fun `fenced json with prose around it still parses`() {
        val body = response("好的，这是片单：\n```json\n[{\"keywords\":\"睡前 长片\",\"minDurationSec\":3600}]\n```\n希望你喜欢")
        val intents = assertNotNull(CuratorPrompt.parseResponse(body))
        assertEquals("睡前 长片", intents.single().keywords)
        assertEquals(3600, intents.single().minDurationSec)
    }

    @Test
    fun `system prompt forbids producing videos`() {
        // 这条提示是唯一的防线来源，写成断言免得以后被"顺手简化"
        assertTrue(CuratorPrompt.SYSTEM.contains("严禁输出任何具体视频标题"))
        assertTrue(CuratorPrompt.SYSTEM.contains("BV 号"))
    }

    @Test
    fun `request body carries the scene and stays short`() {
        val body = CuratorPrompt.requestBody("gpt-x", "周末想找点轻松的")
        val messages = (kotlinx.serialization.json.Json.parseToJsonElement(body) as JsonObject)["messages"] as JsonArray
        assertEquals(2, messages.size)
        assertTrue(body.contains("周末想找点轻松的"))
    }
}

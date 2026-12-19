package dev.waylon.weft.core.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 播放中问答的提示词层。
 *
 * 这一层守的是**诚实**：模型不许编时间点，也不许在没有证据时硬答。
 * 任何一条退化，用户在电视上都会看到一个自信但错误的两行答案，而且无从分辨。
 */
class QaPromptTest {

    private fun response(content: String): String {
        val root = JsonObject(
            mapOf(
                "choices" to JsonArray(
                    listOf(
                        JsonObject(mapOf("message" to JsonObject(mapOf("content" to kotlinx.serialization.json.JsonPrimitive(content))))),
                    ),
                ),
            ),
        )
        return root.toString()
    }

    private fun line(atSec: Long, text: String) = TranscriptLine(startMs = atSec * 1000, text = text)

    private val transcript = listOf(
        line(10, "今天我们聊聊光合作用"),
        line(20, "植物把光能变成化学能"),
        line(30, "这一步发生在叶绿体里"),
        line(40, "所以叶子是绿色的"),
        line(50, "接下来看一个实验"),
    )

    @Test
    fun `window keeps only the neighbourhood of the question`() {
        val far = (0 until 50).map { line(600L + it * 5, "很远的内容 $it") }
        val window = QaPrompt.window(transcript + far, positionMs = 30_000)
        assertEquals(transcript, window, "只应包含 ±窗口内的行，远处的字幕不该进来")
    }

    @Test
    fun `window trims to the maximum line count and keeps the past`() {
        val many = (0 until 300).map { line(it * 1L, "第 $it 句") }
        val window = QaPrompt.window(many, positionMs = 200_000, beforeMs = 400_000, afterMs = 400_000)
        assertTrue(window.size <= QaPrompt.MAX_LINES, "窗口不能超过 ${QaPrompt.MAX_LINES} 行")
        // 用户问"刚才"远多于问"接下来"，所以截断时优先保过去
        assertTrue(window.count { it.startMs <= 200_000 } >= window.size * 4 / 5)
    }

    @Test
    fun `cue index is converted to the real timeline, never taken from the model`() {
        val draft = QaDraft(text = "这一步在叶绿体里完成。", cueIndex = 2, confidence = 0.9)
        val answer = assertNotNull(QaPrompt.resolve(draft, transcript))
        assertEquals(30_000, answer.seekToMs, "跳转时间必须来自第 3 行字幕的真实开始时间")
        assertEquals("这一步在叶绿体里完成。", answer.text)
    }

    @Test
    fun `out of range cue keeps the answer but refuses to seek`() {
        val draft = QaDraft(text = "大概在中间吧。", cueIndex = 99, confidence = 0.8)
        val answer = assertNotNull(QaPrompt.resolve(draft, transcript))
        assertNull(answer.seekToMs, "模型给的行号越界，宁可不跳也不猜一个位置")
    }

    @Test
    fun `low confidence answer is dropped entirely`() {
        val draft = QaDraft(text = "好像是在讲某种能量。", cueIndex = 1, confidence = 0.1)
        assertNull(QaPrompt.resolve(draft, transcript))
    }

    @Test
    fun `null answer means the model admitted it does not know`() {
        val body = response("""{"answer": null, "cue": null, "confidence": 0.1}""")
        assertNull(QaPrompt.parseResponse(body))
    }

    @Test
    fun `markdown fence and trailing prose are tolerated`() {
        val body = response("好的：\n```json\n{\"answer\": \"叶子是绿的因为叶绿素\", \"cue\": 3, \"confidence\": 0.7}\n```")
        val draft = assertNotNull(QaPrompt.parseResponse(body))
        assertEquals(3, draft.cueIndex)
        assertEquals(0.7, draft.confidence)
    }

    @Test
    fun `request body carries numbered lines and no absolute timestamps`() {
        val context = QaContext(title = "光合作用是什么", positionMs = 30_000, transcript = transcript)
        val body = QaPrompt.requestBody("gpt-x", context, transcript, "这段在讲什么")
        val parsed = Json.parseToJsonElement(body) as JsonObject
        val messages = parsed["messages"] as JsonArray
        val user = ((messages[1] as JsonObject)["content"]!!.jsonPrimitive).content
        assertTrue(user.contains("2|这一步发生在叶绿体里"), "字幕要带行号喂进去，模型才可能指认依据")
        assertTrue(user.contains("当前播放位置：0:30"))
        // 关键：不能把秒级时间戳交给模型，否则它会照抄一个再改一点
        assertTrue(!user.contains("30000"), "正文里不该出现毫秒数")
    }

    @Test
    fun `three presets exist and none of them needs outside knowledge`() {
        assertEquals(3, QaPrompt.PRESETS.size)
        QaPrompt.PRESETS.forEach {
            assertTrue(it.question.contains("字幕"), "预置问题必须能被字幕回答：${it.key}")
            assertTrue(it.label.length <= 8, "电视按钮上的字要短")
        }
    }
}

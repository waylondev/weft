package dev.waylon.weft.provider.bilibili

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BiliSubtitleParserTest {

    @Test
    fun parsesCuesWithMillis() {
        val raw = """
            {"font_size":0.4,"body":[
              {"from":0.03,"to":3.52,"content":"第一句"},
              {"from":3.6,"to":6.0,"content":"第二句"}
            ]}
        """.trimIndent()

        val cues = BiliSubtitleParser.parse(raw)

        assertEquals(2, cues.size)
        assertEquals(30L, cues[0].startMs)
        assertEquals(3_520L, cues[0].endMs)
        assertEquals("第一句", cues[0].text)
        assertEquals(3_600L, cues[1].startMs)
    }

    @Test
    fun sortsAndDropsBadRanges() {
        val raw = """
            {"body":[
              {"from":5.0,"to":7.0,"content":"后"},
              {"from":1.0,"to":1.0,"content":"零长度"},
              {"from":2.0,"to":4.0,"content":"前"},
              {"from":-1.0,"to":1.0,"content":"负时间"}
            ]}
        """.trimIndent()

        val cues = BiliSubtitleParser.parse(raw)

        assertEquals(listOf("前", "后"), cues.map { it.text })
    }

    @Test
    fun toleratesGarbage() {
        assertTrue(BiliSubtitleParser.parse("").isEmpty())
        assertTrue(BiliSubtitleParser.parse("{}").isEmpty())
        assertTrue(BiliSubtitleParser.parse("""{"body":"不是数组"}""").isEmpty())
        assertTrue(BiliSubtitleParser.parse("not json").isEmpty())
    }

    @Test
    fun cueAtFindsCurrentLineAndGapsReturnNull() {
        val doc = dev.waylon.weft.core.model.SubtitleDocument(
            language = "zh",
            label = "中文",
            cues = listOf(
                dev.waylon.weft.core.model.SubtitleCue(0, 1_000, "a"),
                dev.waylon.weft.core.model.SubtitleCue(2_000, 3_000, "b"),
            ),
        )

        assertEquals("a", doc.cueAt(500)?.text)
        assertEquals("b", doc.cueAt(2_500)?.text)
        assertEquals(null, doc.cueAt(1_500)) // 空隙
        assertEquals(null, doc.cueAt(9_999))
    }
}

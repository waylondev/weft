package dev.waylon.weft.provider.bilibili

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BiliDanmakuParserTest {

    private fun d(progress: String, mode: String, text: String, color: String = "16777215") =
        """<d p="$progress,$mode,25,$color,1797480337,0,4f713bb5,2268188483523158272,10">$text</d>"""

    @Test
    fun parsesProgressModeAndColor() {
        val xml = """<?xml version="1.0" encoding="UTF-8"?><i>${d("5.58100", "1", "第一条")}${d("12.5", "5", "顶部")}</i>"""

        val items = BiliDanmakuParser.parse(xml)

        assertEquals(2, items.size)
        assertEquals(5_581L, items[0].progressMs)
        assertEquals(1, items[0].mode)
        // 默认白
        assertEquals(0xFFFFFFFF.toInt(), items[0].colorArgb)
        assertEquals(12_500L, items[1].progressMs)
        assertEquals(5, items[1].mode)
    }

    @Test
    fun sortsByProgressNotBySourceOrder() {
        // list.so 的顺序接近发送时间，播放要按出现时间
        val xml = "<i>${d("30.0", "1", "后")}${d("1.0", "1", "前")}</i>"
        assertEquals(listOf("前", "后"), BiliDanmakuParser.parse(xml).map { it.text })
    }

    @Test
    fun unescapesXmlEntities() {
        val xml = "<i>${d("1.0", "1", "a &amp; b &lt;c&gt;")}</i>"
        assertEquals("a & b <c>", BiliDanmakuParser.parse(xml).single().text)
    }

    @Test
    fun dropsAdvancedAndCodeDanmaku() {
        // 7/8/9 是高级与代码弹幕，需要执行脚本，TV 端不该执行上游代码
        val xml = "<i>${d("1.0", "7", "高级")}${d("2.0", "8", "代码")}${d("3.0", "1", "普通")}</i>"
        assertEquals(listOf("普通"), BiliDanmakuParser.parse(xml).map { it.text })
    }

    @Test
    fun appliesColorAndClampsFontSize() {
        // B 站的颜色是十进制 RGB（不带 alpha）：16711680 = 0xFF0000 红，255 = 0x0000FF 蓝
        val red = "<i>${d("1.0", "1", "红", color = "16711680")}</i>"
        assertEquals(0xFFFF0000.toInt(), BiliDanmakuParser.parse(red).single().colorArgb)

        val blue = "<i>${d("1.0", "1", "蓝", color = "255")}</i>"
        assertEquals(0xFF0000FF.toInt(), BiliDanmakuParser.parse(blue).single().colorArgb)

        val tiny = """<d p="1.0,1,3,16777215,0,0,h,1,10">小</d>"""
        // 字号越界回落到 25，而不是按 3sp 画成看不见的一行
        assertEquals(25, BiliDanmakuParser.parse("<i>$tiny</i>").single().fontSizeSp)
    }

    @Test
    fun skipsMalformedEntriesWithoutLosingGoodOnes() {
        val xml = """
            <i>
              <d>没有属性</d>
              <d p="notanumber,1,25,16777215,0,0,h,1,10">坏时间</d>
              <d p="1.0,1,25,16777215,0,0,h,1,10"></d>
              ${d("2.0", "1", "好的一条")}
            </i>
        """.trimIndent()

        assertEquals(listOf("好的一条"), BiliDanmakuParser.parse(xml).map { it.text })
    }

    @Test
    fun emptyOrGarbageInputYieldsEmptyList() {
        assertTrue(BiliDanmakuParser.parse("").isEmpty())
        assertTrue(BiliDanmakuParser.parse("<i><text>本视频弹幕功能已被关闭</text></i>").isEmpty())
        assertTrue(BiliDanmakuParser.parse("not xml at all").isEmpty())
    }
}

package dev.waylon.weft.ui.tv

import org.junit.Assert.assertEquals
import org.junit.Test

class SanitizeDisplayTextTest {

    @Test
    fun removesPrivateUseEmojiMathScriptAndCjkExtB() {
        // U+E000 私有区（站点自定义表情）、😀 U+1F600、花体 A U+1D49C、CJK 扩展 B U+20000
        val input = "标题\uE000😀\uD835\uDC9C\uD840\uDC00正文"
        assertEquals("标题正文", input.sanitizeDisplayText())
    }

    @Test
    fun keepsCommonChinesePunctuationAndKaomoji() {
        val input = "【4K】三体·黑暗森林 ⊂(･ω･)⊃♡★"
        assertEquals(input, input.sanitizeDisplayText())
    }

    @Test
    fun collapsesRepeatedHorizontalSpacesAndTrims() {
        assertEquals("a b c", "  a    b\t c  ".sanitizeDisplayText())
    }

    @Test
    fun keepsNewline() {
        assertEquals("第一行\n第二行", "第一行\n第二行".sanitizeDisplayText())
    }

    @Test
    fun blankWhenOnlyRemovableCharacters() {
        // 整段都是 emoji 时清洗为空；调用方负责回退到原文，避免标题空白。
        assertEquals("", "😀😁".sanitizeDisplayText())
    }

    @Test
    fun stripsVariationSelectorAndZeroWidthJoiner() {
        // ❤️ = U+2764 + U+FE0F；👨‍👩‍👧 含 ZWJ。基础符号保留与否由规则决定，
        // 这里只断言不可见的 VS/ZWJ 被移除，不残留孤立组合符。
        val out = "a❤️b".sanitizeDisplayText()
        assertEquals("a❤b", out)
        // ZWJ 是零宽连接符，删除后相邻字符直接拼接，不补空格。
        assertEquals("ab", "a\u200Db".sanitizeDisplayText())
    }
}

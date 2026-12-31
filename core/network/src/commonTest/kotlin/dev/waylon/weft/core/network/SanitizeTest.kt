package dev.waylon.weft.core.network

import kotlin.test.Test
import kotlin.test.assertEquals

class SanitizeTest {

    @Test
    fun stripsUserinfoAndQueryValuesButKeepsHostPathAndParamNames() {
        val raw = "https://u:p@host.com/path?token=abc&pn=1"
        assertEquals("https://host.com/path?token=***&pn=***", Sanitize.url(raw))
    }

    @Test
    fun dropsFragmentWhichMayCarryTokens() {
        assertEquals("https://host.com/path", Sanitize.url("https://host.com/path#access_token=secret"))
    }

    @Test
    fun keepsUrlWithoutQuery() {
        assertEquals("https://host.com/path", Sanitize.url("https://host.com/path"))
    }

    @Test
    fun textReplacesEveryUrlAndKeepsSurroundingText() {
        val input = "请求失败 https://h.com/a?x=1 后重试，另一个 http://b.cn/y?k=2"
        val expected = "请求失败 https://h.com/a?x=*** 后重试，另一个 http://b.cn/y?k=***"
        assertEquals(expected, Sanitize.text(input))
    }

    @Test
    fun textWithoutUrlIsUnchanged() {
        val input = "普通错误：连接超时"
        assertEquals(input, Sanitize.text(input))
    }
}

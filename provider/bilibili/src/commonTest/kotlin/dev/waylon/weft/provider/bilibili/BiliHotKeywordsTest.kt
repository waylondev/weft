package dev.waylon.weft.provider.bilibili

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BiliHotKeywordsTest {

    @Test
    fun parsesKeywordsInSourceOrderAndDedupes() {
        val body = """
            {"code":0,"message":"0","data":{"trending":{"title":"热搜","list":[
              {"keyword":"三体"},
              {"keyword":" 流浪地球 "},
              {"keyword":"三体"},
              {"keyword":""}
            ]}}}
        """.trimIndent()

        assertEquals(listOf("三体", "流浪地球"), parseBiliHotKeywords(body))
    }

    @Test
    fun nonZeroCodeYieldsEmpty() {
        // 未签名时 B 站返回 -412，页面不能因此崩掉，只能少一块
        assertTrue(parseBiliHotKeywords("""{"code":-412,"message":"请求被拦截"}""").isEmpty())
    }

    @Test
    fun malformedBodyYieldsEmpty() {
        assertTrue(parseBiliHotKeywords("<html>412 Precondition Failed</html>").isEmpty())
        assertTrue(parseBiliHotKeywords("""{"code":0,"data":{}}""").isEmpty())
        assertTrue(parseBiliHotKeywords("""{"code":0,"data":{"trending":{"list":"bad"}}}""").isEmpty())
    }

    @Test
    fun nonStringKeywordIsSkippedNotCrashing() {
        val body = """{"code":0,"data":{"trending":{"list":[{"keyword":123},{"keyword":"正常"}]}}}"""
        assertEquals(listOf("正常"), parseBiliHotKeywords(body))
    }
}

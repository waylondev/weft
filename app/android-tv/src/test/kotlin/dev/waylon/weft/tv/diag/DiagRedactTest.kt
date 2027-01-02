package dev.waylon.weft.tv.diag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 诊断脱敏回归：导出包 / 8388 页面不得带出登录凭证，但视频 id、普通分页参数与焦点日志必须保留。
 */
class DiagRedactTest {

    @Test
    fun `strips sensitive query params while keeping business ids and paging`() {
        val raw = "GET https://api.bilibili.com/x/web?bvid=BV1U5UQzeEQM&sessdata=abc123secret&page=1"
        val out = DiagRedact.redact(raw)

        assertTrue("bvid 要保留", out.contains("bvid=BV1U5UQzeEQM"))
        assertTrue("page 要保留", out.contains("page=1"))
        assertTrue("sessdata 要打码", out.contains("sessdata=***"))
        assertFalse("凭证值不得出现", out.contains("abc123secret"))
    }

    @Test
    fun `strips url userinfo`() {
        val out = DiagRedact.redact("https://user:topsecret@cdn.example.com/v/1.m3u8")
        assertTrue(out.contains("https://***@cdn.example.com"))
        assertFalse(out.contains("topsecret"))
    }

    @Test
    fun `strips authorization bearer token`() {
        val out = DiagRedact.redact("请求头 Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.payload.sig 失败")
        assertTrue(out.contains("Authorization: ***"))
        assertFalse(out.contains("eyJhbGciOiJIUzI1NiJ9"))
    }

    @Test
    fun `strips cookie header including multiple pairs`() {
        val out = DiagRedact.redact("Cookie: SESSDATA=zzz; bili_jct=yyy; DedeUserID=123")
        assertFalse(out.contains("zzz"))
        assertFalse(out.contains("yyy"))
        assertTrue(out.contains("Cookie: ***"))
    }

    @Test
    fun `strips bare credential kv without query prefix`() {
        val out = DiagRedact.redact("登录返回 sessdata=bareSecret99 且 token=bareToken88")
        assertFalse(out.contains("bareSecret99"))
        assertFalse(out.contains("bareToken88"))
        assertTrue(out.contains("sessdata=***"))
        assertTrue(out.contains("token=***"))
    }

    @Test
    fun `does not mask focus diagnostic key that carries a video id`() {
        // 焦点恢复日志的 key= 是排查“焦点丢在哪张卡”的核心信息，且不在 URL query 中，必须原样保留。
        val raw = "restore request key=bili:BV1U5UQzeEQM index=3 signal=7"
        assertEquals(raw, DiagRedact.redact(raw))
    }

    @Test
    fun `ordinary chinese log is unchanged`() {
        val raw = "起播 #1 · 贵州弃婴的故事 · 首帧 820ms"
        assertEquals(raw, DiagRedact.redact(raw))
    }

    @Test
    fun `redaction is idempotent`() {
        val once = DiagRedact.redact("https://h?token=abc&bvid=BV1")
        assertEquals(once, DiagRedact.redact(once))
    }

    @Test
    fun `masks credentials inside a full crash stack trace`() {
        // CrashCatcher 落盘的是完整堆栈，异常 message 常带含 token 的 URL；堆栈帧必须保留以便排查。
        val stack = """
            java.io.IOException: GET https://api.example.com/x?bvid=BV1x&sessdata=secretXYZ&page=1 failed
                at dev.waylon.weft.core.network.HttpTransport.get(HttpTransport.kt:42)
                at dev.waylon.weft.provider.bili.BiliApi.view(BiliApi.kt:88)
        """.trimIndent()
        val out = DiagRedact.redact(stack)

        assertFalse("凭证值不得落盘", out.contains("secretXYZ"))
        assertTrue("query 凭证要打码", out.contains("sessdata=***"))
        assertTrue("普通参数保留", out.contains("bvid=BV1x") && out.contains("page=1"))
        assertTrue("异常类型与堆栈帧保留", out.contains("java.io.IOException") && out.contains("HttpTransport.kt:42"))
    }
}

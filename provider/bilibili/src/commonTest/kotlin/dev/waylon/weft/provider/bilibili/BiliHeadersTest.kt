package dev.waylon.weft.provider.bilibili

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 请求头里有一个真机上踩过的坑，用测试钉住。
 *
 * `Referer: https://www.bilibili.com/`（站点根）会让 `ranking/v2` 稳定返回 `-352`，
 * 四张榜单同时空掉；换成任何一个具体页面就正常。谁都可能顺手把 Referer 改回根路径，
 * 所以这条断言必须存在。
 */
class BiliHeadersTest {

    @Test
    fun `referer is a concrete page, never the site root`() {
        val referer = BiliApi.HEADERS.getValue("Referer")
        assertFalse(
            referer.endsWith("bilibili.com/"),
            "根 Referer 会触发 -352 风控：$referer",
        )
        assertTrue(
            referer.length > "https://www.bilibili.com".length,
            "Referer 必须带页面路径：$referer",
        )
    }

    @Test
    fun `user agent looks like a browser`() {
        val ua = BiliApi.HEADERS.getValue("User-Agent")
        assertTrue(ua.startsWith("Mozilla/5.0"), "B 站按 UA 判定客户端：$ua")
        assertFalse(ua.contains("Weft"), "别把自己的 UA 送进去")
    }

    @Test
    fun `safe referer constant matches the header`() {
        assertEquals(BiliApi.RANK_SAFE_REFERER, BiliApi.HEADERS.getValue("Referer"))
    }
}

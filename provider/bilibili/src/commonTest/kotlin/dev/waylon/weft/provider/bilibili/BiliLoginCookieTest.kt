package dev.waylon.weft.provider.bilibili

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 登录凭证三种载体的解析。都是纯函数，不需要网络也不需要真机。
 * 这里失败的每一条，真机上就是「手机确认了、电视说没拿到凭证」。
 */
class BiliLoginCookieTest {

    @Test
    fun `crossDomain url 解析出三个字段`() {
        val cookie = BiliLoginCookie.fromCrossDomain(
            "https://passport.biligame.com/crossDomain?DedeUserID=9527&DedeUserID__ckMd5=aa" +
                "&SESSDATA=ss%3Ddd%2C1700000000%2Cxyz%2A11&bili_jct=jj&gourl=https%3A%2F%2Fwww.bilibili.com",
        )
        assertEquals("SESSDATA=ss=dd,1700000000,xyz*11; bili_jct=jj; DedeUserID=9527", cookie)
    }

    @Test
    fun `crossDomain 为空或缺 SESSDATA 时返回 null`() {
        assertNull(BiliLoginCookie.fromCrossDomain(null))
        assertNull(BiliLoginCookie.fromCrossDomain(""))
        assertNull(BiliLoginCookie.fromCrossDomain("https://passport.biligame.com/crossDomain"))
        assertNull(BiliLoginCookie.fromCrossDomain("https://passport.biligame.com/crossDomain?DedeUserID=1"))
    }

    @Test
    fun `Set-Cookie 头里捞 SESSDATA 并忽略 Expires 里的逗号`() {
        val raw = "SESSDATA=ss%3Ddd%2C1700000000%2Cabc%2A11; Path=/; Domain=.bilibili.com; " +
            "Expires=Wed, 21 Oct 2026 07:28:00 GMT; HttpOnly, " +
            "bili_jct=jj; Path=/, DedeUserID=9527; Path=/"
        assertEquals(
            "SESSDATA=ss=dd,1700000000,abc*11; bili_jct=jj; DedeUserID=9527",
            BiliLoginCookie.fromSetCookie(raw),
        )
    }

    @Test
    fun `Set-Cookie 只有无关 cookie 时返回 null`() {
        assertNull(BiliLoginCookie.fromSetCookie("buvid3=xxx; Path=/"))
        assertNull(BiliLoginCookie.fromSetCookie(null))
    }

    @Test
    fun `oauth cookie_info 列表拼 Cookie 头`() {
        val cookie = BiliLoginCookie.fromCookieList(
            listOf("SESSDATA" to "s", "bili_jct" to "j", "DedeUserID" to "9", "sid" to "ignore"),
        )
        assertEquals("SESSDATA=s; bili_jct=j; DedeUserID=9", cookie)
    }

    @Test
    fun `percentDecode 保留非法转义`() {
        assertEquals("a%zzb", BiliLoginCookie.percentDecode("a%zzb"))
        assertEquals("100%", BiliLoginCookie.percentDecode("100%"))
    }
}

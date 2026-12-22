package dev.waylon.weft.provider.bilibili

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 搜索被"软拦"时的响应长这样：code=0，但 data 里只有一张 v_voucher 校验凭证。
 *
 * 这种响应如果不单独识别，会被当成"这组词真的没搜到"，用户看到
 * "这几个词太偏了"，其实过几分钟再来就有。这两句说法差得很远。
 */
class BiliSoftBlockTest {

    @Test
    fun `voucher only body is a soft block`() {
        val body = """{"code":0,"message":"OK","ttl":1,"data":{"v_voucher":"voucher_a5118b7a"}}"""
        assertTrue(softBlockedBody(body))
    }

    @Test
    fun `a normal search body is not a soft block`() {
        val body = """{"code":0,"message":"OK","ttl":1,"data":{"seid":"1","numResults":1000,"result":[{"bvid":"BV1xx"}]}}"""
        assertFalse(softBlockedBody(body))
    }

    @Test
    fun `a genuinely empty result is not a soft block`() {
        val body = """{"code":0,"message":"OK","ttl":1,"data":{"seid":"1","numResults":0,"result":[]}}"""
        assertFalse(softBlockedBody(body))
    }
}

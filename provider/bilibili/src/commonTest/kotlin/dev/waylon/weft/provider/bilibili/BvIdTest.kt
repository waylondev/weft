package dev.waylon.weft.provider.bilibili

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * bvid ↔ aid 的往返测试。
 *
 * 选这三组是因为它们的 aid 是公开可查的（av170001 是最早的视频之一），
 * 能证明字母表与异或常量都抄对了；只做自洽往返的话，表整个错位也能"通过"。
 */
class BvIdTest {

    @Test
    fun `known pairs decode to the documented aid`() {
        assertEquals(170_001L, BvId.toAid("BV17x411w7KC"))
        assertEquals(2L, BvId.toAid("BV1xx411c7mD"))
    }

    @Test
    fun `round trip is stable`() {
        for (aid in listOf(1L, 2L, 170_001L, 117_795_601_843_379L)) {
            val bvid = BvId.toBvid(aid)
            assertEquals(aid, BvId.toAid(bvid), "aid=$aid -> $bvid 回转不一致")
        }
    }

    @Test
    fun `rejects malformed input instead of guessing`() {
        assertNull(BvId.toAid(""))
        assertNull(BvId.toAid("BV1XQmmzf"))        // 长度不足
        assertNull(BvId.toAid("AV1XQmmzfEhr"))     // 前缀不对
        assertNull(BvId.toAid("BV1XQmmzfEh0"))     // 含字母表外字符
    }
}

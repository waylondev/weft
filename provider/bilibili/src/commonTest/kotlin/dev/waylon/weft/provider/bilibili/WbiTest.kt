package dev.waylon.weft.provider.bilibili

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WbiTest {

    @Test
    fun md5MatchesRfcVectors() {
        assertEquals("d41d8cd98f00b204e9800998ecf8427e", Md5.hex(""))
        assertEquals("900150983cd24fb0d6963f7d28e17f72", Md5.hex("abc"))
        assertEquals("7a9c5011a3e5163f13b102cb1c4e1aa6", Md5.hex("bilibili wbi"))
        // 跨块输入（> 64 字节，含补位与长度位）也要对
        assertEquals("30a83621ce5422fbdfdd539777458c78", Md5.hex("x".repeat(200)))
    }

    @Test
    fun mixinKeyUsesTabPermutation() {
        val raw = "7cd084941338484aae1ad9425b84077c4932caff0ff746eab6f01bf08b70ac45"
        val key = Wbi.mixinKey(raw)
        assertEquals(32, key.length)
        assertEquals('e', key[0]) // MIXIN_TAB[0] == 46 -> raw[46] == 'e'
    }

    @Test
    fun signIsStableAndSorted() {
        val mixin = Wbi.mixinKey(Wbi.rawKey("a/7cd084941338484aae1ad9425b84077c.png", "b/4932caff0ff746eab6f01bf08b70ac45.png"))
        val one = Wbi.sign(mapOf("keyword" to "猫", "page" to "1"), mixin, 1_700_000_000)
        val two = Wbi.sign(mapOf("page" to "1", "keyword" to "猫"), mixin, 1_700_000_000)
        assertEquals(one, two)
        assertTrue(one.startsWith("keyword=%E7%8C%AB&page=1&w_rid="))
        assertTrue(one.endsWith("&wts=1700000000"))
    }

    @Test
    fun encodeDropsReservedPunctuation() {
        assertEquals("%21%27%28%29%2A", Wbi.encode("!'()*"))
        assertEquals("a-b_c.d~e", Wbi.encode("a-b_c.d~e"))
    }
}

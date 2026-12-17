package dev.waylon.weft.provider.bilibili

/**
 * bvid ↔ aid 的编解码。
 *
 * 为什么要自己算：bvid 是给 URL 用的短码，而评论、点赞这类接口只认数字 aid。
 * 找 aid 的正路 `x/web-interface/view?bvid=` 在免登录、无指纹时稳定返回 412 风控页，
 * 换成 WBI 签名版又要求先拿 nav 的 img_key——为了一个数字绕三次请求很容易整条链被风控打掉。
 *
 * 这个映射是公开且稳定的算法：bvid 去掉 `BV1` 前缀后，按 [ALPHABET] 做 base58 解码，
 * 再与固定常量异或。解码在本地完成，零请求、零风控。
 */
internal object BvId {

    /**
     * 字符表不是标准 base58：B 站打乱了字母顺序，且第一位允许 `F`。
     * 表错一位就会算出一个"看起来正常但完全错误"的 aid，所以这里逐字照抄并以测试固定。
     */
    private const val ALPHABET = "FcwAPNKTMug3GV5Lj7EJnHpWsx4tb8haYeviqBz6rkCy12mUSDQX9RdoZf"

    private const val XOR_CODE = 23442827791579L
    private const val MAX_AID = 1L shl 51

    /** 解码失败（不是合法 bvid）返回 null，由调用方决定降级方案。 */
    fun toAid(bvid: String): Long? {
        if (bvid.length != 12 || !bvid.startsWith("BV1")) return null
        val chars = bvid.toCharArray()
        // 3↔9、4↔7 是对称换位，编码解码同一步
        chars[3] = chars[9].also { chars[9] = chars[3] }
        chars[4] = chars[7].also { chars[7] = chars[4] }

        var value = 0L
        for (index in 3 until chars.size) {
            val digit = ALPHABET.indexOf(chars[index])
            if (digit < 0) return null
            value = value * 58 + digit
            // 51 位以内足够容纳所有 aid，越界说明字符表或输入不对
            if (value >= MAX_AID) value = value and (MAX_AID - 1)
        }
        return (value xor XOR_CODE).takeIf { it > 0 }
    }

    /** 仅供测试与调试时核对：aid → bvid。 */
    fun toBvid(aid: Long): String {
        if (aid <= 0) return ""
        var value = (aid xor XOR_CODE) or (1L shl 51)
        val chars = CharArray(12)
        for (index in 11 downTo 0) {
            chars[index] = ALPHABET[(value % 58).toInt()]
            value /= 58
        }
        chars[0] = 'B'
        chars[1] = 'V'
        chars[2] = '1'
        chars[3] = chars[9].also { chars[9] = chars[3] }
        chars[4] = chars[7].also { chars[7] = chars[4] }
        return String(chars)
    }
}

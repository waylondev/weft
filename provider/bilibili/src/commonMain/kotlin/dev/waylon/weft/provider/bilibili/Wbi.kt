package dev.waylon.weft.provider.bilibili

/**
 * B 站 WBI 签名。
 *
 * 2023 年起 `search/type`、`space/arc` 这类接口要求 `w_rid` + `wts`：
 * 密钥来自 `nav` 接口返回的 img/sub 两张图的文件名，拼接后按固定表打乱取前 32 位，
 * 再把请求参数按字典序拼成 query，`MD5(query + mixinKey)` 即签名。
 * 密钥会随用户变化、也会轮换，所以这里带过期缓存，失败一次就当密钥失效重取。
 */
internal object Wbi {

    private val MIXIN_TAB = intArrayOf(
        46, 47, 18, 2, 53, 8, 23, 32, 15, 50, 10, 31, 58, 3, 45, 35,
        27, 43, 5, 49, 33, 9, 42, 19, 29, 28, 14, 39, 12, 38, 41, 13,
        37, 48, 7, 16, 24, 55, 40, 61, 26, 17, 0, 1, 60, 51, 30, 4,
        22, 25, 54, 21, 56, 59, 6, 63, 57, 62, 11, 36, 20, 34, 44, 52,
    )

    /** img/sub 文件名去掉扩展名，拼出 64 位原始密钥。 */
    fun rawKey(imgUrl: String, subUrl: String): String {
        val img = imgUrl.substringAfterLast('/').substringBefore('.')
        val sub = subUrl.substringAfterLast('/').substringBefore('.')
        return img + sub
    }

    fun mixinKey(rawKey: String): String {
        val builder = StringBuilder(32)
        for (index in MIXIN_TAB) {
            if (index < rawKey.length) builder.append(rawKey[index])
        }
        return builder.toString().take(32)
    }

    /**
     * 返回带 `wts` 与 `w_rid` 的完整 query（不含 `?`）。
     * 入参值必须是「已解码」的原文，这里统一做一次 RFC3986 编码。
     */
    fun sign(params: Map<String, String>, mixinKey: String, timestampSec: Long): String {
        val sorted = params.toSortedMap()
        val query = sorted.entries.joinToString("&") { (k, v) ->
            "${encode(k)}=${encode(v)}"
        }
        val rid = Md5.hex(query + mixinKey)
        return "$query&w_rid=$rid&wts=$timestampSec"
    }

    /** B 站要求剔除 `!'()*` 后再编码，否则签名对不上。 */
    fun encode(value: String): String {
        val builder = StringBuilder()
        for (byte in value.encodeToByteArray()) {
            val ch = byte.toInt() and 0xFF
            val c = ch.toChar()
            if (c.isLetterOrDigit() && ch < 128 || c == '-' || c == '_' || c == '.' || c == '~') {
                builder.append(c)
            } else {
                builder.append('%').append(HEX_UPPER[ch ushr 4]).append(HEX_UPPER[ch and 0x0F])
            }
        }
        return builder.toString()
    }

    private val HEX_UPPER = "0123456789ABCDEF".toCharArray()
}

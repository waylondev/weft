package dev.waylon.weft.provider.bilibili

import dev.waylon.weft.core.model.DanmakuComment

/**
 * 解析弹幕分段接口 `x/v2/dm/web/seg.so` 的二进制响应。
 *
 * 为什么不用老的 XML 接口：`list.so` 对长视频会截断（实测 1200–1500 条就没了），
 * 一部两小时的片子在电视上只剩开头几分钟有弹幕。分段接口每 6 分钟一段，能拉全。
 *
 * 响应是 protobuf（`DmSegMobileReply`），这里手写一个只认三种 wire type 的读取器：
 * - varint（0）——数字
 * - length-delimited（2）——字符串与嵌套消息
 * 其余类型（fixed32/64）在弹幕结构里不出现，遇到直接判定为上游变更。
 *
 * 只取四个字段：progress(2, 毫秒) / mode(3) / fontsize(4) / color(5, 24 位 RGB) / content(7)。
 */
internal object DmSegParser {

    private const val MAX_ITEMS = 4_000

    fun parse(bytes: ByteArray): List<DanmakuComment> {
        if (bytes.isEmpty()) return emptyList()
        val result = ArrayList<DanmakuComment>(256)
        val reader = Reader(bytes)
        while (reader.hasMore() && result.size < MAX_ITEMS) {
            val tag = reader.varint() ?: break
            when ((tag ushr 3).toInt()) {
                // elems：每次是一个完整的 DanmakuElem
                 1 -> {
                    val elemBytes = reader.take() ?: break
                    parseElem(elemBytes)?.let { result += it }
                }
                else -> if (!reader.skip(tag)) break
            }
        }
        result.sortBy { it.progressMs }
        return result
    }

    private fun parseElem(slice: ByteArray): DanmakuComment? {
        var progressMs = -1L
        var mode = 1
        var fontSize = 25
        var color = 0xFFFFFF
        var content: String? = null
        val reader = Reader(slice)
        while (reader.hasMore()) {
            val tag = reader.varint() ?: break
            when ((tag ushr 3).toInt()) {
                1 -> reader.varint()                                  // id，用不到
                2 -> progressMs = reader.varint() ?: progressMs       // progress（毫秒）
                3 -> mode = reader.varint()?.toInt() ?: mode
                4 -> fontSize = reader.varint()?.toInt() ?: fontSize
                5 -> color = reader.varint()?.toInt() ?: color
                6 -> reader.skip(tag)                                 // midHash
                7 -> content = reader.string() ?: content
                else -> if (!reader.skip(tag)) break
            }
        }
        val text = content?.trim().orEmpty()
        if (progressMs < 0 || text.isEmpty()) return null
        // 7/8/9 是高级弹幕与代码弹幕，需要执行脚本；电视端不执行上游给的代码
        if (mode != 1 && mode != 4 && mode != 5) return null
        return DanmakuComment(
            progressMs = progressMs,
            text = text.take(100),
            mode = mode,
            colorArgb = (0xFF000000.toInt()) or (color and 0xFFFFFF),
            fontSizeSp = fontSize.coerceIn(12, 64),
        )
    }

    /** 极简 protobuf 读取器，状态就是游标。 */
    private class Reader(private val bytes: ByteArray) {
        private var index = 0

        fun hasMore(): Boolean = index < bytes.size

        fun varint(): Long? {
            var shift = 0
            var value = 0L
            while (shift < 64) {
                if (index >= bytes.size) return null
                val byte = bytes[index++].toInt() and 0xFF
                value = value or ((byte and 0x7F).toLong() shl shift)
                if (byte and 0x80 == 0) return value
                shift += 7
            }
            return null
        }

        fun string(): String? {
            val length = varint()?.toInt() ?: return null
            if (length < 0 || index + length > bytes.size) return null
            val text = bytes.decodeToString(index, index + length)
            index += length
            return text
        }

        /** 取一段 length-delimited 的字节，游标前移。返回 null 表示数据被截断。 */
        fun take(): ByteArray? {
            val length = varint()?.toInt() ?: return null
            if (length < 0 || index + length > bytes.size) return null
            val slice = bytes.copyOfRange(index, index + length)
            index += length
            return slice
        }

        /** 跳过当前字段。返回 false 表示结构不认识或数据被截断，调用方应停止解析。 */
        fun skip(tag: Long): Boolean = when (tag and 0x7) {
            0L -> varint() != null
            1L -> advance(8)
            2L -> {
                val length = varint()?.toInt() ?: return false
                advance(length)
            }
            5L -> advance(4)
            else -> false
        }

        private fun advance(count: Int): Boolean {
            if (count < 0 || index + count > bytes.size) return false
            index += count
            return true
        }
    }
}

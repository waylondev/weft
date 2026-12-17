package dev.waylon.weft.provider.bilibili

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 分段弹幕的二进制解析。
 *
 * 用测试里手写的编码器构造响应，而不是把线上响应塞进仓库：编码器就是协议的规格说明，
 * 字段号写错时测试会跟着错——但至少能保证"我们自己造的合法 protobuf 读得对"，
 * 并且能精确构造边界（截断、未知字段、非法模式）。
 */
class DmSegParserTest {

    private fun varint(value: Long): ByteArray {
        var v = value
        val out = ArrayList<Byte>()
        while (true) {
            val byte = (v and 0x7F).toInt()
            v = v ushr 7
            if (v == 0L) {
                out += byte.toByte()
                return out.toByteArray()
            }
            out += (byte or 0x80).toByte()
        }
    }

    private fun field(tag: Int, payload: ByteArray): ByteArray =
        varint((tag shl 3 or 2).toLong()) + varint(payload.size.toLong()) + payload

    private fun varintField(tag: Int, value: Long): ByteArray = varint((tag shl 3 or 0).toLong()) + varint(value)

    private fun elem(
        progress: Long,
        mode: Long,
        fontSize: Long,
        color: Long,
        text: String,
        id: Long = 1,
    ): ByteArray = varintField(1, id) +
        varintField(2, progress) +
        varintField(3, mode) +
        varintField(4, fontSize) +
        varintField(5, color) +
        field(6, "aabbccdd".encodeToByteArray()) +
        field(7, text.encodeToByteArray())

    private fun reply(vararg elems: ByteArray): ByteArray {
        val body = elems.fold(ByteArray(0)) { acc, item -> acc + field(1, item) }
        return body
    }

    @Test
    fun `reads the four fields we render`() {
        val bytes = reply(elem(progress = 5_800, mode = 1, fontSize = 25, color = 0xFF0000, text = "红色弹幕"))
        val result = DmSegParser.parse(bytes)
        assertEquals(1, result.size)
        val comment = result.single()
        assertEquals(5_800L, comment.progressMs)
        assertEquals("红色弹幕", comment.text)
        assertEquals(1, comment.mode)
        assertEquals(25, comment.fontSizeSp)
        // B 站给的是 24 位 RGB，ARGB 要补不透明的 alpha
        assertEquals(0xFFFF0000.toInt(), comment.colorArgb)
    }

    @Test
    fun `results are sorted by progress`() {
        val bytes = reply(
            elem(progress = 9_000, mode = 1, fontSize = 25, color = 0xFFFFFF, text = "晚"),
            elem(progress = 1_000, mode = 1, fontSize = 25, color = 0xFFFFFF, text = "早"),
        )
        assertEquals(listOf("早", "晚"), DmSegParser.parse(bytes).map { it.text })
    }

    @Test
    fun `advanced and code danmaku are dropped`() {
        val bytes = reply(
            elem(progress = 100, mode = 7, fontSize = 25, color = 0xFFFFFF, text = "高级"),
            elem(progress = 200, mode = 8, fontSize = 25, color = 0xFFFFFF, text = "代码"),
            elem(progress = 300, mode = 5, fontSize = 25, color = 0xFFFFFF, text = "顶部"),
        )
        assertEquals(listOf("顶部"), DmSegParser.parse(bytes).map { it.text })
    }

    @Test
    fun `top and bottom fixed comments keep their mode`() {
        val bytes = reply(
            elem(progress = 100, mode = 4, fontSize = 18, color = 0x00FF00, text = "底"),
            elem(progress = 200, mode = 5, fontSize = 36, color = 0x0000FF, text = "顶"),
        )
        val result = DmSegParser.parse(bytes)
        assertEquals(listOf(4, 5), result.map { it.mode })
        assertEquals(listOf(18, 36), result.map { it.fontSizeSp })
    }

    @Test
    fun `unknown fields are skipped without losing the rest`() {
        // 模拟上游新增字段：field 9 (weight) 与 field 12 (idStr)
        val withExtras = elem(progress = 700, mode = 1, fontSize = 25, color = 0xFFFFFF, text = "带扩展") +
            varintField(9, 10) +
            field(12, "123456".encodeToByteArray())
        val result = DmSegParser.parse(reply(withExtras))
        assertEquals(listOf("带扩展"), result.map { it.text })
    }

    @Test
    fun `truncated payload stops quietly instead of throwing`() {
        val whole = reply(elem(progress = 100, mode = 1, fontSize = 25, color = 0xFFFFFF, text = "完整"))
        val truncated = whole.copyOfRange(0, whole.size - 3)
        // 关键是不能抛异常把播放页带崩，能救多少算多少
        DmSegParser.parse(truncated)
    }

    @Test
    fun `empty and garbage input return empty`() {
        assertTrue(DmSegParser.parse(ByteArray(0)).isEmpty())
        assertTrue(DmSegParser.parse(byteArrayOf(0xFF.toByte(), 0xFF.toByte())).isEmpty())
    }
}

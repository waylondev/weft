package dev.waylon.weft.provider.bilibili

import dev.waylon.weft.core.model.DanmakuComment

/**
 * 解析 B 站弹幕 XML（`x/v1/dm/list.so?oid={cid}`）。
 *
 * 数据形如：
 * `<d p="481.41200,5,25,8700107,1797480337,0,4f713bb5,2268...">正文</d>`
 * p 的字段依次是：出现时间(秒) / 模式 / 字号 / 颜色(十进制 RGB) / 发送时间戳 /
 * 弹幕池 / 发送者哈希 / 弹幕 id。
 *
 * 只用模式 1（滚动）、4（底部）、5（顶部）。高级与代码弹幕（7/8/9）需要执行脚本，
 * 电视端不该执行上游给的代码，直接丢。
 *
 * 解析是全手写的，没有引入 XML 库：这个格式二十年没变，值得为它省一个依赖；
 * 但正文里的实体必须反转义，否则 `&amp;` 会原样出现在屏幕上。
 */
internal object BiliDanmakuParser {

    private const val MAX_ITEMS = 3_000
    private const val MAX_TEXT_LENGTH = 100

    fun parse(xml: String): List<DanmakuComment> {
        if (xml.isEmpty()) return emptyList()
        val result = ArrayList<DanmakuComment>(256)
        var cursor = 0
        while (result.size < MAX_ITEMS) {
            val open = xml.indexOf("<d p=\"", cursor)
            if (open < 0) break
            val attrStart = open + "<d p=\"".length
            val attrEnd = xml.indexOf('"', attrStart)
            if (attrEnd < 0) break
            val bodyStart = xml.indexOf('>', attrEnd)
            if (bodyStart < 0) break
            val bodyEnd = xml.indexOf("</d>", bodyStart)
            if (bodyEnd < 0) break

            cursor = bodyEnd + 4
            val comment = parseOne(
                attrs = xml.substring(attrStart, attrEnd),
                rawBody = xml.substring(bodyStart + 1, bodyEnd),
            ) ?: continue
            result += comment
        }
        // 上游顺序是按发送时间打散的，播放要按出现时间走
        result.sortBy { it.progressMs }
        return result
    }

    private fun parseOne(attrs: String, rawBody: String): DanmakuComment? {
        val text = unescape(rawBody).trim()
        if (text.isEmpty() || text.length > MAX_TEXT_LENGTH) return null
        val fields = attrs.split(',')
        if (fields.size < 4) return null
        val progressSec = fields[0].toFloatOrNull() ?: return null
        if (progressSec < 0f) return null
        val mode = fields[1].toIntOrNull() ?: 1
        if (mode != 1 && mode != 4 && mode != 5) return null
        val fontSize = fields[2].toIntOrNull() ?: 25
        val rgb = fields[3].toIntOrNull() ?: 0xFFFFFF
        return DanmakuComment(
            progressMs = (progressSec * 1000f).toLong(),
            text = text,
            mode = mode,
            colorArgb = (0xFF shl 24) or (rgb and 0xFFFFFF),
            fontSizeSp = if (fontSize in 12..64) fontSize else 25,
        )
    }

    /** 只处理 XML 里会出现的五种实体，其余原样保留（宁可显示原文也不要吞字符）。 */
    private fun unescape(value: String): String {
        if ('&' !in value) return value
        return value
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&amp;", "&")
    }
}

package dev.waylon.weft.ui.tv

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

/**
 * 两行标题的「不留给孤儿」排版。
 *
 * 卡片和门面标题都是定宽 + 定字号的，遇到「一口气跳完2026年热门舞蹈！」这种
 * 差一点点就超宽的中文标题，会折成「一口气跳完2026年热门 / 舞蹈！」——
 * 第二行只剩两三个字，在缩略图上像被截断的残句。
 *
 * 做法和电视 HomeScreen 的门面标题一致：从基准字号往下试几档，取第一个
 * 「一行放得下」或「两行且第二行不短于宽度三分之一」的字号；都不行时用最小档加省略号。
 * 中文没有词间空格，靠 measure 的真实折行位置判断，比按字数估更可靠。
 */
@Composable
fun FittedTitle(
    text: String,
    baseSize: TextUnit,
    modifier: Modifier = Modifier,
    style: TextStyle,
    color: Color,
    maxLines: Int = 2,
    minScale: Float = 0.80f,
) {
    val measurer = rememberTextMeasurer()
    // 上游（B站等）标题常带 `&#x27;`、`&amp;` 这类 HTML 实体，卡片上原样显示成乱码，先解码再排版；
    // 再剔除私有区/花体字母/emoji 等电视字体缺字形、会显示成方块的装饰字符。
    val decoded = remember(text) { text.decodeHtmlEntities() }
    val displayText = remember(decoded) {
        decoded.sanitizeDisplayText().ifBlank { decoded }
    }
    BoxWithConstraints(modifier = modifier) {
        val maxWidthPx = constraints.maxWidth
        val size = remember(displayText, baseSize, maxWidthPx, maxLines, minScale) {
            fitSize(measurer, displayText, baseSize, style, maxWidthPx, maxLines, minScale)
        }
        Text(
            text = displayText,
            style = style.copy(fontSize = size),
            color = color,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private val HTML_ENTITY = Regex("""&(#x?[0-9a-fA-F]+|[a-zA-Z][a-zA-Z0-9]+);""")

private val NAMED_HTML_ENTITIES = mapOf(
    "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'",
    "nbsp" to " ", "copy" to "©", "reg" to "®", "trade" to "™",
    "hellip" to "…", "mdash" to "—", "ndash" to "–",
    "lsquo" to "‘", "rsquo" to "’", "ldquo" to "“", "rdquo" to "”",
    "times" to "×", "divide" to "÷",
)

/**
 * 解码标题里的 HTML 实体（B站等会把撇号、& 编成 `&#x27;`、`&amp;` 原样下发）。
 * 只解实体、不解析标签，避免标题里的 `<` 被当成 HTML 标签吞掉；最多两轮，兼容双重转义。
 */
fun String.decodeHtmlEntities(): String {
    var result = this
    repeat(2) {
        val decoded = HTML_ENTITY.replace(result) { match ->
            val body = match.groupValues[1]
            when {
                body.startsWith("#x", ignoreCase = true) ->
                    body.substring(2).toIntOrNull(16)
                        ?.let { String(Character.toChars(it)) } ?: match.value
                body.startsWith("#") ->
                    body.substring(1).toIntOrNull()
                        ?.let { String(Character.toChars(it)) } ?: match.value
                else -> NAMED_HTML_ENTITIES[body.lowercase()] ?: match.value
            }
        }
        if (decoded == result) return result
        result = decoded
    }
    return result
}

/**
 * 去掉标题/作者里电视与手机常见字体没有字形、会渲染成豆腐块的装饰字符：
 * 私有区字符（站点自定义表情）、emoji 主区块、花体数学字母、CJK 扩展生僻字、
 * 变体选择符 / 零宽连接符 / 肤色修饰 / 键帽组合符。
 *
 * 刻意保留常用中日韩文字、假名、谚文、拉丁数字、中文标点与颜文字符号
 * （★☆♡→ 等在主流字体里都能显示），只删"大概率是方块且不承载语义"的部分。
 * 删完若整段为空，调用方应回退原文，避免标题变成空白。
 */
fun String.sanitizeDisplayText(): String {
    val out = StringBuilder(length)
    for (cp in codePoints().toArray()) {
        if (isUnrenderableCodePoint(cp)) continue
        out.appendCodePoint(cp)
    }
    return out.toString()
        .replace(Regex("[ \\t\\u00A0\\u3000]{2,}"), " ")
        .trim()
}

private fun isUnrenderableCodePoint(cp: Int): Boolean = when {
    // 控制字符（保留制表 / 换行 / 回车）与 DEL
    cp < 0x20 && cp != '\t'.code && cp != '\n'.code && cp != '\r'.code -> true
    cp == 0x7F -> true
    // Unicode 私有使用区：站点自定义表情 / 特殊符号
    cp in 0xE000..0xF8FF -> true
    // emoji 与象形文字主区块（含麻将 / 扑克 / 区域指示符 / 肤色修饰）
    cp in 0x1F000..0x1FAFF -> true
    // 花体 / 粗体等数学字母数字符号：UP 主常用作装饰，中文字体普遍缺字
    cp in 0x1D400..0x1D7FF -> true
    // CJK 扩展 B~F 与兼容表意文字补充：电视字体多未覆盖
    cp in 0x20000..0x2FFFF -> true
    cp in 0x2F800..0x2FA1F -> true
    // 变体选择符、零宽连接符、键帽组合符
    cp in 0xFE00..0xFE0F -> true
    cp == 0x200D || cp == 0x20E3 -> true
    else -> false
}

private fun fitSize(
    measurer: androidx.compose.ui.text.TextMeasurer,
    text: String,
    baseSize: TextUnit,
    style: TextStyle,
    maxWidthPx: Int,
    maxLines: Int,
    minScale: Float,
): TextUnit {
    if (maxWidthPx <= 0 || text.isBlank()) return baseSize
    val steps = listOf(1f, 0.96f, 0.92f, 0.88f, 0.84f, minScale).distinct()
    for (step in steps) {
        val size = (baseSize.value * step).sp
        val result = measurer.measure(
            text = AnnotatedString(text),
            style = style.copy(fontSize = size),
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            constraints = Constraints(maxWidth = maxWidthPx),
        )
        val lines = result.lineCount
        if (lines <= 1) return size
        // 两行且第二行太短 —— 典型的孤儿行，继续缩
        val tailWidth = result.getLineRight(lines - 1) - result.getLineLeft(lines - 1)
        if (lines <= maxLines && tailWidth >= maxWidthPx * 0.34f) return size
    }
    return (baseSize.value * minScale).sp
}

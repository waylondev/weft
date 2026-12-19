package dev.waylon.weft.tv.ui

/**
 * 评论正文清洗。
 *
 * B 站评论里的表情是短码（`[doge]`、`[blacksouls表情包_脸红]`），客户端要靠自己的表情表
 * 换成图片。weft 不带表情资源，直接透传就会在电视大屏上出现一长串方括号字母，
 * 比表情本身更难看。这里把短码摘掉，只留文字；普通方括号（引用编号、出处）保持原样。
 *
 * 同时把 B 站常见的软换行压平：电视一行能放二十多个字，评论里手打的折行会把正文
 * 切成参差的短句。
 */
internal fun cleanCommentText(raw: String): String {
    val stripped = EMOJI_SHORTCODE.replace(raw) { match ->
        val body = match.value.substring(1, match.value.length - 1)
        // 纯数字/纯标点的方括号多半是引用编号，不当表情处理
        if (body.any { it.isLetter() || it.code > 0x2E80 }) "" else match.value
    }
    return stripped
        .replace("\r\n", "\n")
        .replace('\r', '\n')
        .replace('\n', ' ')
        .replace(WHITESPACE, " ")
        .trim()
}

private val EMOJI_SHORTCODE = Regex("""\[[^\[\]\n]{1,24}]""")
private val WHITESPACE = Regex("""\s{2,}""")

package dev.waylon.weft.tv.ui

import org.junit.Test
import kotlin.test.assertEquals

class CommentTextTest {
    @Test
    fun strips_bili_emoji_shortcodes() {
        assertEquals(
            "虽然JOJO核心是智斗，这下爽了",
            cleanCommentText("虽然JOJO核心是智斗，这下爽了[blacksouls表情包_脸红]"),
        )
        assertEquals("好家伙", cleanCommentText("[doge]好家伙[妙啊]"))
    }

    @Test
    fun keeps_numeric_brackets() {
        // 引用编号不当表情处理
        assertEquals("参见 [1] 与 [23]", cleanCommentText("参见 [1] 与 [23]"))
    }

    @Test
    fun flattens_soft_line_breaks() {
        assertEquals("第一行 第二行", cleanCommentText("第一行\n第二行"))
        assertEquals("间距 收紧", cleanCommentText("间距   收紧"))
    }

    @Test
    fun trims_edges() {
        assertEquals("内容", cleanCommentText("  内容  "))
    }
}

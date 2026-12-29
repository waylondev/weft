package dev.waylon.weft.provider.bilibili

import dev.waylon.weft.core.model.ProviderError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 用真实响应夹具驱动解析器。
 *
 * 夹具是 2026-12-18 从线上直接抓下来的（`x/v2/reply` 与 `x/v2/dm/web/seg.so`），
 * 说明这两类响应"长什么样"这件事，靠手写样例是造不出来的——嵌套层级、字段类型、
 * 弹幕的二进制编码都得真实存在过，才谈得上验证。
 */
class BiliRealResponseTest {

    private fun resource(name: String): ByteArray {
        val stream = requireNotNull(this::class.java.classLoader.getResourceAsStream(name)) {
            "缺少测试夹具 $name"
        }
        return stream.use { it.readBytes() }
    }

    @Test
    fun `real reply payload parses into comments`() {
        val page = BiliCommentParser.parse(resource("reply_sample.json").decodeToString())
        assertEquals(3, page.items.size, "夹具里正好 3 条评论（请求 ps=5，上游按热度只给了 3 条）")
        assertEquals(2487, page.total)
        // 老 /x/v2/reply 格式没有 cursor，新契约不再用 page.num/size 猜页码，游标收口为 null
        assertNull(page.nextCursor)

        val first = page.items.first()
        assertTrue(first.id > 0, "评论 id 必须解析出来，否则列表去重会失效")
        assertTrue(first.user.isNotBlank(), "作者名为空会让卡片看起来像坏了")
        assertTrue(first.content.isNotBlank())
        assertTrue(first.likes >= 0)
        assertTrue(first.avatar.startsWith("https://"), "头像必须升级成 https，否则电视上被明文拦截")
    }

    @Test
    fun `cursor driven reply page carries the next cursor`() {
        // 老端点 /x/v2/reply 现在恒定只回 3 条，评论页因此「三条就到底」；
        // 新端点 /x/v2/reply/main 用 cursor 翻页，total 也从 cursor.all_count 来。
        val page = BiliCommentParser.parse(resource("reply_main_sample.json").decodeToString())
        assertEquals(2, page.items.size)
        assertEquals(184141, page.total)
        assertEquals("2", page.nextCursor, "cursor.next 原样作为下一次请求的游标")
    }

    @Test
    fun `reply page stops when cursor says end`() {
        val page = BiliCommentParser.parse(resource("reply_main_end_sample.json").decodeToString())
        assertNull(page.nextCursor, "next=0（且 is_end=true）时必须收口，不能让「再看一批」点出空页")
    }

    @Test
    fun `hot preview with is_end true but a real next cursor keeps paging`() {
        // 2026-12-29 真机（移动网络、游客会话）：4801 条评论的视频，热门/最新首页都只回 3 条，
        // is_end=true，但 cursor.next 仍是有效游标（热门 2、最新 3366）。只信 is_end 会假到底。
        val body = """
            {"code":0,"data":{"cursor":{"next":3366,"is_end":true,"all_count":4801,"mode":2},
            "replies":[{"rpid":1,"member":{"uname":"u"},"content":{"message":"x"}}]}}
        """.trimIndent()
        val page = BiliCommentParser.parse(body)
        assertEquals(1, page.items.size)
        assertEquals(4801, page.total)
        assertEquals("3366", page.nextCursor, "is_end 不能覆盖有效的 next 游标")
    }

    @Test
    fun `large newest cursor is preserved as a string without overflow`() {
        // 最新序游标可能是超过 Int 的大整数，必须按原始字符串透传，不能 toInt 后变 null。
        val body = """
            {"code":0,"data":{"cursor":{"next":7345678901234,"is_end":false,"all_count":9999},
            "replies":[{"rpid":2,"member":{"uname":"u"},"content":{"message":"y"}}]}}
        """.trimIndent()
        val page = BiliCommentParser.parse(body)
        assertEquals("7345678901234", page.nextCursor)
    }

    @Test
    fun `closed comment section is reported not invented`() {
        val body = """{"code":-404,"message":"啥都木有","ttl":1}"""
        assertFailsWith<ProviderError.NotFound> { BiliCommentParser.parse(body) }
    }

    @Test
    fun `risk control on comments maps to rate limited`() {
        assertFailsWith<ProviderError.RateLimited> {
            BiliCommentParser.parse("""{"code":-412,"message":"请求被拦截","ttl":1}""")
        }
    }

    @Test
    fun `real segment payload yields danmaku with sane fields`() {
        val comments = DmSegParser.parse(resource("dm_seg_sample.bin"))
        assertTrue(comments.size > 200, "六分钟的段落应该有几面弹幕，实际 ${comments.size} 条")

        // 时间轴必须落在这一段里（0–6 分钟），超出说明字段号读错了
        assertTrue(comments.all { it.progressMs in 0..360_000 }, "存在越界时间轴")

        // 排序是播放器的前提：弹幕按出现顺序画，乱序会闪
        val sorted = comments.map { it.progressMs }
        assertEquals(sorted.sorted(), sorted, "弹幕未按时间排序")

        assertTrue(comments.all { it.text.isNotBlank() })
        assertTrue(comments.all { it.mode == 1 || it.mode == 4 || it.mode == 5 })
        assertTrue(comments.all { (it.colorArgb ushr 24) == 0xFF }, "颜色必须补成不透明")
        assertTrue(comments.any { it.mode == 1 }, "至少要有一条滚动弹幕")
    }

    @Test
    fun `segment of unknown cid returns empty instead of throwing`() {
        // 未知分段上游返回空响应体，解析器要给空列表而不是异常
        assertTrue(DmSegParser.parse(ByteArray(0)).isEmpty())
    }
}

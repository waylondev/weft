package dev.waylon.weft.provider.acfun

import dev.waylon.weft.core.model.Capability
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 解析层测试。全部喂真实响应的裁剪片段，不碰网络。
 *
 * 这些片段就是 2026-12 预检时从 pc-direct 接口与视频页原样摘下来的，
 * 上游一改字段，这里会先红，而不是等真机上某一行变空白。
 */
class AcFunParserTest {

    @Test
    fun parseRank_reads_both_title_fields_and_millis() {
        val body = """
            {"result":0,"rankList":[
              {"contentId":49120384,"contentTitle":"竖屏视频","coverUrl":"https://cdn/a.gif",
               "durationMillis":393013,"userName":"九星之歌","viewCount":3175,"danmakuCount":26,
               "channelName":"搞笑"},
              {"contentId":123,"title":"只有 title 的老格式","duration":90,"viewCount":"77"}
            ]}
        """.trimIndent()

        val cards = AcFunParser.parseRank(body)

        assertEquals(2, cards.size)
        assertEquals("49120384", cards[0].id)
        assertEquals("竖屏视频", cards[0].title)
        assertEquals(393013L, cards[0].durationMs)
        assertEquals(26L, cards[0].danmaku)
        // 老格式：只有 title/秒级 duration/字符串数字，也要能读
        assertEquals("123", cards[1].id)
        assertEquals(90_000L, cards[1].durationMs)
        assertEquals(77L, cards[1].views)
    }

    @Test
    fun parseRank_empty_on_garbage() {
        assertTrue(AcFunParser.parseRank("<html>404</html>").isEmpty())
        assertTrue(AcFunParser.parseRank("""{"result":0}""").isEmpty())
    }

    @Test
    fun parseSearch_strips_em_and_reads_duration_label() {
        val body = """
            {"result":0,"totalNum":655,"videoList":[
              {"contentId":11622458,"title":"【AC微<em>科普</em>】A站那些事","playDuration":"02:08",
               "viewCount":154388,"danmuCount":364,"userName":"某UP","coverUrl":"https://cdn/b.jpg"},
              {"contentId":999,"title":"长的","playDuration":"1:02:08","viewCount":1}
            ]}
        """.trimIndent()

        val result = AcFunParser.parseSearch(body)
        val cards = result.cards

        assertEquals("【AC微科普】A站那些事", cards[0].title)
        assertEquals(128_000L, cards[0].durationMs)
        assertEquals(364L, cards[0].danmaku)
        assertEquals(3_728_000L, cards[1].durationMs)
        // totalNum=655、每页 30 → 总页数 22。
        assertEquals(655, result.totalNum)
        assertEquals(22, result.totalPages)
    }

    @Test
    fun parseChannelFeed_reads_nested_user_subchannel_and_millis() {
        val body = """
            {"result":0,"total":5787,"feed":[
              {"dougaId":49102122,"title":"你最好说到做到","coverUrl":"https://cdn/a.gif",
               "durationMillis":415779,"viewCount":1585,"danmakuCount":4,
               "user":{"name":"某UP"},"channel":{"name":"电影杂谈"}},
              {"contentId":123,"title":"老id格式","durationMillis":90000,"userName":"兜底UP"}
            ]}
        """.trimIndent()

        val page = AcFunParser.parseChannelFeed(body)

        assertEquals(2, page.cards.size)
        assertEquals(5787, page.total)
        assertEquals("49102122", page.cards[0].id)
        assertEquals("你最好说到做到", page.cards[0].title)
        assertEquals("某UP", page.cards[0].author)
        assertEquals("电影杂谈", page.cards[0].channel)
        assertEquals(415779L, page.cards[0].durationMs)
        assertEquals(1585L, page.cards[0].views)
        assertEquals(4L, page.cards[0].danmaku)
        // contentId / 顶层 userName 兜底
        assertEquals("123", page.cards[1].id)
        assertEquals("兜底UP", page.cards[1].author)
        assertEquals(90_000L, page.cards[1].durationMs)
    }

    @Test
    fun parseChannelFeed_empty_on_out_of_range_or_garbage() {
        // 越界页码：result=21 且没有 feed，按空页处理，调用方据此到底。
        assertTrue(AcFunParser.parseChannelFeed("""{"result":21,"error_msg":"参数格式错误"}""").cards.isEmpty())
        assertTrue(AcFunParser.parseChannelFeed("<html>404</html>").cards.isEmpty())
        assertTrue(AcFunParser.parseChannelFeed("""{"result":0,"feed":[],"total":0}""").cards.isEmpty())
    }

    @Test
    fun parseVideoInfo_reads_meta_and_play_list() {
        val html = """
            <html><script>
            window.videoInfo = {};
            window.videoInfo = {"currentVideoId":39487085,"title":"弱水三千","description":"审核辛苦了<br/>侵权联系删除",
              "coverUrl":"https://cdn/c.gif","durationMillis":393013,"viewCount":3175,"danmakuCount":26,"likeCount":374,
              "createTime":"20小时前","user":{"name":"九星之歌"},
              "channel":{"parentName":"娱乐","name":"搞笑","id":206},
              "tagList":[{"name":"搞笑"},{"name":"沙雕"}],
              "currentVideoInfo":{"id":39487085,"durationMillis":304304,
                "ksPlayJson":"{\"adaptationSet\":[{\"duration\":304363,\"representation\":[{\"id\":2,\"url\":\"https://cdn/x-hls_1080p.m3u8?pkey=abc\",\"width\":1080,\"height\":1920,\"avgBitrate\":3144,\"qualityType\":\"1080p\"},{\"id\":4,\"url\":\"https://cdn/x-hls_540p.m3u8?pkey=abc\",\"width\":540,\"height\":960,\"avgBitrate\":980,\"qualityType\":\"540p\"}]}]}"}}
            };
            </script></html>
        """.trimIndent()

        val video = AcFunParser.parseVideoInfo(html)
        assertNotNull(video)
        assertEquals("弱水三千", video.title)
        assertEquals("审核辛苦了\n侵权联系删除", video.description)
        assertEquals("九星之歌", video.author)
        assertEquals("娱乐", video.channel)
        assertEquals(listOf("搞笑", "沙雕"), video.tags)
        assertEquals(374L, video.likes)
        assertEquals(2, video.plays.size)
        assertEquals(1080, video.plays[0].width)
        assertEquals("1080p", video.plays[0].label)
        assertEquals(3144, video.plays[0].bitrateKbps)
    }

    @Test
    fun parseVideoInfo_string_null_or_undefined_description_becomes_null() {
        // 部分投稿空简介被上游序列化成字符串 "null"/"undefined"，不能原样显示成简介正文。
        listOf("null", "NULL", "undefined").forEach { placeholder ->
            val html = """
                <html><script>
                window.videoInfo = {"currentVideoId":1,"title":"空简介","description":"$placeholder",
                  "coverUrl":"https://cdn/c.gif","durationMillis":1000,
                  "currentVideoInfo":{"id":1,"durationMillis":1000,"ksPlayJson":"{}"}};
                </script></html>
            """.trimIndent()
            val video = AcFunParser.parseVideoInfo(html)
            assertNotNull(video, placeholder)
            assertNull(video.description, placeholder)
        }
    }

    @Test
    fun parseVideoInfo_reads_parts_and_danmaku_resource_id() {
        val html = """
            <script>
            window.videoInfo = {"currentVideoId":49120384,"title":"合集","videoList":[
              {"id":49120385,"title":"蕉换幸运","durationMillis":39612},
              {"id":49120386,"title":"P2","durationMillis":81234},
              {"id":49120387,"title":"P3","durationMillis":12345}],
              "currentVideoInfo":{"id":49120385,"durationMillis":39612,
                "ksPlayJson":"{\"adaptationSet\":[{\"representation\":[{\"url\":\"https://cdn/p2.m3u8\",\"width\":1920,\"height\":1080,\"avgBitrate\":2000}]}]}"}};
            </script>
        """.trimIndent()

        val video = AcFunParser.parseVideoInfo(html)
        assertNotNull(video)
        // 多 P：上游只给标题与时长，播放地址要按分 P 页面另取，所以这里只断言「有三个 P」
        assertEquals(listOf("蕉换幸运", "P2", "P3"), video.parts.map { it.title })
        assertEquals(81234L, video.parts[1].durationMs)
        // 弹幕接口要的是 currentVideoInfo.id（当前 P），不是稿件号
        assertEquals("49120385", video.resourceId)
        assertEquals(1, video.plays.size)
        // 桌面版每 P 各有地址，不是「整稿件地址」
        assertFalse(video.playsWholeItem)
        assertEquals(listOf("49120385", "49120386", "49120387"), video.parts.map { it.resourceId })
    }

    @Test
    fun parseVideoInfo_understands_seo_shape_with_page_play_info() {
        // 实测：移动/TV UA 拿到的是 SEO 精简版，播放地址在 `var playInfo` 里，
        // 而且这份 streams 恒为第 1 个 P 的（与 URL 的 _p 后缀无关）。
        val html = """
            <script>
            window.videoInfo ={"id":"49120384","title":"弱水三千","des":"审核大大辛苦了","cover":"https://cdn/c.gif",
              "vid":"39487085","playNum":3190,"danmuNum":27,"time":"21小时前",
              "videos":[{"priority":0,"title":"蕉换幸运","id":"39487085","durationMillis":304304},
                        {"priority":1,"title":"P2","id":"39487080","durationMillis":39600}]};
            var playInfo = {"streams":[{"qualityType":"1080p+","qualityLabel":"1080P+","width":1080,"height":1920,
              "durationMillis":304363,"playUrls":["https://cdn/p1-1080.m3u8?pkey=a","https://cdn/alt.m3u8"]}]};
            </script>
        """.trimIndent()

        val video = AcFunParser.parseVideoInfo(html)
        assertNotNull(video)
        assertEquals("弱水三千", video.title)
        assertEquals("审核大大辛苦了", video.description)
        assertEquals(3190L, video.views)
        assertEquals(27L, video.danmaku)
        assertEquals("21小时前", video.publishedLabel)
        assertEquals(listOf("蕉换幸运", "P2"), video.parts.map { it.title })
        // 每个 P 的 id 就是它自己的弹幕 resourceId
        assertEquals(listOf("39487085", "39487080"), video.parts.map { it.resourceId })
        assertEquals(1, video.plays.size)
        assertEquals("https://cdn/p1-1080.m3u8?pkey=a", video.plays[0].url)
        assertEquals("1080p+", video.plays[0].label)
        // 关键：标记成「整稿件地址」，provider 才不会拿它去播 P2
        assertTrue(video.playsWholeItem)
    }

    @Test
    fun parseVideoInfo_keeps_meta_when_page_lacks_current_video() {
        // 实测有页面（如 ac26756023）只有一个 1373 字节的 videoInfo：标题封面在，
        // currentVideoInfo / ksPlayJson 全无。这时要「详情能开、播放如实报错」而不是整页崩。
        val html = """<script>window.videoInfo = {"id":26756023,"title":"某稿件","cover":"https://cdn/c.jpg"};</script>"""
        val video = AcFunParser.parseVideoInfo(html)
        assertNotNull(video)
        assertEquals("某稿件", video.title)
        assertTrue(video.plays.isEmpty())
        assertNull(video.resourceId)
    }

    @Test
    fun parseDanmaku_reads_fields_and_cursor() {
        val body = """
            {"result":0,"totalCount":12,"pcursor":2,"danmakus":[
              {"body":"前排","position":1200,"color":16777215,"mode":1,"size":25,"danmakuType":0,"danmakuId":9},
              {"body":"底部字幕","position":3400,"color":255,"mode":4,"size":18,"danmakuType":0,"danmakuId":10},
              {"body":"高级弹幕不渲染","position":5000,"color":0,"mode":1,"size":25,"danmakuType":7,"danmakuId":11}]}
        """.trimIndent()

        val page = AcFunParser.parseDanmaku(body)
        assertEquals(2, page.comments.size)
        assertEquals(1200L, page.comments[0].progressMs)
        assertEquals("前排", page.comments[0].text)
        assertEquals(1, page.comments[0].mode)
        assertEquals(25, page.comments[0].fontSizeSp)
        assertEquals(4, page.comments[1].mode)
        assertEquals("2", page.nextCursor)
        assertEquals(12L, page.total)
    }

    @Test
    fun parseDanmaku_stops_at_no_more_and_survives_garbage() {
        val last = """{"result":0,"pcursor":"no_more","danmakus":[{"body":"末页","position":10,"danmakuType":0}]}"""
        assertNull(AcFunParser.parseDanmaku(last).nextCursor)
        assertTrue(AcFunParser.parseDanmaku("<html>blocked</html>").comments.isEmpty())
        assertNull(AcFunParser.parseDanmaku("<html>blocked</html>").nextCursor)
    }

    @Test
    fun provider_declares_exactly_the_capabilities_upstream_supports() {
        val provider = AcFunProvider()
        assertEquals(
            setOf(Capability.FEED, Capability.SEARCH, Capability.DANMAKU),
            provider.capabilities,
        )
    }

    @Test
    fun extractAssignedObject_skips_empty_decoy() {
        val script = """window.videoInfo = {};
                       window.videoInfo = {"a":{"b":1},"note":"含 } 与 \" 引号"}"""
        val extracted = AcFunParser.extractAssignedObject(script, "window.videoInfo")
        assertNotNull(extracted)
        assertTrue(extracted.contains("\"note\""))
        assertEquals("""{"a":{"b":1},"note":"含 } 与 \" 引号"}""", extracted)
    }

    @Test
    fun parseVideoInfo_null_when_marker_missing() {
        assertNull(AcFunParser.parseVideoInfo("<html>nothing</html>"))
    }

    @Test
    fun parseDurationLabel_handles_bad_input() {
        assertNull(AcFunParser.parseDurationLabel(null))
        assertNull(AcFunParser.parseDurationLabel(""))
        assertNull(AcFunParser.parseDurationLabel("abc"))
        assertNull(AcFunParser.parseDurationLabel("1:2:3:4"))
        assertEquals(128_000L, AcFunParser.parseDurationLabel("02:08"))
        assertEquals(3_728_000L, AcFunParser.parseDurationLabel("1:02:08"))
    }

    @Test
    fun stripTags_decodes_entities() {
        assertEquals("a\nb", AcFunParser.stripTags("a<br/>b"))
        assertEquals("A & B <c>", AcFunParser.stripTags("A &amp; B &lt;c&gt;"))
    }

    @Test
    fun percentEncode_escapes_cjk_space_and_ampersand() {
        assertEquals("%E7%A7%91%E6%99%AE", AcFunProvider.percentEncode("科普"))
        assertEquals("a%20b%26c", AcFunProvider.percentEncode("a b&c"))
        assertEquals("a-b_c.d~e", AcFunProvider.percentEncode("a-b_c.d~e"))
    }
}

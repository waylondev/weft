package dev.waylon.weft.provider.bilibili

import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.ProviderError
import dev.waylon.weft.core.network.HttpTransport
import dev.waylon.weft.core.network.TransportRequest
import dev.waylon.weft.core.network.TransportResponse
import dev.waylon.weft.core.network.WeftHttp
import dev.waylon.weft.core.provider.SearchFilter
import dev.waylon.weft.core.provider.SearchSort
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * 列表、分集、取流三条主链路的解析。
 *
 * 夹具是 2026-12-18 从线上抓的真响应（热门 / 分集 / playurl），不是手写样例：
 * 这里要固定的是"上游真的这么返回时，我们真的这么读"，包括
 * `quality=64` 而非请求的 80 这种平台行为——视频全站的取流都靠这条链。
 */
class BiliCatalogTest {

    private class FakeTransport(private val routes: List<Pair<String, String>>) : HttpTransport {
        val calls = mutableListOf<TransportRequest>()

        override suspend fun execute(request: TransportRequest): TransportResponse {
            calls += request
            val body = routes.firstOrNull { request.url.contains(it.first) }?.second
                ?: return TransportResponse(404, ByteArray(0))
            return TransportResponse(200, body.encodeToByteArray())
        }
    }

    private fun resource(name: String): String =
        requireNotNull(javaClass.classLoader.getResourceAsStream(name)) { "缺少夹具 $name" }
            .use { it.readBytes().decodeToString() }

    private val finger = "x/frontend/finger/spi" to """{"code":0,"data":{"b_3":"b3","b_4":"b4"}}"""

    /** 未登录时 nav 也给 wbi_img（code -101），签名靠的就是这两个文件名。 */
    private val nav = "x/web-interface/nav" to """
        {"code":-101,"data":{"wbi_img":{
          "img_url":"https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png",
          "sub_url":"https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"}}}
    """.trimIndent()

    private fun api(vararg routes: Pair<String, String>) =
        BiliApi(WeftHttp(FakeTransport(listOf(finger, nav) + routes.toList())))

    @Test
    fun `real popular payload parses into usable items`() = runTest {
        val videos = api("x/web-interface/popular" to resource("popular_sample.json")).popular(ps = 3)

        assertEquals(3, videos.size)
        val first = videos.first()
        assertEquals("BV1WEmXzoEGc", first.bvid)
        assertEquals(190, first.durationSec, "时长是「190」这种纯秒数，不是 mm:ss")
        assertTrue(first.title.isNotBlank())
        assertTrue(first.owner.isNotBlank(), "UP 主名为空会让卡片副标题只剩播放量")
        assertTrue(first.cover.startsWith("https://"), "封面必须升级 https，否则电视上被明文拦截")
        assertTrue(first.cid != null && first.cid > 0, "cid 是取流的前提，缺了整条链就断")
        assertTrue(first.views == null || first.views >= 0)
        assertTrue(first.pubYear in 2009..2100, "pubdate 换算错了会显示成 1970")
    }

    @Test
    fun `legacy region ranking reads the root array`() = runTest {
        // ranking/region 的 data 是数组本身（不是 {list:[…]}），字段和排行一致。
        // 校园学习 208 只有这条接口认；派错端点会静默变成"这个分区没有内容"。
        val payload = """
            {"code":0,"data":[
              {"aid":114280254932329,"bvid":"BV13bZoYYEPh","typename":"校园学习","tname":"校园学习",
               "title":"【物理试卷】2024福建卷压轴","pic":"http://i1.hdslb.com/b.jpg",
               "duration":"23:41","pubdate":1730000000,"owner":{"name":"物理老师"},
               "stat":{"view":52000},"cid":222}
            ]}
        """.trimIndent()
        val videos = api("ranking/region" to payload).regionRanking(rid = 208)

        assertEquals(1, videos.size)
        assertEquals("BV13bZoYYEPh", videos.first().bvid)
        assertEquals("校园学习", videos.first().category, "分区名丢了，卡片右上角的分区标就空了")
        assertEquals(1421, videos.first().durationSec, "分区榜给的是 mm:ss，要换成秒")
    }

    @Test
    fun `search result strips keyword highlight and parses mm ss duration`() = runTest {
        // 搜索 result 的真实字段是顶层 author / play，不是热门接口的 owner.name / stat.view。
        val payload = """
            {"code":0,"data":{"result":[
              {"bvid":"BV1xx411c7mD","title":"<em class=\"keyword\">三体</em> 解说","pic":"http://i0.hdslb.com/a.jpg",
               "duration":"12:34","pubdate":1700000000,"tname":"影视","author":"三体UP","play":12345,
               "video_review":67,"cid":111},
              {"bvid":"","title":"没有 bvid 的脏数据"},
              {"bvid":"BV1yy411c7mE","title":"长片","duration":"1:02:03","owner":{"name":"某人"},"stat":{"view":9}}
            ]}}
        """.trimIndent()
        val videos = api("wbi/search/type" to payload).search("三体", 1)

        assertEquals(2, videos.size, "没有 bvid 的条目必须被丢掉，否则点开就是死链")
        assertEquals("三体 解说", videos.first().title, "高亮标签要剥掉，不能直接显示给用户")
        assertEquals(754, videos.first().durationSec, "12:34 = 754 秒")
        assertEquals(3_723, videos[1].durationSec, "1:02:03 必须按三段解析成 3723 秒")
        assertEquals("三体UP", videos.first().owner, "搜索 UP 主在顶层 author")
        assertEquals(12_345L, videos.first().views, "搜索播放量在顶层 play")
        assertEquals("某人", videos[1].owner, "热门结构 owner.name 仍要兼容")
        assertEquals(9L, videos[1].views, "热门结构 stat.view 仍要兼容")
    }

    @Test
    fun `server filter params ride along with the search request`() = runTest {
        val transport = FakeTransport(
            listOf(finger, nav, "wbi/search/type" to """{"code":0,"data":{"result":[]}}"""),
        )
        val api = BiliApi(WeftHttp(transport))
        api.search("动画", 1, SearchFilter(sort = SearchSort.Views))

        val url = transport.calls.last { it.url.contains("search/type") }.url
        assertTrue(url.contains("order=click"), "按播放排序必须进请求，实际 $url")
        assertTrue(url.contains("w_rid="), "缺签名会被风控当爬虫，实际 $url")
    }

    @Test
    fun `real pagelist yields ordered episodes`() = runTest {
        val pages = api("x/player/pagelist" to resource("pagelist_sample.json")).pages("BV1WEmXzoEGc")

        assertEquals(1, pages.size)
        val page = pages.single()
        assertEquals(44_515_330_719, page.cid)
        assertEquals(1, page.index, "index 从 1 开始，选集列表靠它排序")
        assertEquals(190, page.durationSec)
        assertTrue(page.title.isNotBlank())
    }

    @Test
    fun `playurl keeps the platform cap and offers a real downgrade`() = runTest {
        // 同一端点按 qn 返回不同清晰度：真实平台对 qn=80 只给 64，对 qn=32 给 16
        val stream = api(
            "qn=80" to resource("playurl_sample.json"),
            "qn=32" to resource("playurl_low_sample.json"),
        ).stream("BV1WEmXzoEGc", 44_515_330_719)

        // 请求 qn=80，上游只给 64：不假装拿到了 1080P
        assertEquals(720, stream.candidates.first().height, "上游只给 720P 时就只能标 720P")
        assertEquals(189_930L, stream.durationMs, "timelength 是毫秒，不能当秒用")
        assertTrue(stream.candidates.first().url.startsWith("http"), "取流地址必须是可直接播放的绝对地址")
        assertTrue(
            stream.candidates.size >= 2,
            "只给一条候选就没有降级空间，720 打不开时用户只能看到黑屏",
        )
        val heights = stream.candidates.mapNotNull { it.height }
        assertEquals(stream.candidates.size, heights.size, "每条候选都得标清晰度，否则降级顺序不可判断")
        assertTrue(
            heights.zipWithNext().all { (a, b) -> a > b },
            "候选必须从高到低，播放器按顺序试",
        )
    }

    @Test
    fun `playurl failures are distinguished instead of lumped together`() = runTest {
        fun failing(code: Int, message: String) = api(
            "x/player/playurl" to """{"code":$code,"message":"$message","ttl":1}""",
        )

        assertFailsWith<ProviderError.RegionBlocked> { failing(-403, "抱歉").stream("BV1", 1) }
        assertFailsWith<ProviderError.RegionBlocked> { failing(-10403, "地区限制").stream("BV1", 1) }
        assertFailsWith<ProviderError.NotFound> { failing(-404, "啥都木有").stream("BV1", 1) }
        // 87008 是付费 / 大会员权限码：不是上游坏了，要单独归类成「没权限」。
        assertFailsWith<ProviderError.AuthRequired> { failing(87008, "大会员").stream("BV1", 1) }
        // 真正没见过的错误码才归为上游变化，避免把未知问题误报成权限或网络。
        assertFailsWith<ProviderError.UpstreamChanged> { failing(99999, "未知").stream("BV1", 1) }
    }

    @Test
    fun `risk control on a list maps to rate limited not to empty`() = runTest {
        assertFailsWith<ProviderError.RateLimited> {
            api("x/web-interface/popular" to """{"code":-412,"message":"请求被拦截","ttl":1}""").popular()
        }
    }

    @Test
    fun `detail of a removed video throws not found instead of a bvid shell`() = runTest {
        // 失效 id：view 与 pagelist 都明确回 -404。以前异常被 runCatching 吞成空，
        // 详情页只剩一个 bvid 标题的占位壳，用户点播放才知道下架；现在直接抛 NotFound，
        // 由公共错误页统一呈现「内容已下架或不存在」。
        val gone = """{"code":-404,"message":"啥都木有","ttl":1}"""
        val provider = BiliProvider(
            WeftHttp(
                FakeTransport(
                    listOf(
                        finger,
                        nav,
                        "x/web-interface/view" to gone,
                        "x/player/pagelist" to gone,
                    ),
                ),
            ),
        )

        assertFailsWith<ProviderError.NotFound> {
            provider.detail(MediaId(BiliProvider.ID, "BV1111111111"))
        }
    }

    @Test
    fun `detail keeps pagelist fallback when view fails but episodes exist`() = runTest {
        // view 失败但 pagelist 仍给分 P：保留降级，用分 P 标题渲染，而不是整页报错，
        // 避免把「view 偶发失败、分集还在」误判成下架。
        val provider = BiliProvider(
            WeftHttp(
                FakeTransport(
                    listOf(
                        finger,
                        nav,
                        "x/web-interface/view" to """{"code":-404,"message":"啥都木有"}""",
                        "x/player/pagelist" to resource("pagelist_sample.json"),
                    ),
                ),
            ),
        )

        val detail = provider.detail(MediaId(BiliProvider.ID, "BV1WEmXzoEGc"))
        assertTrue(detail.episodes.isNotEmpty())
        assertTrue(detail.title.isNotBlank())
    }

    @Test
    fun `detail with stale list meta still reports not found after removal`() = runTest {
        // 复现：视频曾从列表进入 meta（toItem 写入），之后被下架，view/pages 都回 -404。
        // 旧实现会用 meta 里的旧标题造「正片」壳，用户点播放才失败；现在确定性下架优先于旧缓存。
        val okView = """{"code":0,"data":{"bvid":"BV1111111111","aid":1,"title":"旧标题","cid":123,"duration":60}}"""
        val okPages = """{"code":0,"data":[]}"""
        val gone = """{"code":-404,"message":"啥都木有","ttl":1}"""
        var viewBody = okView
        var pagesBody = okPages
        val transport = object : HttpTransport {
            override suspend fun execute(request: TransportRequest): TransportResponse {
                val body: String? = when {
                    request.url.contains("x/web-interface/view") -> viewBody
                    request.url.contains("x/player/pagelist") -> pagesBody
                    request.url.contains("x/frontend/finger/spi") -> finger.second
                    request.url.contains("x/web-interface/nav") -> nav.second
                    else -> null
                }
                return if (body == null) TransportResponse(404, ByteArray(0))
                else TransportResponse(200, body.encodeToByteArray())
            }
        }
        val provider = BiliProvider(WeftHttp(transport))

        // 第一次详情成功，view 把视频写入 meta（等价于此前从列表点进来的缓存）。
        val first = provider.detail(MediaId(BiliProvider.ID, "BV1111111111"))
        assertEquals("旧标题", first.title)

        // 上游随后下架：view/pages 均 -404，即使 meta 仍在也必须报下架。
        viewBody = gone
        pagesBody = gone
        assertFailsWith<ProviderError.NotFound> {
            provider.detail(MediaId(BiliProvider.ID, "BV1111111111"))
        }
    }

    @Test
    fun `detail maps risk auth and region codes instead of not found`() = runTest {
        // view/pages 非 0 业务码必须抛对应语义错误；以前被吞成 null / 空列表，兜底误报「已下架」。
        for (code in listOf(-412, -101, -403)) {
            val body = """{"code":$code,"message":"blocked","ttl":1}"""
            val provider = BiliProvider(
                WeftHttp(
                    FakeTransport(
                        listOf(
                            finger,
                            nav,
                            "x/web-interface/view" to body,
                            "x/player/pagelist" to body,
                        ),
                    ),
                ),
            )
            val error = assertFailsWith<ProviderError> {
                provider.detail(MediaId(BiliProvider.ID, "BV1111111111"))
            }
            when (code) {
                -412 -> assertTrue(error is ProviderError.RateLimited, "code=$code 实际 $error")
                -101 -> assertTrue(error is ProviderError.AuthRequired, "code=$code 实际 $error")
                -403 -> assertTrue(error is ProviderError.RegionBlocked, "code=$code 实际 $error")
            }
        }
    }

    @Test
    fun `detail with code zero empty data is upstream changed not not found`() = runTest {
        // code=0 但 data 为空 / 结构缺失：无法确定是下架还是接口降级，不能默认 NotFound（不可重试），
        // 按可重试的上游结构异常处理，避免把临时空响应说成「视频没了」。
        val empty = """{"code":0,"message":"OK","data":null}"""
        val provider = BiliProvider(
            WeftHttp(
                FakeTransport(
                    listOf(
                        finger,
                        nav,
                        "x/web-interface/view" to empty,
                        "x/player/pagelist" to empty,
                    ),
                ),
            ),
        )
        assertFailsWith<ProviderError.UpstreamChanged> {
            provider.detail(MediaId(BiliProvider.ID, "BV1111111111"))
        }
    }
}

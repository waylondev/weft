package dev.waylon.weft.provider.subscription

import dev.waylon.weft.core.model.ProviderError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CmsApiTest {

    private val listBody = """
        {
          "code": 1,
          "page": 1,
          "pagecount": 120,
          "limit": "20",
          "total": 2400,
          "list": [
            {"vod_id": 1001, "vod_name": "测试影片一", "vod_pic": "https://img.example.com/1.jpg",
             "vod_remarks": "更新至12集", "vod_year": "2025", "type_name": "国产剧"},
            {"vod_id": "1002", "vod_name": "没有封面的片子",
             "vod_remarks": "", "vod_year": "", "type_name": "电影"}
          ]
        }
    """.trimIndent()

    @Test
    fun `列表解析保留原始 id 并丢掉空字段`() {
        val page = CmsApi.parseList(listBody)
        assertEquals(2, page.items.size)
        assertEquals(120, page.pageCount)
        assertEquals("1001", page.items[0].id)
        assertEquals("测试影片一", page.items[0].title)
        assertEquals(2025, page.items[0].year)
        assertEquals("更新至12集", page.items[0].remarks)
        assertNull(page.items[1].poster)
        assertNull(page.items[1].year)
    }

    @Test
    fun `列表响应实际是 TVBox 配置时透出配置体而不是当成空列表`() {
        val body = """{"sites":[{"key":"a","name":"甲","type":0,"api":"https://a.example.com/api.php/provide/vod"}]}"""
        val page = CmsApi.parseList(body)
        assertTrue(page.items.isEmpty())
        assertEquals(body, page.configBody)
    }

    @Test
    fun `普通 CMS 列表不携带配置体`() {
        assertNull(CmsApi.parseList(listBody).configBody)
    }

    @Test
    fun `非 JSON 响应按上游变更处理`() {
        val error = runCatching { CmsApi.parseList("<html>502 Bad Gateway</html>") }.exceptionOrNull()
        assertTrue(error != null)
    }

    private val detailBody = """
        {
          "list": [{
            "vod_id": 1001,
            "vod_name": "测试影片一",
            "vod_pic": "https://img.example.com/1.jpg",
            "vod_blurb": "<p>一段  简介</p>",
            "vod_year": "2025",
            "vod_area": "大陆",
            "vod_remarks": "全24集",
            "vod_play_from": "m3u8${'$'}${'$'}${'$'}备用",
            "vod_play_url": "第1集${'$'}https://cdn.example.com/1.m3u8#第2集${'$'}https://cdn.example.com/2.m3u8${'$'}${'$'}${'$'}第1集${'$'}https://backup.example.com/1.mp4"
          }]
        }
    """.trimIndent()

    @Test
    fun `详情按线路拆集并且跨线路连续编号`() {
        val detail = CmsApi.parseDetail(detailBody, "0")
        assertEquals("测试影片一", detail.title)
        assertEquals(2, detail.lines.size)
        assertEquals(listOf("m3u8", "备用"), detail.lines.map { it.from })
        assertEquals(3, detail.episodes.size)
        assertEquals("https://cdn.example.com/1.m3u8", detail.episodes[0].url)
        assertEquals("https://backup.example.com/1.mp4", detail.episodes[2].url)
        assertEquals("一段 简介", detail.summary)
    }

    @Test
    fun `详情解析分类 id 与合全集单条播放串`() {
        // 真机复现：短剧把 52 集合并成一个「合全集」m3u8，末尾带一个空分集分隔符 #。
        // 解析结果应是 1 集（不能伪造 52 个选集），并拿到 type_id 供同分类推荐。
        val detail = CmsApi.parseDetail(
            """
            {"list":[{
              "vod_id":112987,"vod_name":"今岁锦堂春 AI","vod_remarks":"全52集（合全集）",
              "type_id":46,"vod_play_from":"360zy",
              "vod_play_url":"合全集${'$'}https://cdn.example.com/full.m3u8#"
            }]}
            """.trimIndent(),
            "112987",
        )
        assertEquals("46", detail.typeId)
        assertEquals(1, detail.episodes.size)
        assertEquals("合全集", detail.episodes[0].title)
        assertEquals("https://cdn.example.com/full.m3u8", detail.episodes[0].url)
    }

    @Test
    fun `播放串兼容没有名字和混入空段的情况`() {
        val episodes = CmsApi.parsePlayUrl("https://a.example.com/x.m3u8##第2集${'$'}https://a.example.com/y.m3u8#坏的")
        assertEquals(2, episodes.size)
        assertEquals("", episodes[0].title)
        assertEquals("第2集", episodes[1].title)
    }

    @Test
    fun `相对与协议相对地址按站点 origin 补全，无法确定的不臆造`() {
        val base = "https://api.example.com/api.php/provide/vod"
        assertEquals("https://img.example.com/a.jpg", CmsApi.resolveAbsolute(base, "https://img.example.com/a.jpg"))
        assertEquals("https://img.example.com/a.jpg", CmsApi.resolveAbsolute(base, "//img.example.com/a.jpg"))
        assertEquals("https://api.example.com/upload/a.jpg", CmsApi.resolveAbsolute(base, "/upload/a.jpg"))
        assertEquals(
            "http://api.example.com:8080/u/a.jpg",
            CmsApi.resolveAbsolute("http://api.example.com:8080/api", "/u/a.jpg"),
        )
        // 裸相对路径可能相对播放页而非接口目录；mac: 是独立附件协议，缺少站点图片域名，均不臆造。
        assertNull(CmsApi.resolveAbsolute(base, "upload/a.jpg"))
        assertNull(CmsApi.resolveAbsolute(base, "mac:upload/a.jpg"))
        assertNull(CmsApi.resolveAbsolute(base, ""))
        assertNull(CmsApi.resolveAbsolute(base, null))
    }

    @Test
    fun `列表与详情的相对封面和相对播放地址被补全`() {
        val base = "https://api.example.com/api.php/provide/vod"
        val list = CmsApi.parseList(
            """
            {"list":[
              {"vod_id":1,"vod_name":"一","vod_pic":"//img.example.com/1.jpg"},
              {"vod_id":2,"vod_name":"二","vod_pic":"/up/2.jpg"}
            ]}
            """.trimIndent(),
            base,
        )
        assertEquals("https://img.example.com/1.jpg", list.items[0].poster)
        assertEquals("https://api.example.com/up/2.jpg", list.items[1].poster)

        val detail = CmsApi.parseDetail(
            """
            {"list":[{"vod_id":1,"vod_name":"一","vod_pic":"/up/d.jpg",
              "vod_play_from":"m3u8",
              "vod_play_url":"第1集${'$'}//cdn.example.com/1.m3u8#第2集${'$'}/v/2.m3u8"}]}
            """.trimIndent(),
            "1",
            base,
        )
        assertEquals("https://api.example.com/up/d.jpg", detail.poster)
        assertEquals("https://cdn.example.com/1.m3u8", detail.episodes[0].url)
        assertEquals("https://api.example.com/v/2.m3u8", detail.episodes[1].url)
    }

    @Test
    fun `播放串补全时保留集名并丢弃无法解析的地址`() {
        val episodes = CmsApi.parsePlayUrl(
            "第1集${'$'}//cdn.example.com/a.m3u8#第2集${'$'}/v/b.m3u8#坏的",
            "https://api.example.com/api.php/provide/vod",
        )
        assertEquals(2, episodes.size)
        assertEquals("第1集", episodes[0].title)
        assertEquals("https://cdn.example.com/a.m3u8", episodes[0].url)
        assertEquals("第2集", episodes[1].title)
        assertEquals("https://api.example.com/v/b.m3u8", episodes[1].url)
    }

    @Test
    fun `采集地址自带查询串时不会拼坏`() {
        assertEquals(
            "https://x.example.com/api.php/provide/vod?ac=videolist&pg=1",
            CmsApi.buildUrl("https://x.example.com/api.php/provide/vod", listOf("ac" to "videolist", "pg" to "1")),
        )
        assertEquals(
            "https://x.example.com/api.php?a=1&ac=detail&ids=9",
            CmsApi.buildUrl("https://x.example.com/api.php?a=1", listOf("ac" to "detail", "ids" to "9")),
        )
        assertEquals(
            "https://x.example.com/api?ac=videolist&wd=%E6%B5%8B%20%E8%AF%95",
            CmsApi.buildUrl("https://x.example.com/api", listOf("ac" to "videolist", "wd" to "测 试")),
        )
    }

    @Test
    fun `采集端点的 at-xml 输出被规范化为 json`() {
        assertEquals(
            "https://x.example.com/api.php/provide/vod/at/json/?ac=videolist&pg=1",
            CmsApi.buildUrl("https://x.example.com/api.php/provide/vod/at/xml/", listOf("ac" to "videolist", "pg" to "1")),
        )
        assertEquals(
            "https://x.example.com/api.php/provide/vod?at=json&ac=detail&ids=9",
            CmsApi.buildUrl("https://x.example.com/api.php/provide/vod?at=xml", listOf("ac" to "detail", "ids" to "9")),
        )
        // 已是 JSON、或没有 at 格式段时保持原样，不做多余改写。
        assertEquals(
            "https://x.example.com/api.php/provide/vod/at/json?ac=list",
            CmsApi.buildUrl("https://x.example.com/api.php/provide/vod/at/json", listOf("ac" to "list")),
        )
        assertEquals(
            "https://x.example.com/api.php/provide/vod?ac=list",
            CmsApi.buildUrl("https://x.example.com/api.php/provide/vod", listOf("ac" to "list")),
        )
    }

    @Test
    fun `XML 响应给出可操作的格式错误而不是泛化解析失败`() {
        val xml = "<?xml version=\"1.0\"?><rss><list><video><vod_id>1</vod_id></video></list></rss>"
        val error = runCatching { CmsApi.parseList(xml) }.exceptionOrNull()
        assertTrue(error is ProviderError.UpstreamChanged)
        // Throwable.message 是 String?（构造入参非空但未覆盖为属性），这里保留安全调用。
        assertTrue(error.message?.contains("XML") == true)
    }

    // TVBox / 多仓订阅解析（顶层 urls、type 分流、全局 sourceKey、多仓合并、分页决策）
    // 见 SubscriptionParseTest。
}

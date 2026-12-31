package dev.waylon.weft.provider.subscription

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
    fun `播放串兼容没有名字和混入空段的情况`() {
        val episodes = CmsApi.parsePlayUrl("https://a.example.com/x.m3u8##第2集${'$'}https://a.example.com/y.m3u8#坏的")
        assertEquals(2, episodes.size)
        assertEquals("", episodes[0].title)
        assertEquals("第2集", episodes[1].title)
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
    fun `TVBox 订阅只保留 CMS 类站点`() {
        val body = """
            {"sites":[
              {"key":"a","name":"站点甲","type":0,"api":"https://a.example.com/api.php/provide/vod"},
              {"key":"b","name":"站点乙","type":1,"api":"csp_AppYsV2","disabled":0},
              {"key":"c","name":"站点丙","type":0,"api":"https://c.example.com/api.php/provide/vod","disabled":1}
            ]}
        """.trimIndent()
        val sources = CmsApi.parseSubscription(body)
        assertEquals(1, sources.size)
        assertEquals("a", sources[0].key)
        assertEquals("站点甲", sources[0].name)
    }
}

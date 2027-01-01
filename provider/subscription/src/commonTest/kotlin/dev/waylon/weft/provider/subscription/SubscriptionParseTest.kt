package dev.waylon.weft.provider.subscription

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SubscriptionParseTest {

    @Test
    fun `单层 sites 按 type 分流并统计跳过原因`() {
        val body = """
        {"sites":[
          {"key":"a","name":"甲","type":0,"api":"https://a.example.com/api.php/provide/vod"},
          {"key":"b","name":"乙","type":1,"api":"https://b.example.com/api.php/provide/vod/at/xml"},
          {"key":"c","name":"丙","type":3,"api":"csp_AppYsV2"},
          {"key":"d","name":"丁","type":4,"api":"csp_Python"},
          {"key":"e","name":"戊","type":0,"api":"csp_Another"},
          {"key":"f","name":"己","type":0,"api":"https://f.example.com/api.php/provide/vod","disabled":1},
          {"key":"g","name":"庚","type":0,"api":"https://g.example.com/other"},
          {"type":0,"api":"https://h.example.com/api.php/provide/vod"}
        ]}
        """.trimIndent()

        val parsed = SubscriptionParse.parse(body)

        assertEquals(1, parsed.sites.size)
        assertEquals("a", parsed.sites[0].key)
        assertEquals(1, parsed.skipped.xml)
        // c/d 为 type=3/4，e 为 csp_ 前缀爬虫，均不下载、不执行。
        assertEquals(3, parsed.skipped.jsPython)
        assertEquals(1, parsed.skipped.disabled)
        // g 不是 CMS 地址；h 缺 key 且缺 name。
        assertEquals(2, parsed.skipped.invalid)
        assertTrue(parsed.childUrls.isEmpty())
    }

    @Test
    fun `顶层 urls 兼容字符串与对象并去重过滤`() {
        val body = """
        {"urls":[
          "https://a.json",
          {"url":"https://b.json","name":"乙仓"},
          {"href":"https://c.json"},
          "https://a.json",
          "not-http"
        ]}
        """.trimIndent()

        assertEquals(
            listOf("https://a.json", "https://b.json", "https://c.json"),
            SubscriptionParse.parse(body).childUrls,
        )
    }

    @Test
    fun `urls 与 sites 并存且非 JSON 安全返回空`() {
        val both = SubscriptionParse.parse(
            """{"urls":["https://x.json"],"sites":[
              {"key":"s","name":"S","type":0,"api":"https://s.example.com/api.php/provide/vod"}
            ]}""".trimIndent(),
        )
        assertEquals(1, both.sites.size)
        assertEquals(listOf("https://x.json"), both.childUrls)

        val bad = SubscriptionParse.parse("<html>502 Bad Gateway</html>")
        assertTrue(bad.sites.isEmpty())
        assertTrue(bad.childUrls.isEmpty())
        assertEquals(0, bad.skipped.total)
    }

    @Test
    fun `多仓同名 site key 生成全局唯一 key 并去重`() {
        val root = ParsedSubscription(
            sites = listOf(RawSite("a", "甲-根", "https://r.example.com/api.php/provide/vod", 0)),
            childUrls = emptyList(),
            skipped = SubscriptionSkipped(),
        )
        val child = ParsedSubscription(
            sites = listOf(
                RawSite("a", "甲-子仓", "https://c.example.com/api.php/provide/vod", 0),
                RawSite("b", "乙", "https://c2.example.com/api.php/provide/vod", 0),
                RawSite("a", "甲-子仓重复", "https://c.example.com/api.php/provide/vod", 0),
            ),
            childUrls = emptyList(),
            skipped = SubscriptionSkipped(jsPython = 1),
        )

        val merged = SubscriptionParse.mergeSources(
            listOf(
                RepoSites("root", root),
                RepoSites("c1", child), // 同仓内重复 site.key 由全局 key 去重
                RepoSites("c2", null),  // 子仓拉取失败
            ),
        )

        assertEquals(3, merged.sources.size)
        val keys = merged.sources.map { it.key }
        assertEquals(keys.size, keys.toSet().size)
        assertTrue(keys.all { !it.contains("|") })

        // 两个同名 key="a" 分属根仓与子仓，全局 key 必须不同，避免 MediaId / 去重碰撞。
        val aKeys = merged.sources.filter { it.name.startsWith("甲") }.map { it.key }
        assertEquals(2, aKeys.size)
        assertTrue(aKeys[0] != aKeys[1])

        assertEquals(1, merged.skipped.jsPython)
        assertEquals(1, merged.failedRepos)
    }

    @Test
    fun `全局 key 稳定且仓前缀生效，repoToken 清洗分隔符`() {
        val k1 = SubscriptionParse.globalKey("root", "a")
        val k2 = SubscriptionParse.globalKey("root", "a")
        val k3 = SubscriptionParse.globalKey("c1", "a")
        assertEquals(k1, k2)
        assertTrue(k1 != k3)
        assertEquals("a-b", SubscriptionParse.repoToken("a|b"))
    }

    @Test
    fun `searchable 能力位仅显式关闭才不参与搜索且透传到合并源`() {
        val body = """
        {"sites":[
          {"key":"a","name":"缺省","type":0,"api":"https://a.example.com/api.php/provide/vod"},
          {"key":"b","name":"数字关","type":0,"api":"https://b.example.com/api.php/provide/vod","searchable":0},
          {"key":"c","name":"布尔关","type":0,"api":"https://c.example.com/api.php/provide/vod","searchable":false},
          {"key":"d","name":"字符串关","type":0,"api":"https://d.example.com/api.php/provide/vod","searchable":"0"},
          {"key":"e","name":"数字开","type":0,"api":"https://e.example.com/api.php/provide/vod","searchable":1},
          {"key":"f","name":"布尔开","type":0,"api":"https://f.example.com/api.php/provide/vod","searchable":true}
        ]}
        """.trimIndent()

        val parsed = SubscriptionParse.parse(body)
        assertEquals(
            listOf(true, false, false, false, true, true),
            parsed.sites.map { it.searchable },
        )

        val merged = SubscriptionParse.mergeSources(listOf(RepoSites("root", parsed)))
        assertEquals(
            listOf(true, false, false, false, true, true),
            merged.sources.map { it.searchable },
        )
    }

    @Test
    fun `looksLikeCmsList 区分 CMS 响应与订阅配置`() {
        assertTrue(SubscriptionParse.looksLikeCmsList("""{"code":1,"list":[{"vod_id":1}]}"""))
        assertFalse(SubscriptionParse.looksLikeCmsList("""{"sites":[],"urls":[]}"""))
        assertFalse(SubscriptionParse.looksLikeCmsList("<html>x</html>"))
    }

    @Test
    fun `CMS 分页决策：pagecount 优先，缺失时满页试探短页判底`() {
        assertEquals(2, CmsApi.cmsNextPage(page = 1, pageCount = 3, returned = 24, pageSize = 24))
        assertNull(CmsApi.cmsNextPage(page = 3, pageCount = 3, returned = 24, pageSize = 24))

        // 服务端不回总页数，按回显页大小 20 判断满页。
        assertEquals(2, CmsApi.cmsNextPage(page = 1, pageCount = 0, returned = 20, pageSize = 20))
        assertNull(CmsApi.cmsNextPage(page = 1, pageCount = 0, returned = 12, pageSize = 20))
        assertNull(CmsApi.cmsNextPage(page = 2, pageCount = 0, returned = 0, pageSize = 20))

        // 回显 limit 缺失时用兜底页大小 24。
        assertEquals(2, CmsApi.cmsNextPage(page = 1, pageCount = 0, returned = 24, pageSize = 0))
        assertNull(CmsApi.cmsNextPage(page = 1, pageCount = 0, returned = 20, pageSize = 0))
    }
}

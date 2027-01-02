package dev.waylon.weft.provider.subscription

import dev.waylon.weft.core.model.ProviderError
import dev.waylon.weft.core.network.HttpTransport
import dev.waylon.weft.core.network.TransportRequest
import dev.waylon.weft.core.network.TransportResponse
import dev.waylon.weft.core.network.WeftHttp
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 订阅类型"后缀误判"的运行时自愈：无 `.json` 后缀的 TVBox 地址添加时被记成 CMS，
 * 首次列表 / 搜索响应其实是订阅配置，provider 必须复用该响应升级为多站聚合，
 * 并通过 [SubscriptionProvider] 的回调把正确类型持久化，而不是返回空页。
 */
private fun cmsList(name: String) = """
    {"code":1,"page":1,"pagecount":1,"limit":24,"list":[
      {"vod_id":"$name-1","vod_name":"$name 影片","vod_pic":"","vod_remarks":"",
       "vod_year":"2026","type_name":"电影"}
    ]}
""".trimIndent()

class SubscriptionProviderTest {

    private val subUrl = "https://sub.example.com/no-suffix"
    private val siteA = "https://a.example.com/api.php/provide/vod/"
    private val siteB = "https://b.example.com/api.php/provide/vod/"

    private val configBody = """
        {"sites":[
          {"key":"a","name":"甲站","type":0,"api":"$siteA","searchable":1},
          {"key":"b","name":"乙站","type":0,"api":"$siteB","searchable":1}
        ]}
    """.trimIndent()

    private class FakeTransport(private val subBody: String) : HttpTransport {
        val urls = mutableListOf<String>()

        override suspend fun execute(request: TransportRequest): TransportResponse {
            urls += request.url
            val body = when {
                request.url.startsWith("https://sub.example.com/") -> subBody
                request.url.startsWith("https://a.example.com/") -> cmsList("甲")
                request.url.startsWith("https://b.example.com/") -> cmsList("乙")
                else -> """{"list":[]}"""
            }
            return TransportResponse(status = 200, bytes = body.encodeToByteArray())
        }
    }

    private fun provider(
        transport: FakeTransport,
        kind: SubscriptionKind = SubscriptionKind.CMS,
        corrected: MutableList<Pair<String, SubscriptionKind>> = mutableListOf(),
    ): SubscriptionProvider {
        val config = SubscriptionRef(id = "sub1", name = "无后缀订阅", url = subUrl, kind = kind)
        return SubscriptionProvider(
            subscriptions = { listOf(config) },
            http = WeftHttp(transport),
            clock = { 1_000L },
            onKindCorrected = { id, k -> corrected += id to k },
        )
    }

    @Test
    fun `CMS 类型的无后缀地址返回 TVBox 配置时升级为多站聚合并校正类型`() = runTest {
        val fake = FakeTransport(configBody)
        val corrected = mutableListOf<Pair<String, SubscriptionKind>>()
        val p = provider(fake, corrected = corrected)

        val page = p.section("sub1", 1)

        val items = page!!.items
        assertEquals(2, items.size)
        assertTrue(items.any { it.title == "甲 影片" })
        assertTrue(items.any { it.title == "乙 影片" })
        assertEquals(listOf("sub1" to SubscriptionKind.TVBOX_JSON), corrected)
        // 根配置随首次 CMS 列表请求拿到一次；升级后不重复拉根，两个真实子站各请求一次。
        assertEquals(1, fake.urls.count { it.startsWith("https://sub.example.com/") })
        assertTrue(fake.urls.any { it.startsWith("https://a.example.com/") })
        assertTrue(fake.urls.any { it.startsWith("https://b.example.com/") })
    }

    @Test
    fun `搜索遇到订阅配置响应时升级并对真实子站重搜`() = runTest {
        val fake = FakeTransport(configBody)
        val corrected = mutableListOf<Pair<String, SubscriptionKind>>()
        val p = provider(fake, corrected = corrected)

        val page = p.search("ab", 1)

        assertEquals(2, page.items.size)
        assertEquals(1, corrected.size)
        // 首次搜索打在订阅地址（响应是配置），升级后对 a/b 各发一次带 wd 的搜索。
        assertTrue(fake.urls.first { it.startsWith("https://sub.example.com/") }.contains("wd=ab"))
        assertTrue(fake.urls.any { it.startsWith("https://a.example.com/") && it.contains("wd=ab") })
        assertTrue(fake.urls.any { it.startsWith("https://b.example.com/") && it.contains("wd=ab") })
    }

    @Test
    fun `普通 CMS 响应保持单站分页且不触发类型校正`() = runTest {
        val cmsBody = """
            {"code":1,"page":1,"pagecount":2,"limit":24,"list":[
              {"vod_id":"1","vod_name":"单片","vod_pic":"","vod_remarks":"",
               "vod_year":"2026","type_name":"电影"}
            ]}
        """.trimIndent()
        val fake = FakeTransport(cmsBody)
        val corrected = mutableListOf<Pair<String, SubscriptionKind>>()
        val p = provider(fake, corrected = corrected)

        val page = p.section("sub1", 1)

        assertEquals(1, page?.items?.size)
        assertEquals(2, page?.nextPage)
        assertTrue(corrected.isEmpty())
        // 普通 CMS 只请求这一个采集地址，不会去碰任何子站。
        assertEquals(1, fake.urls.size)
        assertTrue(fake.urls.single().startsWith("https://sub.example.com/"))
    }

    @Test
    fun `TVBOX 类型直接拉根配置展开且根请求不带 CMS 查询参数`() = runTest {
        val fake = FakeTransport(configBody)
        val p = provider(fake, kind = SubscriptionKind.TVBOX_JSON)

        val page = p.section("sub1", 1)

        assertEquals(2, page?.items?.size)
        val rootRequest = fake.urls.first { it.startsWith("https://sub.example.com/") }
        assertFalse(rootRequest.contains("ac=videolist"))
        assertTrue(fake.urls.any { it.startsWith("https://a.example.com/") })
        assertTrue(fake.urls.any { it.startsWith("https://b.example.com/") })
    }

    @Test
    fun `升级后配置没有可播放站点时给不支持引导且仍校正类型`() = runTest {
        // 典型：无后缀地址其实是 TVBox 配置，但 sites 全是爬虫 / XML / 停用站，展开后没有可播放源。
        val fake = FakeTransport("""{"sites":[]}""")
        val corrected = mutableListOf<Pair<String, SubscriptionKind>>()
        val p = provider(fake, corrected = corrected)

        val ex = assertFailsWith<ProviderError.Unsupported> { p.section("sub1", 1) }
        assertTrue(!ex.userMessage.isNullOrBlank())
        // 地址确实是订阅配置，类型校正照常落盘；只是没有可播放站点。
        assertEquals(listOf("sub1" to SubscriptionKind.TVBOX_JSON), corrected)
        // 根配置只随首次 CMS 请求拿一次，没有可展开子站，不产生额外请求。
        assertEquals(1, fake.urls.size)
    }
}

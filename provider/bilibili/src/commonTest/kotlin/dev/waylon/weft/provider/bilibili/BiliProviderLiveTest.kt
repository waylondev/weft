package dev.waylon.weft.provider.bilibili

import dev.waylon.weft.core.model.Container
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.ProviderError
import dev.waylon.weft.core.model.Quality
import dev.waylon.weft.core.network.HttpTransport
import dev.waylon.weft.core.network.TransportRequest
import dev.waylon.weft.core.network.TransportResponse
import dev.waylon.weft.core.network.WeftHttp
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * 直播在 Provider 层的接线：id 形态、详情、取流、以及"没开播"与"失败"的分界。
 *
 * 用假传输而不是真网络，是因为这里要固定的是**接线**：真机验证前必须在 CI 里证明
 * `live:{roomId}` 这条 id 能一路走到一条带 Referer 的 HLS 地址，且不影响普通视频。
 */
class BiliProviderLiveTest {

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

    private fun provider(transport: FakeTransport) = BiliProvider(WeftHttp(transport))

    private val finger = "x/frontend/finger/spi" to """{"code":0,"data":{"b_3":"b3","b_4":"b4"}}"""

    @Test
    fun `home exposes a live section with live badges`(): Unit = runTest {
        val transport = FakeTransport(
            listOf(
                finger,
                "xlive/web-interface/v1/index/getList" to resource("live_list_sample.json"),
            ),
        )
        val sections = provider(transport).home()
        val live = sections.firstOrNull { it.key == "live" }
        requireNotNull(live)
        assertTrue(live.items.isNotEmpty())
        assertTrue(live.items.all { it.live }, "直播分区的卡片必须带 live 标记")
        assertTrue(live.items.all { it.id.value.startsWith(BiliProvider.LIVE_PREFIX) })
        assertTrue(live.items.all { it.badge == "直播" })
    }

    @Test
    fun `live detail is live and its episode keeps the live prefix`(): Unit = runTest {
        val transport = FakeTransport(
            listOf(finger, "xlive/web-interface/v1/index/getList" to resource("live_list_sample.json")),
        )
        val p = provider(transport)
        // 先过一遍首页，让房间信息进缓存（真实使用路径就是这样）
        val roomId = p.home().first { it.key == "live" }.items.first().id.value
            .removePrefix(BiliProvider.LIVE_PREFIX)
        val detail = p.detail(MediaId(BiliProvider.ID, "${BiliProvider.LIVE_PREFIX}$roomId"))
        assertTrue(detail.isLive)
        assertTrue(detail.title.isNotBlank() && !detail.title.startsWith("直播间"), "缓存命中应拿到真实标题")
        assertEquals("${BiliProvider.LIVE_PREFIX}$roomId", detail.playableId, "episode id 必须保留 live: 前缀，否则 resolve 会走错分支")
        // summary 里应带上主播/在线数，不然详情页只有一行标题
        assertTrue(detail.summary.orEmpty().contains("在线"))
    }

    @Test
    fun `uncached live room still opens with a placeholder title`(): Unit = runTest {
        val transport = FakeTransport(emptyList())
        // 从"我的收藏"直接进直播（没走过首页）也要能打开，不能白屏
        val detail = provider(transport).detail(MediaId(BiliProvider.ID, "${BiliProvider.LIVE_PREFIX}21654762"))
        assertTrue(detail.isLive)
        assertEquals("直播间 21654762", detail.title)
        assertTrue(transport.calls.isEmpty(), "没有缓存时不该为了标题去打 -352 敏感接口")
    }

    @Test
    fun `live resolve returns an hls candidate with referer header`(): Unit = runTest {
        val transport = FakeTransport(
            listOf(
                finger,
                "getRoomPlayInfo" to resource("live_stream_sample.json"),
            ),
        )
        val spec = provider(transport).resolve(
            MediaId(BiliProvider.ID, "${BiliProvider.LIVE_PREFIX}21654762"),
            Quality.AUTO,
        )
        assertTrue(spec.isLive)
        assertEquals(1, spec.candidates.size)
        val candidate = spec.candidates.single()
        assertEquals(Container.HLS, candidate.container)
        assertTrue(candidate.url.startsWith("https://"))
        // CDN 无 Referer 直接 403，这个头丢了就是线上必崩
        assertEquals("https://www.bilibili.com/", candidate.headers["Referer"])
        val request = transport.calls.first { it.url.contains("getRoomPlayInfo") }
        assertEquals("https://live.bilibili.com/", request.headers["Referer"])
    }

    @Test
    fun `offline room is reported as not found, not as a network failure`(): Unit = runTest {
        val offline = resource("live_stream_sample.json")
            .replace(Regex("\"live_status\"\\s*:\\s*1"), "\"live_status\": 0")
        val transport = FakeTransport(listOf(finger, "getRoomPlayInfo" to offline))
        val error = assertFailsWith<ProviderError.NotFound> {
            provider(transport).resolve(MediaId(BiliProvider.ID, "${BiliProvider.LIVE_PREFIX}123"), Quality.AUTO)
        }
        assertTrue(error.message.orEmpty().contains("未开播"))
    }

    @Test
    fun `bad live id is rejected before any request`(): Unit = runTest {
        val transport = FakeTransport(emptyList())
        assertFailsWith<ProviderError.NotFound> {
            provider(transport).detail(MediaId(BiliProvider.ID, "${BiliProvider.LIVE_PREFIX}abc"))
        }
        assertTrue(transport.calls.isEmpty())
    }
}

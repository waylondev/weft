package dev.waylon.weft.provider.bilibili

import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.network.HttpTransport
import dev.waylon.weft.core.network.TransportRequest
import dev.waylon.weft.core.network.TransportResponse
import dev.waylon.weft.core.network.WeftHttp
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 相关推荐。夹具是线上真实响应（`archive/related`，一次 40 条被稿成 6 条）。
 *
 * 这条链路的两个坑都由测试兜住：响应是**数组**而不是 `data.list`；
 * 结果里可能出现当前视频自己（B 站确实会推），必须剔掉否则详情页会出现"看自己"。
 */
class BiliRelatedTest {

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

    @Test
    fun `related list is parsed from a plain array`(): Unit = runTest {
        val transport = FakeTransport(
            listOf(
                "x/frontend/finger/spi" to """{"code":0,"data":{"b_3":"b3","b_4":"b4"}}""",
                "archive/related" to resource("related_sample.json"),
            ),
        )
        val items = BiliProvider(WeftHttp(transport)).relatedPage(MediaId(BiliProvider.ID, "BV1XQmmzfEhr")).items
        assertEquals(6, items.size, "夹具里 6 条全要")
        val first = items.first()
        assertTrue(first.id.value.startsWith("BV"), "必须是 bvid：${first.id.value}")
        assertTrue(first.title.isNotBlank())
        assertTrue(first.posterUrl.orEmpty().startsWith("https://"), "封面升级成 https")
        assertTrue((first.durationMs ?: 0) > 0, "时长用于卡片上的角标")
        // 作者 / 播放量走结构化字段，由卡片统一排版；不再拼进 subtitle。
        assertTrue(
            first.author?.isNotBlank() == true || (first.views ?: 0L) > 0,
            "作者或播放量应被解析出来，实际 author=${first.author} views=${first.views}",
        )
    }

    @Test
    fun `related never returns the video itself`(): Unit = runTest {
        val transport = FakeTransport(
            listOf(
                "x/frontend/finger/spi" to """{"code":0,"data":{"b_3":"b3","b_4":"b4"}}""",
                "archive/related" to resource("related_sample.json"),
            ),
        )
        val items = BiliProvider(WeftHttp(transport)).relatedPage(MediaId(BiliProvider.ID, "BV1XQmmzfEhr")).items
        assertTrue(items.none { it.id.value == "BV1XQmmzfEhr" })
    }

    @Test
    fun `live room has no related list and sends no request`(): Unit = runTest {
        val transport = FakeTransport(emptyList())
        val items = BiliProvider(WeftHttp(transport))
            .relatedPage(MediaId(BiliProvider.ID, "${BiliProvider.LIVE_PREFIX}12345")).items
        assertTrue(items.isEmpty())
        assertTrue(transport.calls.isEmpty(), "直播不该去问视频相关推荐接口")
    }

    @Test
    fun `upstream refusal degrades to empty instead of throwing`(): Unit = runTest {
        val transport = FakeTransport(
            listOf("archive/related" to """{"code":-412,"message":"请求被拦截"}"""),
        )
        val items = BiliProvider(WeftHttp(transport)).relatedPage(MediaId(BiliProvider.ID, "BV1XQmmzfEhr")).items
        assertTrue(items.isEmpty(), "相关推荐失败不能炸详情页")
    }
}

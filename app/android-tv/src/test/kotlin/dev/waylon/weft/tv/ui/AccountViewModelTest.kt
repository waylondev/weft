package dev.waylon.weft.tv.ui

import dev.waylon.weft.core.network.HttpTransport
import dev.waylon.weft.core.network.TransportRequest
import dev.waylon.weft.core.network.TransportResponse
import dev.waylon.weft.core.network.WeftHttp
import dev.waylon.weft.core.store.WeftStore
import dev.waylon.weft.provider.bilibili.BiliProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okio.Path.Companion.toPath
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 扫码登录的状态机。
 *
 * 电视端没有键盘，扫码是唯一的授权方式，所以这条链路不能靠"上真机试一下"：
 * 四态（待扫 / 已扫 / 过期 / 成功）各自的落点、成功之后 cookie 落盘、
 * 以及"存着的 cookie 已经失效"这个最常见的情况，都必须在 CI 里可复现。
 */
class AccountViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    /** 按 URL 路由 + poll 的可重复响应模拟手机端动作。 */
    private class FakeTransport(
        private val pollAnswers: List<String>,
        private val navBody: String = """{"code":0,"data":{"mid":9527,"uname":"老王","face":"http://x/y.jpg"}}""",
    ) : HttpTransport {
        private var pollIndex = 0
        var pollCalls = 0

        override suspend fun execute(request: TransportRequest): TransportResponse {
            val url = request.url
            val body = when {
                url.contains("x/frontend/finger/spi") ->
                    """{"code":0,"data":{"b_3":"b3","b_4":"b4"}}"""
                url.contains("qrcode/generate") ->
                    """{"code":0,"data":{"url":"https://account.bilibili.com/scan?qrcode_key=KEY123","qrcode_key":"KEY123"}}"""
                url.contains("qrcode/poll") -> {
                    pollCalls++
                    pollAnswers.getOrElse(pollIndex++) { pollAnswers.lastOrNull().orEmpty() }
                }
                url.contains("x/web-interface/nav") -> navBody
                else -> return TransportResponse(404, ByteArray(0))
            }
            return TransportResponse(200, body.encodeToByteArray())
        }
    }

    private fun store() = WeftStore(
        "/tmp/weft-account-test-${Random.nextLong()}".toPath(),
        nowMs = { 9_000L },
    )

    private fun vm(transport: FakeTransport, store: WeftStore = store()): Pair<AccountViewModel, WeftStore> {
        val bili = BiliProvider(WeftHttp(transport))
        return AccountViewModel(store, bili) to store
    }

    private val scanned = """{"code":0,"data":{"code":86090,"message":"已扫码"}}"""
    private val expired = """{"code":0,"data":{"code":86038,"message":"二维码已失效"}}"""
    private val waiting = """{"code":0,"data":{"code":86101,"message":"未扫码"}}"""

    private val confirmed = """
        {"code":0,"data":{"code":0,"message":"0","url":
        "https://passport.biligame.com/crossDomain?DedeUserID=9527&DedeUserID__ckMd5=aa&SESSDATA=ss%3Ddd&bili_jct=jj"}}
    """.trimIndent()

    @Test
    fun `fresh entry asks for a qr code`() = runTest(dispatcher) {
        val (viewModel, _) = vm(FakeTransport(listOf(waiting)))
        // 只推进到第一次轮询之后：再往后就是 3 分钟超时，那时二维码本来就会被撤掉
        advanceTimeBy(3_000)

        val state = viewModel.state.value
        assertTrue(state.qrContent != null, "二维码内容为空，status=${state.status}")
        assertTrue(state.qrContent!!.contains("KEY123"))
        assertTrue(state.status.contains("扫"))
        assertNull(state.user)
    }

    @Test
    fun `scanning then confirming ends logged in and persists the cookie`() = runTest(dispatcher) {
        val (viewModel, store) = vm(FakeTransport(listOf(scanned, confirmed)))
        advanceTimeBy(5_000)

        val state = viewModel.state.value
        assertTrue(state.loggedIn, "确认之后要立刻进入已登录态，status=${state.status}")
        assertEquals("老王", state.user?.name)
        assertEquals(9527, state.user?.mid)
        assertTrue(state.status.contains("老王"), "状态行要直接说清登成了谁，status=${state.status}")
        // 头像必须升级 https，否则电视上被明文拦截
        assertEquals("https://x/y.jpg", state.user?.face)

        val saved = store.settings.value.providerSessions["bili"]
        assertNotNull(saved, "cookie 必须落盘，否则每次开机都要重扫")
        assertTrue(saved.contains("SESSDATA"), "实际存的应该是 cookie 串：$saved")
    }

    @Test
    fun `expired qr code is replaced automatically with a fresh one`() = runTest(dispatcher) {
        // 第一张过期 -> 自动换新（第二张继续等待）
        val (viewModel, _) = vm(FakeTransport(listOf(expired, waiting)))
        advanceTimeBy(3_000)

        val state = viewModel.state.value
        assertTrue(state.status.contains("过期"), "要告诉用户上一张为什么没扫上，status=${state.status}")
        assertTrue(state.qrContent != null, "过期后必须立刻换一张新码，不能让用户对着死码扫")
        assertTrue(state.qrContent!!.contains("KEY123"))
        assertTrue(!state.loggedIn)
    }

    @Test
    fun `a second expiry in a row stops auto refresh and asks for a manual retry`() = runTest(dispatcher) {
        // 连续两张都过期：不再无限换码，明确让用户点按钮
        val (viewModel, _) = vm(FakeTransport(listOf(expired, expired)))
        advanceTimeBy(5_000)

        val state = viewModel.state.value
        assertNull(state.qrContent, "自动换过一次还过期，就停下来等用户点按钮")
        assertTrue(state.status.contains("重新获取"), "status=${state.status}")
        assertTrue(!state.loggedIn)
    }

    @Test
    fun `a saved but dead cookie is dropped and the user is sent back to scanning`() = runTest(dispatcher) {
        val store = store()
        store.load()
        store.setProviderSession("bili", "SESSDATA=stale; bili_jct=j; DedeUserID=1")

        // nav 返回未登录：这是 cookie 过期的真实表现
        val (viewModel, storeUsed) = vm(
            FakeTransport(listOf(waiting), navBody = """{"code":-101,"data":{"isLogin":false}}"""),
            store,
        )
        advanceTimeBy(3_000)

        val state = viewModel.state.value
        assertTrue(!state.loggedIn)
        assertTrue(state.qrContent != null, "失效后要直接给新码，status=${state.status}")
        assertNull(storeUsed.settings.value.providerSessions["bili"], "失效的 cookie 必须清掉，否则永远解不开")
    }

    @Test
    fun `logging out clears both memory and disk then reissues a code`() = runTest(dispatcher) {
        val (viewModel, store) = vm(FakeTransport(listOf(scanned, confirmed)))
        advanceTimeBy(5_000)
        assertTrue(viewModel.state.value.loggedIn)

        viewModel.logout()
        advanceTimeBy(200)

        assertTrue(!viewModel.state.value.loggedIn)
        assertNull(store.settings.value.providerSessions["bili"], "退出登录必须把 cookie 从盘上删掉")
        assertTrue(viewModel.state.value.qrContent != null, "退出后马上能重新扫")
    }

    @Test
    fun `qr generation failure is reported instead of spinning forever`() = runTest(dispatcher) {
        val transport = object : HttpTransport {
            override suspend fun execute(request: TransportRequest) =
                TransportResponse(500, ByteArray(0))
        }
        val (viewModel, _) = vm(FakeTransport(listOf(waiting)))
        // 用一个总是失败的传输覆盖掉：这里验证的是「拿不到码要停在一个明确状态」
        val failing = AccountViewModel(store(), BiliProvider(WeftHttp(transport)))
        // 传输层对 5xx 会重试并退避，把时间给够再断言，避免"还没跑完就说它没停"
        advanceTimeBy(30_000)

        assertTrue(!failing.state.value.generating)
        assertTrue(failing.state.value.status.contains("失败") || failing.state.value.status.contains("异常"))
        assertTrue(!viewModel.state.value.generating, "对照组也要停下来")
    }
}

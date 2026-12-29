package dev.waylon.weft.tv.ui

import dev.waylon.weft.core.provider.AccountProvider
import dev.waylon.weft.core.store.WeftStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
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
 * 四态（待扫 / 已扫 / 过期 / 成功）各自的落点、成功之后凭证落盘、
 * 以及"存着的凭证已经失效"这个最常见的情况，都必须在 CI 里可复现。
 *
 * 测试只对着 [AccountProvider] 这个中立接口写：宿主已经不认识任何具体源，
 * 测试也不该认识——否则"加一个有账号的源要改宿主"这条约束就没有守卫。
 */
class AccountViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    /** 依次吐出预置结局的登录源；失败模式用 [ticketFails] / [me] 控制。 */
    private class FakeAccount(
        private val pollAnswers: List<AccountProvider.QrState>,
        private val me: AccountProvider.User? = AccountProvider.User("9527", "老王", "https://x/y.jpg"),
        private val ticketFails: Boolean = false,
    ) : AccountProvider {
        override val id = ID
        var session: String? = null
        var cleared = 0
        private var pollIndex = 0

        override fun restoreSession(session: String) {
            this.session = session
        }

        override fun clearSession() {
            session = null
            cleared++
        }

        override suspend fun me(): AccountProvider.User? = if (session.isNullOrBlank()) null else me

        override suspend fun qrTicket(): AccountProvider.QrTicket {
            if (ticketFails) error("网络异常")
            return AccountProvider.QrTicket("https://account.bilibili.com/scan?qrcode_key=KEY123", "KEY123")
        }

        override suspend fun qrPoll(key: String): AccountProvider.QrState =
            pollAnswers.getOrElse(pollIndex++) { pollAnswers.last() }

        override fun onSessionRefreshed(block: (String) -> Unit) = Unit

        companion object {
            const val ID = "bili"
        }
    }

    private fun store() = WeftStore(
        "/tmp/weft-account-test-${Random.nextLong()}".toPath(),
        nowMs = { 9_000L },
    )

    private fun vm(account: FakeAccount, store: WeftStore = store()): Pair<AccountViewModel, WeftStore> =
        AccountViewModel(store, account, providerName = "哔哩哔哩") to store

    private val confirmed = AccountProvider.QrState.Confirmed("SESSDATA=ss; bili_jct=jj; DedeUserID=9527")

    @Test
    fun `fresh entry asks for a qr code`() = runTest(dispatcher) {
        val (viewModel, _) = vm(FakeAccount(listOf(AccountProvider.QrState.Waiting)))
        // 只推进到第一次轮询之后：再往后就是 3 分钟超时，那时二维码本来就会被撤掉
        advanceTimeBy(3_000)

        val state = viewModel.state.value
        assertTrue(state.qrContent != null, "二维码内容为空，status=${state.status}")
        assertTrue(state.qrContent!!.contains("KEY123"))
        assertTrue(state.status.contains("扫"))
        assertNull(state.user)
    }

    @Test
    fun `scanning then confirming ends logged in and persists the session`() = runTest(dispatcher) {
        val (viewModel, store) = vm(FakeAccount(listOf(AccountProvider.QrState.Scanned, confirmed)))
        advanceTimeBy(5_000)

        val state = viewModel.state.value
        assertTrue(state.loggedIn, "确认之后要立刻进入已登录态，status=${state.status}")
        assertEquals("老王", state.user?.name)
        assertEquals("9527", state.user?.id)
        assertTrue(state.status.contains("老王"), "状态行要直接说清登成了谁，status=${state.status}")

        val saved = store.settings.value.providerSessions[FakeAccount.ID]
        assertNotNull(saved, "凭证必须落盘，否则每次开机都要重扫")
        assertTrue(saved.contains("SESSDATA"), "实际存的应该是凭证串：$saved")
    }

    @Test
    fun `expired qr code is replaced automatically with a fresh one`() = runTest(dispatcher) {
        // 第一张过期 -> 自动换新（第二张继续等待）
        val (viewModel, _) = vm(
            FakeAccount(listOf(AccountProvider.QrState.Expired, AccountProvider.QrState.Waiting)),
        )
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
        val (viewModel, _) = vm(
            FakeAccount(listOf(AccountProvider.QrState.Expired, AccountProvider.QrState.Expired)),
        )
        advanceTimeBy(5_000)

        val state = viewModel.state.value
        assertNull(state.qrContent, "自动换过一次还过期，就停下来等用户点按钮")
        assertTrue(state.status.contains("重新获取"), "status=${state.status}")
        assertTrue(!state.loggedIn)
    }

    @Test
    fun `confirmed without a session asks for one more scan instead of claiming expiry`() = runTest(dispatcher) {
        // 手机点了确认，但上游没把凭证带回来：不能谎报"二维码过期"
        val (viewModel, store) = vm(
            FakeAccount(listOf(AccountProvider.QrState.ConfirmedWithoutSession)),
        )
        advanceTimeBy(5_000)

        val state = viewModel.state.value
        assertTrue(!state.loggedIn)
        assertTrue(state.status.contains("凭证"), "status=${state.status}")
        assertNull(store.settings.value.providerSessions[FakeAccount.ID])
    }

    @Test
    fun `a saved but dead session is dropped and the user is sent back to scanning`() = runTest(dispatcher) {
        val store = store()
        store.load()
        store.setProviderSession(FakeAccount.ID, "SESSDATA=stale; bili_jct=j; DedeUserID=1")

        // 存着的凭证换不出登录态：这是凭证过期的真实表现
        val account = FakeAccount(listOf(AccountProvider.QrState.Waiting), me = null)
        val (viewModel, storeUsed) = vm(account, store)
        advanceTimeBy(3_000)

        val state = viewModel.state.value
        assertTrue(!state.loggedIn)
        assertTrue(state.qrContent != null, "失效后要直接给新码，status=${state.status}")
        assertNull(storeUsed.settings.value.providerSessions[FakeAccount.ID], "失效的凭证必须清掉，否则永远解不开")
        assertEquals(1, account.cleared)
    }

    @Test
    fun `logging out clears both memory and disk then reissues a code`() = runTest(dispatcher) {
        val (viewModel, store) = vm(FakeAccount(listOf(AccountProvider.QrState.Scanned, confirmed)))
        advanceTimeBy(5_000)
        assertTrue(viewModel.state.value.loggedIn)

        viewModel.logout()
        advanceTimeBy(200)

        assertTrue(!viewModel.state.value.loggedIn)
        assertNull(store.settings.value.providerSessions[FakeAccount.ID], "退出登录必须把凭证从盘上删掉")
        assertTrue(viewModel.state.value.qrContent != null, "退出后马上能重新扫")
    }

    @Test
    fun `qr generation failure is reported instead of spinning forever`() = runTest(dispatcher) {
        val (failing, _) = vm(FakeAccount(listOf(AccountProvider.QrState.Waiting), ticketFails = true))
        advanceTimeBy(5_000)

        assertTrue(!failing.state.value.generating)
        assertTrue(failing.state.value.status.contains("失败") || failing.state.value.status.contains("异常"))
    }

    @Test
    fun `no account provider degrades to a status line instead of crashing`() = runTest(dispatcher) {
        val viewModel = AccountViewModel(store(), null, providerName = "哔哩哔哩")
        advanceTimeBy(200)

        val state = viewModel.state.value
        assertTrue(!state.generating)
        assertTrue(!state.loggedIn)
        assertTrue(state.status.contains("登录"), "status=${state.status}")
    }
}

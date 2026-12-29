package dev.waylon.weft.tv.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.waylon.weft.core.store.WeftStore
import dev.waylon.weft.core.provider.AccountProvider
import dev.waylon.weft.tv.diag.Diag
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 扫码登录：电视上最合理的授权方式——不提供键盘、不输密码，
 * 手机扫一下就完成，cookie 只落本机。
 */
class AccountViewModel(
    private val store: WeftStore,
    /** 当前支持登录的源；没有这样的源时为 null（界面给一句说明，不是崩溃）。 */
    private val account: AccountProvider?,
    /** 源展示名（如「哔哩哔哩」）：所有文案按它生成，宿主不写死任何站点。 */
    val providerName: String,
) : ViewModel() {

    /** 源自带的能力 / 限制说明；为空时界面用中立通用文案，不替它承诺功能。 */
    val loginHint: String? = account?.loginHint

    data class UiState(
        val generating: Boolean = true,
        val qrContent: String? = null,
        val status: String = "正在准备二维码…",
        val tone: Tone = Tone.Info,
        val user: AccountProvider.User? = null,
        /** 凭证已经拿到就算登录成功：nav 偶发失败不该把已登录的用户打回扫码页。 */
        val loggedIn: Boolean = false,
    )

    enum class Tone { Info, Ok, Warn }

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var pollJob: Job? = null

    /**
     * 二维码代次。
     *
     * 用户连点两次「重新获取」时，前一次请求可能还停在取码/轮询中途：
     * 它随后返回的「过期」「已扫码」会把屏幕上那张新二维码的状态覆盖掉，
     * 表现就是"我明明扫了/确认了，页面却说过期"。所以每次换码都自增代次，
     * 旧代次的一切回写都直接丢弃。
     */
    private var generation = 0

    init {
        val accountId = account?.id
        if (account == null || accountId == null) {
            _state.value = UiState(generating = false, status = "当前没有支持登录的源", tone = Tone.Warn)
        } else viewModelScope.launch {
            store.load()
            val saved = store.settings.value.providerSessions[accountId]
            if (!saved.isNullOrBlank()) {
                account.restoreSession(saved)
                val me = account.me()
                if (me != null) {
                    _state.value = UiState(
                        generating = false,
                        status = "已登录",
                        tone = Tone.Ok,
                        user = me,
                        loggedIn = true,
                    )
                    Diag.log("auth", "恢复登录态 uid=${me.id}")
                    return@launch
                }
                // cookie 失效：清掉，回到扫码
                store.setProviderSession(accountId, null)
                account.clearSession()
            }
            requestQr()
        }
    }

    fun requestQr() = requestQr(auto = false)

    private fun requestQr(auto: Boolean) {
        val gen = ++generation
        val account = account ?: return
        pollJob?.cancel()
        viewModelScope.launch {
            if (gen != generation) return@launch
            _state.value = UiState(generating = true, status = "正在向$providerName 申请二维码")
            val ticket = runCatching { account.qrTicket() }.getOrElse { error ->
                if (gen != generation) return@launch
                _state.value = UiState(
                    generating = false,
                    status = "二维码获取失败：${error.message ?: "网络异常"}",
                    tone = Tone.Warn,
                )
                Diag.log("auth", "二维码获取失败 ${error.message}")
                return@launch
            }
            if (gen != generation) return@launch
            _state.value = UiState(
                generating = false,
                qrContent = ticket.content,
                status = if (auto) {
                    "上一张过期了，这是新的一张，请扫这张"
                } else {
                    "打开$providerName 手机客户端，扫描左侧二维码"
                },
                tone = Tone.Info,
            )
            Diag.log("auth", "二维码已生成，开始轮询")
            poll(ticket.key, autoRefreshed = auto, gen = gen)
        }
    }

    private fun poll(key: String, autoRefreshed: Boolean = false, gen: Int) {
        val account = account ?: return
        val accountId = account.id
        pollJob = viewModelScope.launch {
            var waited = 0L
            while (waited < POLL_BUDGET_MS) {
                delay(POLL_INTERVAL_MS)
                if (gen != generation) return@launch
                waited += POLL_INTERVAL_MS
                when (val result = runCatching { account.qrPoll(key) }.getOrNull()) {
                    is AccountProvider.QrState.Confirmed -> {
                        // 先落盘再取昵称：nav 拿不到也只是少个头像，不能让用户白扫一次
                        store.setProviderSession(accountId, result.session)
                        account.restoreSession(result.session)
                        val me = account.me()
                        _state.value = UiState(
                            generating = false,
                            status = me?.let { "已登录为 ${it.name}" } ?: "登录成功",
                            tone = Tone.Ok,
                            user = me,
                            loggedIn = true,
                        )
                        Diag.log("auth", "登录成功 uid=${me?.id} name=${me?.name} navOk=${me != null}")
                        return@launch
                    }

                    AccountProvider.QrState.Scanned -> _state.update {
                        it.copy(status = "已扫码，请在手机上点「确认登录」", tone = Tone.Info)
                    }

                    AccountProvider.QrState.ConfirmedWithoutSession -> {
                        // 手机确认了但凭证没带回来：再轮询一次拿不到就明说，不谎报「过期」
                        Diag.log("auth", "上游确认但无 SESSDATA，重试一次")
                        val retry = runCatching { account.qrPoll(key) }.getOrNull()
                        if (retry is AccountProvider.QrState.Confirmed) {
                            store.setProviderSession(accountId, retry.session)
                            account.restoreSession(retry.session)
                            val me = account.me()
                            _state.value = UiState(
                                generating = false,
                                status = me?.let { "已登录为 ${it.name}" } ?: "登录成功",
                                tone = Tone.Ok,
                                user = me,
                                loggedIn = true,
                            )
                            Diag.log("auth", "重试后拿到登录态 uid=${me?.id}")
                            return@launch
                        }
                        _state.update {
                            it.copy(
                                status = "手机已确认，但登录凭证没取到 · 点「重新获取」再扫一次",
                                tone = Tone.Warn,
                                qrContent = null,
                            )
                        }
                        return@launch
                    }

                    AccountProvider.QrState.Expired -> {
                        if (gen != generation) return@launch
                        Diag.log("auth", "二维码失效 autoRefreshed=$autoRefreshed")
                        if (!autoRefreshed) {
                            // 自动换一张：用户大概率已经举着手机在等了，
                            // 让他自己发现「过期了、再点一次」比直接给新码多两步操作。
                            _state.update {
                                it.copy(status = "上一张二维码过期了，已经换新的一张，请扫这张", tone = Tone.Warn)
                            }
                            requestQr(auto = true)
                        } else {
                            _state.update {
                                it.copy(status = "二维码已过期 · 点「重新获取」再试", tone = Tone.Warn, qrContent = null)
                            }
                        }
                        return@launch
                    }

                    is AccountProvider.QrState.Unknown -> {
                        Diag.log("auth", "poll 返回未知码 ${result.code}")
                        _state.update {
                            it.copy(status = "$providerName 返回了异常状态（${result.code}），点「重新获取」再试", tone = Tone.Warn)
                        }
                        return@launch
                    }

                    AccountProvider.QrState.Waiting, null -> Unit
                }
            }
            _state.update { it.copy(status = "等了三分钟还没确认 · 点「重新获取」换个新码", tone = Tone.Warn, qrContent = null) }
        }
    }

    fun logout() {
        val account = account ?: return
        pollJob?.cancel()
        viewModelScope.launch {
            store.setProviderSession(account.id, null)
            account.clearSession()
            Diag.log("auth", "已退出登录")
            requestQr()
        }
    }

    companion object {
        private const val POLL_INTERVAL_MS = 2_000L
        private const val POLL_BUDGET_MS = 180_000L
    }
}

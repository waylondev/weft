package dev.waylon.weft.tv.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.waylon.weft.core.store.WeftStore
import dev.waylon.weft.provider.bilibili.BiliMe
import dev.waylon.weft.provider.bilibili.BiliProvider
import dev.waylon.weft.provider.bilibili.BiliQrState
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
    private val bili: BiliProvider,
) : ViewModel() {

    data class UiState(
        val generating: Boolean = true,
        val qrContent: String? = null,
        val status: String = "正在向哔哩哔哩申请二维码",
        val tone: Tone = Tone.Info,
        val user: BiliMe? = null,
    ) {
        val loggedIn: Boolean get() = user != null
    }

    enum class Tone { Info, Ok, Warn }

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var pollJob: Job? = null

    init {
        viewModelScope.launch {
            store.load()
            val saved = store.settings.value.providerSessions[PROVIDER_ID]
            if (!saved.isNullOrBlank()) {
                bili.setSession(saved)
                val me = bili.me()
                if (me != null) {
                    _state.value = UiState(generating = false, status = "已登录", tone = Tone.Ok, user = me)
                    Diag.log("auth", "恢复登录态 uid=${me.mid}")
                    return@launch
                }
                // cookie 失效：清掉，回到扫码
                store.setProviderSession(PROVIDER_ID, null)
                bili.setSession(null)
            }
            requestQr()
        }
    }

    fun requestQr() {
        pollJob?.cancel()
        viewModelScope.launch {
            _state.value = UiState(generating = true, status = "正在向哔哩哔哩申请二维码")
            val ticket = runCatching { bili.qrTicket() }.getOrElse { error ->
                _state.value = UiState(
                    generating = false,
                    status = "二维码获取失败：${error.message ?: "网络异常"}",
                    tone = Tone.Warn,
                )
                Diag.log("auth", "二维码获取失败 ${error.message}")
                return@launch
            }
            _state.value = UiState(
                generating = false,
                qrContent = ticket.url,
                status = "用哔哩哔哩手机客户端扫左侧二维码",
                tone = Tone.Info,
            )
            Diag.log("auth", "二维码已生成，开始轮询")
            poll(ticket.key)
        }
    }

    private fun poll(key: String) {
        pollJob = viewModelScope.launch {
            var waited = 0L
            while (waited < POLL_BUDGET_MS) {
                delay(POLL_INTERVAL_MS)
                waited += POLL_INTERVAL_MS
                when (val result = runCatching { bili.qrPoll(key) }.getOrNull()) {
                    is BiliQrState.Confirmed -> {
                        store.setProviderSession(PROVIDER_ID, result.cookie)
                        bili.setSession(result.cookie)
                        val me = bili.me()
                        _state.value = UiState(
                            generating = false,
                            status = "登录成功，已解锁登录态清晰度",
                            tone = Tone.Ok,
                            user = me,
                        )
                        Diag.log("auth", "登录成功 uid=${me?.mid} name=${me?.name}")
                        return@launch
                    }

                    BiliQrState.Scanned -> _state.update {
                        it.copy(status = "已扫码，请在手机上点「确认登录」", tone = Tone.Info)
                    }

                    BiliQrState.Expired -> {
                        _state.update {
                            it.copy(status = "二维码已过期，请重新获取", tone = Tone.Warn, qrContent = null)
                        }
                        return@launch
                    }

                    BiliQrState.Waiting, null -> Unit
                }
            }
            _state.update { it.copy(status = "等待超时，请重新获取二维码", tone = Tone.Warn, qrContent = null) }
        }
    }

    fun logout() {
        pollJob?.cancel()
        viewModelScope.launch {
            store.setProviderSession(PROVIDER_ID, null)
            bili.setSession(null)
            Diag.log("auth", "已退出登录")
            requestQr()
        }
    }

    companion object {
        private const val PROVIDER_ID = "bili"
        private const val POLL_INTERVAL_MS = 2_000L
        private const val POLL_BUDGET_MS = 180_000L
    }
}

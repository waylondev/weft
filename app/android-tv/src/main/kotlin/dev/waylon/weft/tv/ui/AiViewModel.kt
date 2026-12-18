package dev.waylon.weft.tv.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.waylon.weft.core.ai.IntentParser
import dev.waylon.weft.core.store.AiSettings
import dev.waylon.weft.core.store.WeftStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * AI 设置页的状态机。
 *
 * 与设置页其它项不同的是：这里有"能不能用"的不确定性（密钥错、地址填错、模型不存在），
 * 所以必须有一步**真实连通性验证**。否则用户只能在搜索页反复试，而搜索页按设计
 * 会静默降级——他永远不知道自己配错了。
 */
class AiViewModel(
    private val store: WeftStore,
    private val parser: IntentParser,
) : ViewModel() {

    enum class Probe { Idle, Running, Ok, Failed }

    data class UiState(
        val ai: AiSettings = AiSettings(),
        val probe: Probe = Probe.Idle,
        /** 测试用的那句话，也用来展示「AI 会怎么理解」。 */
        val sample: String = "给四岁孩子看二十分钟以内的动画",
        val probeResult: String? = null,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            store.load()
            _state.update { it.copy(ai = store.settings.value.ai) }
        }
    }

    private fun save(transform: (AiSettings) -> AiSettings) {
        viewModelScope.launch {
            store.setAi(transform)
            _state.update { it.copy(ai = store.settings.value.ai, probe = Probe.Idle, probeResult = null) }
        }
    }

    fun setEnabled(enabled: Boolean) = save { it.copy(enabled = enabled) }

    fun setBaseUrl(value: String) = save { it.copy(baseUrl = value.trim()) }

    fun setModel(value: String) = save { it.copy(model = value.trim()) }

    fun setApiKey(value: String) = save { it.copy(apiKey = value.trim()) }

    /**
     * 真跑一次解析。成功时把 AI 的理解结果原样显示出来——
     * 这比一句「连接成功」有用得多：用户能立刻看出改写得好不好。
     */
    fun test() {
        if (_state.value.probe == Probe.Running) return
        viewModelScope.launch {
            _state.update { it.copy(probe = Probe.Running, probeResult = null) }
            val intent = runCatching { parser.parse(_state.value.sample) }.getOrNull()
            _state.update {
                if (intent == null) {
                    it.copy(probe = Probe.Failed, probeResult = "没有拿到结果：检查地址 / 密钥 / 模型名")
                } else {
                    val extra = intent.reason?.let { reason -> " · $reason" }.orEmpty()
                    it.copy(probe = Probe.Ok, probeResult = "识别为「${intent.keywords}」$extra")
                }
            }
        }
    }
}

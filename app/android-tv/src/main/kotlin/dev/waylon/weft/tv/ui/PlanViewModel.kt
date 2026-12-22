package dev.waylon.weft.tv.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.waylon.weft.core.ai.Curator
import dev.waylon.weft.core.ai.IntentFilter
import dev.waylon.weft.core.provider.ProviderHub
import dev.waylon.weft.core.provider.SearchFilter
import dev.waylon.weft.tv.ai.PlanRow
import dev.waylon.weft.tv.ai.ScenePlanner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 「一句话片单」的状态机。
 *
 * 这个页面是 AI 最能出彩、也最容易翻车的地方：模型很乐意直接给你五个片名，
 * 但那些片名在库里未必存在。所以链路固定成三段——
 * 一句话 → 模型拆成若干检索词 → **每条词都走真实搜索** → 只保留搜到东西的行。
 * 界面上看到的每一个封面，都是真能点开播放的。
 */
class PlanViewModel(
    private val hub: ProviderHub,
    private val curator: Curator,
) : ViewModel() {

    data class UiState(
        val input: String = DEFAULT_INPUT,
        val running: Boolean = false,
        val rows: List<PlanRow> = emptyList(),
        /** 失败或空结果时的一句话解释；不弹框，就地说明。 */
        val message: String? = null,
        /** 有没有真的跑过一轮：用来区分「还没生成」和「生成完是空的」。 */
        val ran: Boolean = false,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    /** AI 未配置时页面上不出现「生成」按钮，只出现去配置的指引。 */
    val available: Boolean get() = curator.available

    fun setInput(value: String) = _state.update { it.copy(input = value) }

    fun useSample() = _state.update { it.copy(input = SAMPLES.random()) }

    /** 页面上列出来的场景例子：点一下就填进输入框，比「换个例子」盲按更有方向。 */
    fun setSample(sample: String) = _state.update { it.copy(input = sample) }

    /** 输入框里已经预填了第一条，列表里就不再重复它。 */
    val samples: List<String> get() = SAMPLES.drop(1)

    fun run() {
        val request = _state.value.input.trim()
        if (request.isEmpty()) {
            _state.update { it.copy(message = "先说一句想看什么，比如「想看点解压的，别超过十分钟」") }
            return
        }
        if (_state.value.running) return
        if (!curator.available) {
            _state.update { it.copy(message = "还没配置 AI 接口，去「设置 · AI 助手」填地址、模型和密钥") }
            return
        }
        _state.update { it.copy(running = true, rows = emptyList(), message = null, ran = true) }
        viewModelScope.launch {
            val intents = curator.plan(request)
            if (intents.isNullOrEmpty()) {
                _state.update { it.copy(running = false, message = "这句话没拆成能搜的词，换个说法再试一次") }
                return@launch
            }
            // 边搜边长：每排出一行就先给界面，剩下的在后台继续。
            // 五组词五路搜索，等齐再显示的话"正在编排"要挂半分钟。
            val grown = mutableListOf<PlanRow>()
            val outcome = try {
                ScenePlanner.planStreaming(
                    intents = intents,
                    search = { intent ->
                        // 模型给的时长约束要真的送去筛：服务端按档位粗筛，
                        // 回来再用同一个约束精修一遍，否则"十分钟以内"会排出三小时的片。
                        try {
                            val page = hub.searchPaged(
                                query = intent.keywords,
                                page = 1,
                                filter = SearchFilter(maxDurationSec = intent.maxDurationSec),
                            )
                            val items = IntentFilter.apply(page.items, intent)
                            android.util.Log.w(
                                "WeftPlan",
                                "row '${intent.keywords}' page=${page.items.size} afterFilter=${items.size}",
                            )
                            items
                        } catch (e: Throwable) {
                            android.util.Log.w("WeftPlan", "row '${intent.keywords}' FAILED", e)
                            throw e
                        }
                    },
                    onRow = { row ->
                        grown += row
                        _state.update { it.copy(rows = grown.toList()) }
                    },
                )
            } finally {
                // 无论成功、失败还是被取消，"正在编排"都必须能退出：
                // 卡在这个状态上，用户唯一的出路是杀掉 App。
                _state.update { it.copy(running = false) }
            }
            _state.update {
                it.copy(
                    running = false,
                    rows = outcome.rows,
                    message = explain(outcome.rows.size, outcome.failures.map { f -> f.blocked }),
                )
            }
        }
    }

    /**
     * 一轮跑完之后的那一句话。
     *
     * 只说实话：被风控挡住的，告诉用户过会儿再试；真搜不到的，让他换个说法。
     * 两者都混成"没搜到"，用户会以为片库里没有，其实是这次没请求成功。
     */
    private fun explain(rowCount: Int, blockedFlags: List<Boolean>): String? {
        val blocked = blockedFlags.count { it }
        val empty = blockedFlags.size - blocked
        return when {
            rowCount > 0 && blockedFlags.isEmpty() -> null
            rowCount > 0 -> buildString {
                append("还有 ")
                append(blockedFlags.size)
                append(" 组词这次没排出来（")
                if (blocked > 0) append("$blocked 组被 B 站风控拦了")
                if (blocked > 0 && empty > 0) append("、")
                if (empty > 0) append("$empty 组什么也没搜到")
                append("），上面的照常能点。")
                if (blocked > 0) append("过几分钟再生成一次，被拦的那几组多半就有了。")
            }
            blocked == 0 -> "拆出来的词都没搜到片子——要么换个说法，要么这几个词太偏了"
            empty == 0 -> "B 站这次把搜索拦了（风控 412）：不是没这片子，是这会儿不让查。过几分钟再点一次生成。"
            else -> "这次有几组词被风控拦、有几组没搜到，所以一行都没排出来。过几分钟再试，或者换个说法。"
        }
    }

    private companion object {
        const val DEFAULT_INPUT = "周末和孩子一起看的科普短片，十分钟以内"

        val SAMPLES = listOf(
            "周末和孩子一起看的科普短片，十分钟以内",
            "吃饭时能当背景音的下饭视频，轻松点",
            "想看点解压的，别超过十分钟",
            "补一补最近错过的科技圈大新闻",
        )
    }
}

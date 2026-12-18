package dev.waylon.weft.ai.openai

import co.touchlab.kermit.Logger
import dev.waylon.weft.core.ai.IntentParser
import dev.waylon.weft.core.ai.IntentPrompt
import dev.waylon.weft.core.ai.SearchIntent
import dev.waylon.weft.core.network.WeftHttp
import kotlinx.coroutines.withTimeoutOrNull

/** 用户自填的 AI 配置。所有字段都由用户提供，应用不带任何内置密钥。 */
data class AiConfig(
    val baseUrl: String = "",
    val model: String = "",
    val apiKey: String = "",
    val enabled: Boolean = false,
) {
    /** 三项都填了才算配好：缺一个都只会得到 401，不如根本不让点。 */
    val isUsable: Boolean
        get() = enabled && baseUrl.isNotBlank() && model.isNotBlank() && apiKey.isNotBlank()
}

/**
 * OpenAI 兼容的意图解析器（`/chat/completions`）。
 *
 * 为什么选兼容协议而不是绑某一家：电视端用户手里可能已经有任何一家的 key
 * （OpenAI、DeepSeek、通义、本地 Ollama 都一样是这个形状）。绑一家等于把选择权拿走。
 *
 * 两条硬规则：
 * 1. 一次解析最多 [timeoutMs]（默认 1500ms），超时就返回 null 让上层降级——
 *    AI 入口不能有"转圈等着"的观感，那是聊天框才有的奢侈；
 * 2. 任何失败都只记日志、返回 null，绝不抛给 UI：AI 是锦上添花，
 *    它坏掉的时候搜索必须还能用。
 */
class OpenAiIntentParser(
    private val http: WeftHttp,
    private val timeoutMs: Long = 1_500,
    private val configProvider: () -> AiConfig,
) : IntentParser {

    private val log = Logger.withTag("WeftAi")

    override val available: Boolean get() = configProvider().isUsable

    override suspend fun parse(text: String): SearchIntent? {
        val input = text.trim()
        if (input.isEmpty()) return null
        val config = configProvider()
        if (!config.isUsable) return null
        return withTimeoutOrNull(timeoutMs) {
            runCatching {
                val body = http.postJson(
                    url = endpoint(config.baseUrl),
                    body = IntentPrompt.requestBody(config.model, input),
                    headers = mapOf("Authorization" to "Bearer ${config.apiKey}"),
                    timeoutMs = timeoutMs,
                )
                val intent = IntentPrompt.parseResponse(body)
                if (intent == null) log.w { "意图解析失败，降级为关键词搜索" }
                intent
            }.getOrElse {
                // 密钥错、网关 502、模型改名：都不该让用户看到错误弹窗
                log.w { "AI 请求失败 ${it::class.simpleName}: ${it.message}" }
                null
            }
        }
    }

    companion object {
        /**
         * 端点拼装：用户填 `https://x/v1` 或 `https://x/v1/chat/completions` 都得能用——
         * 各家文档写法不一致，让用户去猜"要不要带 /chat/completions"就是设计失误。
         */
        fun endpoint(baseUrl: String): String {
            val trimmed = baseUrl.trim().trimEnd('/')
            return if (trimmed.endsWith("/chat/completions")) trimmed else "$trimmed/chat/completions"
        }
    }
}

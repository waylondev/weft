package dev.waylon.weft.ai.openai

import co.touchlab.kermit.Logger
import dev.waylon.weft.core.ai.Curator
import dev.waylon.weft.core.ai.CuratorPrompt
import dev.waylon.weft.core.ai.SearchIntent
import dev.waylon.weft.core.network.WeftHttp
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 场景 → 片单（OpenAI 兼容）。
 *
 * 输出是**检索词序列**，不是视频。调用方拿到之后必须逐条走真实搜索，
 * 只有搜到东西那几条才进片单——这样片单里永远不会出现模型编的标题。
 *
 * 超时比检索意图宽（3s）：它要生成 5 条结构化对象，1.5s 常常只出半截 JSON。
 * 但这仍是一个"用户按了一下、正在等"的时长，所以再慢就放弃，退回按原话搜索。
 */
class OpenAiCurator(
    private val http: WeftHttp,
    private val timeoutMs: Long = 3_000,
    private val configProvider: () -> AiConfig,
) : Curator {

    private val log = Logger.withTag("WeftAi")

    override val available: Boolean get() = configProvider().isUsable

    override suspend fun plan(request: String): List<SearchIntent>? {
        val input = request.trim()
        if (input.isEmpty()) return null
        val config = configProvider()
        if (!config.isUsable) return null
        return withTimeoutOrNull(timeoutMs) {
            runCatching {
                val body = http.postJson(
                    url = OpenAiIntentParser.endpoint(config.baseUrl),
                    body = CuratorPrompt.requestBody(config.model, input),
                    headers = mapOf("Authorization" to "Bearer ${config.apiKey}"),
                    timeoutMs = timeoutMs,
                )
                val intents = CuratorPrompt.parseResponse(body)
                if (intents.isNullOrEmpty()) log.i { "片单没有可用的检索词" }
                intents
            }.getOrElse {
                log.w { "片单生成失败 ${it::class.simpleName}: ${it.message}" }
                null
            }
        }
    }
}

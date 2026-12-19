package dev.waylon.weft.ai.openai

import co.touchlab.kermit.Logger
import dev.waylon.weft.core.ai.ContentQa
import dev.waylon.weft.core.ai.QaAnswer
import dev.waylon.weft.core.ai.QaContext
import dev.waylon.weft.core.ai.QaPrompt
import dev.waylon.weft.core.network.WeftHttp
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 播放中问答（OpenAI 兼容）。
 *
 * 这个类最重要的一行是第二行：**没有字幕证据就不发请求**。
 *
 * 没有字幕时模型唯一能做的事就是根据标题瞎编，而电视端用户分不清"编得像"和"真的"。
 * 所以宁可让入口在那种片子上不出现，或者明确回答"这条片子没有字幕，我没法看内容"，
 * 也不能给出一个看起来很懂的答案。
 */
class OpenAiContentQa(
    private val http: WeftHttp,
    private val timeoutMs: Long = QaPrompt.TIMEOUT_MS,
    private val configProvider: () -> AiConfig,
) : ContentQa {

    private val log = Logger.withTag("WeftAi")

    override val available: Boolean get() = configProvider().isUsable

    /** 只有"AI 配好了 + 这段真有字幕"才值得给按钮。 */
    fun availableFor(context: QaContext): Boolean = available && context.transcript.isNotEmpty()

    override suspend fun ask(context: QaContext, question: String): QaAnswer? {
        if (question.isBlank()) return null
        val config = configProvider()
        if (!config.isUsable) return null
        // 没字幕就没有证据。这里直接返回 null，连请求都不发，省一次必然失败的等待。
        if (context.transcript.isEmpty()) {
            log.i { "无字幕证据，跳过问答" }
            return null
        }
        val lines = QaPrompt.window(context.transcript, context.positionMs)
        if (lines.isEmpty()) return null

        return withTimeoutOrNull(timeoutMs) {
            runCatching {
                val body = http.postJson(
                    url = OpenAiIntentParser.endpoint(config.baseUrl),
                    body = QaPrompt.requestBody(config.model, context, lines, question),
                    headers = mapOf("Authorization" to "Bearer ${config.apiKey}"),
                    timeoutMs = timeoutMs,
                )
                val draft = QaPrompt.parseResponse(body)
                if (draft == null) {
                    log.i { "模型判定字幕不足以回答" }
                    return@runCatching null
                }
                // 时间点由本地按台词行换算，模型给不出也改不了
                QaPrompt.resolve(draft, lines).also {
                    if (it == null) log.i { "答案置信度不足或越界，丢弃" }
                }
            }.getOrElse {
                log.w { "问答失败 ${it::class.simpleName}: ${it.message}" }
                null
            }
        }
    }
}

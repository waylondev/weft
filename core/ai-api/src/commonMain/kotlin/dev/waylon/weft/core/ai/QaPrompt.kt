package dev.waylon.weft.core.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * 播放中问答的提示词、解析，以及"把答案钉回真实时间轴"的换算。
 *
 * 这一层是整个 AI 入口里最容易变成**假**的地方：模型并不知道视频里发生了什么，
 * 你只要问"他在第几分钟死掉的"，它就会编一个很像样的答案加一个很像样的时间点。
 * 所以这里不给它自由：
 *
 * 1. 只把**问题附近几十秒的真实字幕**交给它，别的一概不给；
 * 2. 它只能回答"从这些字幕能看出来的事"，看不出来就明确说不知道；
 * 3. 它要跳转必须指出**依据第几行字幕**，毫秒由我们按那一行的真实开始时间换算。
 *
 * 换句话说：模型只做"读给定文本 + 指认证据"，不产出任何时间数字。
 */
object QaPrompt {

    /**
     * 电视端真正会问的三句，做成按钮，遥控器一下就发出，不用键盘。
     *
     * 这三句的共同点是**答案一定在字幕里**：不需要外部知识，也不需要看画面。
     * 反例是"这个演员是谁""这期讲得对不对"——那类问题没有证据可依，只能是编。
     */
    val PRESETS: List<QaPreset> = listOf(
        QaPreset(key = "here", label = "这段在讲什么", question = "只依据字幕，把当前这段内容概括成一句话。"),
        QaPreset(key = "before", label = "前面发生了什么", question = "根据给出的字幕，说明当前之前发生了什么。"),
        QaPreset(key = "term", label = "这句什么意思", question = "解释字幕里最近提到的那个概念或词是什么意思。"),
    )

    const val SYSTEM: String =
        "你在电视端视频应用的「播放中问答」里。你只能依据用户给出的字幕原文回答，" +
            "不要使用字幕之外的知识，不要推测画面里发生了什么。" +
            "输出 JSON 对象，字段：" +
            "answer（字符串，不超过 40 个汉字，一句话说清；如果字幕不足以回答，必须是 null）；" +
            "cue（整数，你这句话依据的字幕行号；无法回答时给 null）；" +
            "confidence（数字 0 到 1，字幕越直接越高）。" +
            "严禁编造字幕里没有的人名、数字、结论；严禁自己写时间点。只输出 JSON 对象本身。"

    /**
     * 交给模型的开窗大小：问题前后各 [WINDOW_BEFORE_MS] / [WINDOW_AFTER_MS]。
     *
     * 窗口会比"整条片子"小得多，既省 token 也让"依据哪一行"这件事有意义；
     * 但也不能只给当前一句——"前面发生了什么"需要一点上下文。
     */
    const val WINDOW_BEFORE_MS: Long = 90_000
    const val WINDOW_AFTER_MS: Long = 20_000

    /** 一次最多喂这么多行，超出就只保留离当前位置最近的（否则 prompt 被撑爆）。 */
    const val MAX_LINES: Int = 80

    /** 一次请求最多多久。问答是"暂停时按一下"，用户已经停下来了，可以比搜索稍宽容。 */
    const val TIMEOUT_MS: Long = 4_000

    /**
     * 以当前位置为中心截取字幕窗口。
     *
     * 超出 [MAX_LINES] 时优先保留当前位置之前的部分：用户问"刚才"比问"接着要发生什么"多得多。
     */
    fun window(
        transcript: List<TranscriptLine>,
        positionMs: Long,
        beforeMs: Long = WINDOW_BEFORE_MS,
        afterMs: Long = WINDOW_AFTER_MS,
    ): List<TranscriptLine> {
        val picked = transcript.filter {
            it.startMs >= positionMs - beforeMs && it.startMs <= positionMs + afterMs
        }
        if (picked.size <= MAX_LINES) return picked
        val past = picked.filter { it.startMs <= positionMs }
        val future = picked.filter { it.startMs > positionMs }
        val keepPast = minOf(past.size, MAX_LINES - minOf(future.size, MAX_LINES / 5))
        return (past.takeLast(keepPast) + future.take(MAX_LINES - keepPast)).sortedBy { it.startMs }
    }

    fun requestBody(
        model: String,
        context: QaContext,
        lines: List<TranscriptLine>,
        question: String,
    ): String = buildJsonObject {
        put("model", model)
        put("temperature", 0.0)
        put("max_tokens", 200)
        put("messages", buildJsonArray {
            add(buildJsonObject {
                put("role", "system")
                put("content", SYSTEM)
            })
            add(buildJsonObject {
                put("role", "user")
                put("content", userContent(context, lines, question))
            })
        })
    }.toString()

    /** 行号从 0 起，和解析回来的 cue 一一对应；不把绝对时间交给模型，避免它照抄再改一点。 */
    fun userContent(context: QaContext, lines: List<TranscriptLine>, question: String): String = buildString {
        append("标题：").append(context.title.take(80)).append('\n')
        append("当前播放位置：").append(formatClock(context.positionMs)).append('\n')
        if (!context.chapterHint.isNullOrBlank()) append("章节：").append(context.chapterHint.take(40)).append('\n')
        append("字幕原文（行号|内容）：\n")
        lines.forEachIndexed { index, line ->
            append(index).append('|').append(line.text.replace('\n', ' ').take(120)).append('\n')
        }
        append("问题：").append(question.take(120))
    }

    /**
     * 解析响应。返回的是 [QaDraft]（还没换算出时间），真正的 [QaAnswer] 由 [resolve] 产出。
     *
     * 分成两步是为了让"模型写的字"和"我们算的时间"在类型上就分开，
     * 谁都别想把一个模型给的毫秒直接塞进播放器。
     */
    fun parseResponse(body: String): QaDraft? {
        val content = runCatching {
            val root = Json.parseToJsonElement(body) as JsonObject
            val choices = root["choices"] as? JsonArray ?: return null
            val first = choices.firstOrNull() as? JsonObject ?: return null
            val message = first["message"] as? JsonObject ?: return null
            message["content"]?.jsonPrimitive?.content ?: return null
        }.getOrNull() ?: return null
        val json = IntentPrompt.extractObject(content) ?: return null
        val obj = runCatching { Json.parseToJsonElement(json) as JsonObject }.getOrNull() ?: return null

        val answer = obj["answer"]?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }
            ?.trim()
            ?.takeIf { it.isNotBlank() && it != "null" }
            ?: return null
        val cue = obj["cue"]?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }
            ?.trim()?.toIntOrNull()
        val confidence = obj["confidence"]?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }
            ?.trim()?.toDoubleOrNull()
        return QaDraft(text = answer.take(120), cueIndex = cue, confidence = confidence)
    }

    /**
     * 把草稿钉回真实时间轴。
     *
     * - 没有依据行（cue 为 null / 越界）→ 仍然返回答案，但**不给跳转**：
     *   答案可能对，"跳到哪"必须有据；
     * - 置信度过低 → 直接丢弃。宁可不答，也不要让用户为了一个瞎猜的结论把进度拨走。
     */
    fun resolve(draft: QaDraft, lines: List<TranscriptLine>, minConfidence: Double = 0.35): QaAnswer? {
        if (draft.confidence != null && draft.confidence < minConfidence) return null
        val target = draft.cueIndex?.let { index -> lines.getOrNull(index) }
        return QaAnswer(
            text = draft.text,
            seekToMs = target?.startMs,
        )
    }

    fun formatClock(ms: Long): String {
        val total = (ms / 1000).coerceAtLeast(0)
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        fun two(v: Long) = if (v < 10) "0$v" else "$v"
        return if (h > 0) "$h:${two(m)}:${two(s)}" else "$m:${two(s)}"
    }
}

/** 一个预置问题。key 用于测试与埋点，label 是按钮上的字。 */
data class QaPreset(val key: String, val label: String, val question: String)

/** 模型给出的原始答案，尚未绑定时间轴。 */
data class QaDraft(val text: String, val cueIndex: Int?, val confidence: Double?)

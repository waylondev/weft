package dev.waylon.weft.core.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * 把"人话 → 结构化检索"这一跳的提示词与响应解析固定下来。
 *
 * 为什么放在 core 而不是塞进某个实现：这层逻辑的正确性（改写成什么、字段怎么容错）
 * 跟具体是哪家模型无关，也是最容易悄悄坏掉的地方——模型改一下措辞、多包一层 markdown
 * 围栏，解析就崩，而崩了之后用户看到的是"AI 搜不出来"，看不出真正原因。
 * 所以它必须能脱离网络被测。
 */
object IntentPrompt {

    /**
     * 系统提示。三条约束缺一不可：
     * - 只输出 JSON：解析层就不必猜；
     * - 检索词要短：B 站搜索框对长句几乎无效，三个词以内命中率最高；
     * - 不确定的字段给 null：宁可不过滤，也不要凭空捏一个时长限制把结果筛空。
     */
    const val SYSTEM: String =
        "你是电视端视频应用里的检索意图解析器。把用户的一句话转成 JSON，不要输出任何解释。" +
            "字段：keywords（字符串，2-6 个汉字或英文词，去掉\"我想看\"\"帮我找\"这类口语，保留题材与关键限定词）；" +
            "maxDurationSec（整数或 null，用户表达\"短/几分钟内/20 分钟以内\"时给出上限秒数）；" +
            "minDurationSec（整数或 null，用户表达\"长一点/完整版/一小时以上\"时给出下限秒数）；" +
            "section（字符串或 null，能明确归到 动画/纪录片/游戏/知识/音乐/影视/生活/科技 之一时才给）；" +
            "reason（字符串，不超过 20 字，向用户说明你是怎么理解的）。" +
            "无法判断的字段一律给 null，禁止猜测时长。只输出 JSON 对象本身。"

    /** 单轮对话请求体（OpenAI 兼容 `/chat/completions`）。 */
    fun requestBody(model: String, text: String, temperature: Double = 0.1): String = buildJsonObject {
        put("model", model)
        put("temperature", temperature)
        // 电视端只给 1.5 秒，输出必须短
        put("max_tokens", 220)
        put("messages", buildJsonArray {
            add(buildJsonObject {
                put("role", "system")
                put("content", SYSTEM)
            })
            add(buildJsonObject {
                put("role", "user")
                put("content", text.take(200))
            })
        })
    }.toString()

    /**
     * 从一次 chat/completions 响应里抽出意图。
     *
     * 宽容策略：模型偶尔会把 JSON 包在 ```json 围栏里，或在前后加一句"好的"。
     * 这里只做"截取第一个 { 到最后一个 }"，不做正则魔法——再多的情况就让调用方降级，
     * 因为降级（按原句搜索）本身是可用结果，硬猜反而更糟。
     */
    fun parseResponse(body: String): SearchIntent? {
        val content = runCatching {
            val root = Json.parseToJsonElement(body) as JsonObject
            val choices = root["choices"] as? JsonArray ?: return null
            val first = choices.firstOrNull() as? JsonObject ?: return null
            val message = first["message"] as? JsonObject ?: return null
            message["content"]?.jsonPrimitive?.content ?: return null
        }.getOrNull() ?: return null
        val json = extractObject(content) ?: return null
        val obj = runCatching { Json.parseToJsonElement(json) as JsonObject }.getOrNull() ?: return null
        val keywords = obj["keywords"]?.stringOrNull()?.trim()
            ?.trim('"', '\'', '。', '，', ',')
            ?.takeIf { it.isNotBlank() }
            ?: return null
        return SearchIntent(
            keywords = keywords.take(40),
            maxDurationSec = obj["maxDurationSec"]?.secondsOrNull(),
            minDurationSec = obj["minDurationSec"]?.secondsOrNull(),
            section = obj["section"]?.stringOrNull()?.trim()?.takeIf { it.isNotBlank() && it != "null" },
            reason = obj["reason"]?.stringOrNull()?.trim()?.takeIf { it.isNotBlank() && it != "null" }?.take(40),
        )
    }

    /** 截取最外层 JSON 对象；失败返回 null。 */
    fun extractObject(content: String): String? {
        val start = content.indexOf('{')
        val end = content.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return content.substring(start, end + 1)
    }

    private fun kotlinx.serialization.json.JsonElement.stringOrNull(): String? =
        runCatching { jsonPrimitive.content }.getOrNull()?.takeIf { it != "null" }

    /**
     * 秒数容错：模型可能给 1200、也可能给 "1200"、还可能给 "20 分钟"。
     * 只接受能解释成数字的；带单位的按分钟兜一次，其它一律 null（不猜）。
     */
    private fun kotlinx.serialization.json.JsonElement.secondsOrNull(): Int? {
        val raw = runCatching { jsonPrimitive.content }.getOrNull()?.trim() ?: return null
        if (raw.isBlank() || raw == "null") return null
        raw.toDoubleOrNull()?.let { return it.toInt().takeIf { sec -> sec in 1..86_400 } }
        val digits = raw.takeWhile { it.isDigit() || it == '.' }
        val value = digits.toDoubleOrNull() ?: return null
        val seconds = if (raw.contains("分")) (value * 60).toInt() else value.toInt()
        return seconds.takeIf { it in 1..86_400 }
    }

    @Suppress("unused")
    private fun primitive(value: String) = JsonPrimitive(value)
}

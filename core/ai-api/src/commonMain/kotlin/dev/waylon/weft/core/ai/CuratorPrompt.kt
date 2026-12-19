package dev.waylon.weft.core.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * 场景 → 片单：把"周末想找点轻松的"拆成几条**能搜的词**。
 *
 * 这里有一条不能让步的边界：模型**不产出任何视频**。
 * 它不写标题、不写封面、不写 bvid、不写链接——它只写检索词和时长约束。
 * 片单里的每一条都必须来自真实搜索的真实结果。
 *
 * 为什么这么严：模型非常擅长编出一部"看起来就是你要的"番剧名，
 * 而且编得越具体越可信。电视端用户看到封面墙就会点，点进去 404，
 * 这个应用就废了。宁可片单里只有三行真实存在的片子。
 */
object CuratorPrompt {

    const val SYSTEM: String =
        "你在电视端视频应用的「场景片单」里。用户描述一个场景或心情，" +
            "你输出 3-5 个用于在视频站内搜索的检索词序列，按建议观看顺序排列。" +
            "只输出 JSON 数组，每个元素是一个对象，字段：" +
            "keywords（字符串，2-8 个字，真实能在视频站搜到的题材词，不要写完整句子）；" +
            "maxDurationSec（整数或 null，这条建议是短片时给上限）；" +
            "section（字符串或 null，能归到 动画/纪录片/游戏/知识/音乐/影视/生活/科技 时才给）；" +
            "reason（字符串，不超过 16 字，说明这几条怎么串成片单）。" +
            "严禁输出任何具体视频标题、UP 主名字、BV 号、链接或封面地址；" +
            "严禁编造不存在的节目。只输出 JSON 数组本身。"

    /** 一次最多几个词。超过就是片单变成长列表，电视上没人翻。 */
    const val MAX_INTENTS: Int = 5

    fun requestBody(model: String, request: String, temperature: Double = 0.4): String = buildJsonObject {
        put("model", model)
        // 比检索意图略高：场景拆解本来就要一点发散，但仍是"词"级别的发散
        put("temperature", temperature)
        put("max_tokens", 500)
        put("messages", buildJsonArray {
            add(buildJsonObject {
                put("role", "system")
                put("content", SYSTEM)
            })
            add(buildJsonObject {
                put("role", "user")
                put("content", request.take(200))
            })
        })
    }.toString()

    /**
     * 解析响应并**清洗**。
     *
     * 清洗比解析更重要。模型很爱在被要求"只输出数组"时给你：
     * ```json
     * [{"keywords": "治愈系短片", "bvid": "BV1xx411c7mD"}]
     * ```
     * bvid 这字段我们根本不要，直接丢掉；keywords 里若混进了"《某某》"这种书名号标题，
     * 也要剥掉——因为它极可能就是编的。留下的是能进搜索框的东西。
     */
    fun parseResponse(body: String): List<SearchIntent>? {
        val content = runCatching {
            val root = Json.parseToJsonElement(body) as JsonObject
            val choices = root["choices"] as? JsonArray ?: return null
            val first = choices.firstOrNull() as? JsonObject ?: return null
            val message = first["message"] as? JsonObject ?: return null
            message["content"]?.jsonPrimitive?.content ?: return null
        }.getOrNull() ?: return null

        val json = extractArray(content) ?: return null
        val array = runCatching { Json.parseToJsonElement(json) as JsonArray }.getOrNull() ?: return null

        val parsed = array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val raw = obj["keywords"]?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }
                ?.trim() ?: return@mapNotNull null
            val keywords = sanitizeKeywords(raw)
            if (keywords.isBlank()) return@mapNotNull null
            SearchIntent(
                keywords = keywords,
                maxDurationSec = obj["maxDurationSec"]?.secondsOrNull(),
                minDurationSec = obj["minDurationSec"]?.secondsOrNull(),
                section = obj["section"]?.stringOrNull()?.takeIf { it.isNotBlank() },
                reason = obj["reason"]?.stringOrNull()?.trim()?.takeIf { it.isNotBlank() }?.take(40),
            )
        }
        val deduped = parsed.distinctBy { it.keywords.lowercase() }
        val capped = deduped.take(MAX_INTENTS)
        return capped.ifEmpty { null }
    }

    /**
     * 剥掉书名号/引号包裹与尾部标点。`《地球脉动》` → `地球脉动`。
     *
     * 之所以还保留内容：用户可能真的想要这个名字；剥的只是"看起来像引用"的壳，
     * 真实存在与否由搜索结果裁决，不由我们判。
     */
    fun sanitizeKeywords(raw: String): String {
        var text = raw.trim()
        text = text.removeSurrounding("《", "》")
            .removeSurrounding("「", "」")
            .removeSurrounding("\"", "\"")
            .removeSurrounding("“", "”")
            .removeSurrounding("'", "'")
            .trim()
        text = text.trimEnd('。', '，', ',', '.', '、', '!', '！', '?', '？')
        // 多行/分号说明模型在一条里塞了几个词，只取第一段
        text = text.split('\n', '；', ';').firstOrNull()?.trim() ?: text
        return text.take(40)
    }

    /** 截取最外层 JSON 数组；模型常包 ```json 围栏。 */
    fun extractArray(content: String): String? {
        val start = content.indexOf('[')
        val end = content.lastIndexOf(']')
        if (start < 0 || end <= start) return null
        return content.substring(start, end + 1)
    }

    private fun kotlinx.serialization.json.JsonElement.stringOrNull(): String? =
        runCatching { jsonPrimitive.content }.getOrNull()?.takeIf { it != "null" }

    private fun kotlinx.serialization.json.JsonElement.secondsOrNull(): Int? {
        val raw = runCatching { jsonPrimitive.content }.getOrNull()?.trim() ?: return null
        if (raw.isBlank() || raw == "null") return null
        raw.toDoubleOrNull()?.let { return it.toInt().takeIf { sec -> sec in 1..86_400 } }
        val digits = raw.takeWhile { it.isDigit() || it == '.' }
        val value = digits.toDoubleOrNull() ?: return null
        val seconds = if (raw.contains("分")) (value * 60).toInt() else value.toInt()
        return seconds.takeIf { it in 1..86_400 }
    }
}

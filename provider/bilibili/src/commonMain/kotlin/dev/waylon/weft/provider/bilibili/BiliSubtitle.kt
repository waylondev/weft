package dev.waylon.weft.provider.bilibili

import dev.waylon.weft.core.model.SubtitleCue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * B 站 AI 字幕的解析。
 *
 * 正文长这样（一个 JSON 对象，`body` 是逐句数组）：
 * `{"font_size":0.4,"body":[{"from":0.03,"to":3.5,"content":"这一段"}, ...]}`
 *
 * 上游是"人工/AI 自动生成"的逐句时间轴，边界常有重叠或空隙，
 * 这里统一做三件事：丢掉空句、修掉 `to <= from` 的坏句、按开始时间排序。
 */
internal object BiliSubtitleParser {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private const val MAX_CUES = 6_000
    private const val MAX_TEXT_LENGTH = 200

    fun parse(raw: String): List<SubtitleCue> {
        if (raw.isBlank()) return emptyList()
        val root = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return emptyList()
        val body = root["body"] as? JsonArray ?: return emptyList()
        val cues = ArrayList<SubtitleCue>(body.size)
        for (element in body) {
            val node = element as? JsonObject ?: continue
            val from = node["from"]?.jsonPrimitive?.doubleOrNull ?: continue
            val to = node["to"]?.jsonPrimitive?.doubleOrNull ?: continue
            val text = node["content"]?.jsonPrimitive?.content?.trim().orEmpty()
            if (text.isEmpty() || text.length > MAX_TEXT_LENGTH) continue
            val startMs = (from * 1000).toLong()
            val endMs = (to * 1000).toLong()
            if (startMs < 0 || endMs <= startMs) continue
            cues += SubtitleCue(startMs, endMs, text)
            if (cues.size >= MAX_CUES) break
        }
        cues.sortBy { it.startMs }
        return cues
    }
}

package dev.waylon.weft.core.analytics

import org.json.JSONObject

/**
 * 一条本机使用事件。
 *
 * schema 刻意保持扁平：`{ts, session, type, screen, props}`，AI 画像或后续消费方
 * 直接按 JSON 读取即可，不绑定任何业务模型（本模块不依赖 store/model）。
 * 所有值都转成字符串，避免不同来源的数值/布尔类型在落盘与导出时分叉。
 */
data class AnalyticsEvent(
    val ts: Long,
    val session: String,
    val type: String,
    val screen: String = "",
    val props: Map<String, String> = emptyMap(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("ts", ts)
        put("session", session)
        put("type", type)
        if (screen.isNotEmpty()) put("screen", screen)
        if (props.isNotEmpty()) {
            val obj = JSONObject()
            props.forEach { (key, value) -> obj.put(key, value) }
            put("props", obj)
        }
    }

    fun toJsonLine(): String = toJson().toString()

    companion object {
        fun fromJson(obj: JSONObject): AnalyticsEvent? = runCatching {
            val props = mutableMapOf<String, String>()
            obj.optJSONObject("props")?.let { po ->
                po.keys().forEach { key -> props[key] = po.optString(key) }
            }
            AnalyticsEvent(
                ts = obj.optLong("ts"),
                session = obj.optString("session"),
                type = obj.optString("type"),
                screen = obj.optString("screen"),
                props = props,
            )
        }.getOrNull()
    }
}

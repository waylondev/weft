package dev.waylon.weft.provider.bilibili

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * 解析「大家都在搜」（`x/web-interface/wbi/search/square`）。
 *
 * 抽成顶层 internal 函数而不是 BiliApi 的成员，是为了让单测能直接喂 JSON 字符串，
 * 不必为了验证一条字段路径去起一个 HttpClient。
 *
 * 解析原则：任何结构不符都返回空列表，不抛异常。热搜是「有更好、没有也能用」的装饰，
 * 不值得让它的解析异常污染搜索页。
 */
internal fun parseBiliHotKeywords(body: String): List<String> {
    val root = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return emptyList()
    val code = root.intOrNull("code") ?: return emptyList()
    if (code != 0) return emptyList()
    val data = root["data"] as? JsonObject ?: return emptyList()
    val trending = data["trending"] as? JsonObject ?: return emptyList()
    val list = trending["list"] as? JsonArray ?: return emptyList()
    return list
        .mapNotNull { element ->
            val node = element as? JsonObject ?: return@mapNotNull null
            node.stringOrNull("keyword")?.trim()?.takeIf { it.isNotEmpty() }
        }
        .distinct()
}

private fun JsonObject.intOrNull(key: String): Int? =
    (this[key] as? JsonPrimitive)?.content?.toIntOrNull()

private fun JsonObject.stringOrNull(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

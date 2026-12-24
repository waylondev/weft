package dev.waylon.weft.provider.bilibili

import dev.waylon.weft.core.model.ProviderError
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 评论响应解析。
 *
 * 从 `BiliApi` 里拆出来是为了能被真实响应夹具驱动：评论结构里嵌套三层
 * （data → replies → member/content），字段名一改就是"评论页永远空白"，
 * 而这种失败不会抛异常，只能靠对真实响应跑一遍才发现。
 */
internal object BiliCommentParser {

    fun parse(body: String): BiliCommentPage {
        val root = runCatching { Json.parseToJsonElement(body) as JsonObject }
            .getOrElse { throw ProviderError.UpstreamChanged("评论响应不是 JSON: ${body.take(120)}") }
        val code = root.int("code") ?: -1
        if (code != 0) {
            throw when (code) {
                -404 -> ProviderError.NotFound("评论区不存在或已关闭")
                -412 -> ProviderError.RateLimited(message = "评论区被风控拦截")
                else -> ProviderError.UpstreamChanged("评论接口返回 $code ${root.string("message").orEmpty()}")
            }
        }
        val data = root["data"] as? JsonObject ?: return BiliCommentPage(emptyList(), 0, null)
        val pageNode = data["page"] as? JsonObject
        val cursor = data["cursor"] as? JsonObject
        // 现在的评论接口只在 cursor.all_count 给总数，老接口才有 page.count
        val total = cursor?.int("all_count") ?: pageNode?.int("count") ?: 0
        val replies = data["replies"] as? JsonArray ?: JsonArray(emptyList())
        val items = replies.mapNotNull { element ->
            val node = element as? JsonObject ?: return@mapNotNull null
            val member = node["member"] as? JsonObject
            val content = (node["content"] as? JsonObject)?.string("message").orEmpty()
            if (content.isBlank() && member == null) return@mapNotNull null
            BiliComment(
                id = node.long("rpid") ?: 0L,
                user = member?.string("uname").orEmpty().ifBlank { "匿名" },
                avatar = member?.string("avatar").normalizeImageUrl(),
                content = content,
                likes = node.int("like") ?: 0,
                replies = node.int("rcount") ?: 0,
                ctimeSec = node.long("ctime") ?: 0L,
            )
        }
        // 热门评论按游标翻页：cursor.next 每页 +1，cursor.is_end 表示到底。
        // 老接口的 page.size/num 只在没有 cursor 的响应里兜底，避免两套推进逻辑并存。
        val nextPage = when {
            cursor != null -> if (cursor.string("is_end") == "true") null else cursor.int("next")
            else -> {
                val size = pageNode?.int("size") ?: items.size
                val num = pageNode?.int("num") ?: 1
                if (size > 0 && num * size < total) num + 1 else null
            }
        }
        return BiliCommentPage(items = items, total = total, nextPage = nextPage)
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonElement)?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }

    private fun JsonObject.long(key: String): Long? = string(key)?.toLongOrNull()

    private fun JsonObject.int(key: String): Int? = string(key)?.toIntOrNull()
}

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
        val cursor = data["cursor"] as? JsonObject
        // 总数只在 cursor.all_count；老端点 page.count 仅作历史夹具兜底。
        val total = cursor?.int("all_count")
            ?: (data["page"] as? JsonObject)?.int("count")
            ?: 0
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
        // cursor.next 是不透明令牌：热门多为小整数页码，最新是递减的大整数（可能超过 Int），
        // 必须原样透传，不能自增、也不能转成 Int。
        // 不能只信 cursor.is_end：游客/风控会话下 B 站会把"热门精选预览"标成 is_end=true，
        // 但 cursor.next 仍给有效游标（实测 4801 条评论首页仅 3 条、is_end=true、next=3366）。
        // 因此只在 next 为正整数时继续；next 缺失、为 0 或非数字才是真收口。
        // 若上游给了游标却整页重复，由 CommentsViewModel 按"零新增"停止，避免自动续页死循环。
        val nextCursor = cursor?.string("next")
            ?.takeIf { it.toLongOrNull()?.let { n -> n > 0 } == true }
        return BiliCommentPage(items = items, total = total, nextCursor = nextCursor)
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonElement)?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }

    private fun JsonObject.long(key: String): Long? = string(key)?.toLongOrNull()

    private fun JsonObject.int(key: String): Int? = string(key)?.toIntOrNull()
}

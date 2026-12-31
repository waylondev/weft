package dev.waylon.weft.provider.peertube

import dev.waylon.weft.core.model.Container
import dev.waylon.weft.core.model.PlaybackCandidate
import dev.waylon.weft.core.model.ProviderError
import dev.waylon.weft.core.network.WeftHttp
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** 列表项：PeerTube 的 videos / search 两个端点字段高度一致，共用一套映射。 */
internal data class PtVideo(
    /** 源站主机名（不含协议），例如 `tilvids.com`。跨站搜索时这里就是视频真正所在的实例。 */
    val host: String,
    val uuid: String,
    val name: String,
    val channel: String?,
    val thumbnailUrl: String?,
    val durationSec: Int?,
    val views: Long?,
    val year: Int?,
    /** 上游完整发布时间（ISO-8601）；[year] 只取了前四位，卡片要显示到日时用原值。 */
    val publishedAt: String?,
    val isLive: Boolean,
) {
    /** 编码成 MediaId.value：`host|uuid`。解析时按第一个 `|` 切开即可。 */
    val mediaValue: String get() = "$host|$uuid"

    companion object {
        fun decode(value: String): Pair<String, String>? {
            val index = value.indexOf('|')
            if (index <= 0 || index >= value.length - 1) return null
            val host = value.substring(0, index)
            val uuid = value.substring(index + 1)
            if (host.isBlank() || uuid.isBlank()) return null
            return host to uuid
        }
    }
}

/** 一页榜单结果 + 上游总数；[total] 缺失时调用方退回“本页满员才有下一页”。 */
internal data class PtListing(
    val items: List<PtVideo>,
    val total: Long?,
)

/** 详情页需要的取流信息。 */
internal data class PtDetail(
    val name: String,
    val description: String?,
    val channel: String?,
    val thumbnailUrl: String?,
    val durationSec: Int?,
    val publishedYear: Int?,
    val isLive: Boolean,
    /** 上游内容分类 id（PeerTube 官方枚举）；拿不到时为 null，相关推荐退化为空。 */
    val categoryId: Int?,
    val candidates: List<PlaybackCandidate>,
)

/**
 * PeerTube 公开接口封装。
 *
 * 只用三类端点，全部免 key 免登录：
 * - `{host}/api/v1/videos`：热门 / 内容分类（categoryOneOf）列表与分页，同分类推荐也复用它；
 * - `sepiasearch.org/api/v1/search/videos`：整个联邦的全局搜索；
 * - `{host}/api/v1/videos/{uuid}`：详情 + 取流地址。
 *
 * 为什么搜索走 sepiasearch 而首页走单实例：单实例内容量有限（tilvids 只有几千条），
 * 只搜单站等于把一个"联邦网络"降级成一个"小站点"；而 sepiasearch 本身就是官方的
 * 全局索引，返回里带原始 `url`，可以据此还原出视频真正落在哪个实例上。
 */
internal class PeerTubeApi(private val http: WeftHttp) {

    suspend fun listing(
        host: String,
        sort: String,
        count: Int,
        start: Int = 0,
        categoryId: Int? = null,
    ): PtListing {
        // start 是上游的偏移量（从 0 起），与搜索端点一致；不传时默认第一页。
        // categoryOneOf 是 PeerTube 的分类过滤参数（旧的 category= 会被静默忽略，实测）。
        val url = listingUrl(host, sort, count, start, categoryId)
        return parseListing(http.getText(url), fallbackHost = host)
    }

    suspend fun searchGlobal(
        keyword: String,
        count: Int,
        start: Int,
        sort: String? = null,
    ): List<PtVideo> = parseVideos(
        http.getText(searchUrl(keyword, count, start, sort), timeoutMs = 8_000),
        fallbackHost = null,
    )

    /**
     * 联邦搜索 URL 单独抽出：`sort` 取值必须是实测生效的参数（`-createdAt` / `-views`），
     * 综合排序不传 sort（联邦相关度）。放在实例上便于纯单测，不发网络。
     */
    internal fun searchUrl(keyword: String, count: Int, start: Int, sort: String?): String = buildString {
        append("https://sepiasearch.org/api/v1/search/videos?search=")
        append(percentEncode(keyword))
        append("&count=$count&start=$start&nsfw=false&isLive=false")
        if (sort != null) append("&sort=").append(sort)
    }

    suspend fun detail(host: String, uuid: String): PtDetail {
        val body = http.getText("https://$host/api/v1/videos/$uuid", timeoutMs = 8_000)
        return parseDetail(body, host)
    }

    companion object {

        /** 列表 URL 单独抽出：分类参数拼错（category vs categoryOneOf）在真机上只会表现为"分区没过滤"。 */
        internal fun listingUrl(
            host: String,
            sort: String,
            count: Int,
            start: Int,
            categoryId: Int?,
        ): String = buildString {
            append("https://$host/api/v1/videos?sort=$sort&count=$count&start=$start&nsfw=false&isLive=false")
            if (categoryId != null) append("&categoryOneOf=$categoryId")
        }

        /** 榜单端点：除了 data 列表还带 total，用于精确判断有没有下一页。 */
        fun parseListing(body: String, fallbackHost: String?): PtListing {
            val root = runCatching { Json.parseToJsonElement(body).jsonObjectOrNull() }.getOrNull()
                ?: throw ProviderError.UpstreamChanged("PeerTube 返回非 JSON")
            val total = root.scalar("total")?.toLongOrNull()
            return PtListing(parseVideos(body, fallbackHost), total)
        }

        fun parseVideos(body: String, fallbackHost: String?): List<PtVideo> {
            val root = runCatching { Json.parseToJsonElement(body).jsonObjectOrNull() }.getOrNull()
                ?: throw ProviderError.UpstreamChanged("PeerTube 返回非 JSON")
            val data = root["data"] as? JsonArray
                ?: throw ProviderError.UpstreamChanged("PeerTube 缺少 data 数组")
            return data.mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                val uuid = obj.scalar("uuid") ?: return@mapNotNull null
                val host = obj.scalar("url")?.let(::hostOf) ?: fallbackHost ?: return@mapNotNull null
                PtVideo(
                    host = host,
                    uuid = uuid,
                    name = obj.scalar("name") ?: return@mapNotNull null,
                    channel = (obj["channel"] as? JsonObject)?.scalar("displayName"),
                    thumbnailUrl = obj.scalar("thumbnailPath")?.let { "https://$host$it" },
                    durationSec = obj.scalar("duration")?.toIntOrNull(),
                    views = obj.scalar("views")?.toLongOrNull(),
                    publishedAt = obj.scalar("publishedAt"),
                    year = obj.scalar("publishedAt")?.take(4)?.toIntOrNull(),
                    isLive = obj.scalar("isLive") == "true",
                )
            }
        }

        fun parseDetail(body: String, host: String): PtDetail {
            val obj = runCatching { Json.parseToJsonElement(body).jsonObjectOrNull() }.getOrNull()
                ?: throw ProviderError.UpstreamChanged("PeerTube 详情返回非 JSON")
            val uuid = obj.scalar("uuid")
                ?: throw ProviderError.UpstreamChanged("PeerTube 详情缺少 uuid")

            val candidates = mutableListOf<PlaybackCandidate>()
            // HLS 优先：PeerTube 的 progressive 文件常常只有 "Audio only" 一条，直接播会没画面
            val streaming = obj["streamingPlaylists"] as? JsonArray
            streaming?.forEach { element ->
                val playlist = element as? JsonObject ?: return@forEach
                val playlistUrl = playlist.scalar("playlistUrl") ?: return@forEach
                val heights = (playlist["files"] as? JsonArray)
                    ?.mapNotNull { file -> (file as? JsonObject)?.resolutionHeight() }
                    ?.filter { it > 0 }
                    .orEmpty()
                candidates += PlaybackCandidate(
                    url = playlistUrl,
                    container = Container.HLS,
                    height = heights.maxOrNull(),
                )
            }

            (obj["files"] as? JsonArray)?.forEach { element ->
                val file = element as? JsonObject ?: return@forEach
                val fileUrl = file.scalar("fileUrl") ?: return@forEach
                // id == 0 是「仅音频」，没有画面，不能当视频候选
                val id = file.resolutionHeight() ?: 0
                if (id <= 0) return@forEach
                candidates += PlaybackCandidate(
                    url = fileUrl,
                    container = Container.PROGRESSIVE,
                    height = id,
                )
            }

            if (candidates.isEmpty()) {
                throw ProviderError.NotFound("该视频没有可播放文件（可能仍在转码，uuid=$uuid）")
            }

            return PtDetail(
                name = obj.scalar("name") ?: uuid,
                description = obj.scalar("description")?.take(600),
                channel = (obj["channel"] as? JsonObject)?.scalar("displayName"),
                thumbnailUrl = obj.scalar("thumbnailPath")?.let { "https://$host$it" },
                durationSec = obj.scalar("duration")?.toIntOrNull(),
                publishedYear = obj.scalar("publishedAt")?.take(4)?.toIntOrNull(),
                isLive = obj.scalar("isLive") == "true",
                categoryId = (obj["category"] as? JsonObject)?.scalar("id")?.toIntOrNull(),
                // 高码率在前，播放器按 height 降级即可
                candidates = candidates.sortedByDescending { it.height ?: 0 },
            )
        }

        /** 从 `https://host/videos/watch/uuid` 里取 host。 */
        fun hostOf(url: String): String? {
            val afterScheme = url.substringAfter("://", missingDelimiterValue = "")
            if (afterScheme.isEmpty()) return null
            val host = afterScheme.substringBefore('/')
            return host.takeIf { it.isNotBlank() && '.' in it }
        }

        private fun percentEncode(value: String): String = buildString {
            for (byte in value.encodeToByteArray()) {
                val int = byte.toInt() and 0xFF
                val char = int.toChar()
                if (char in 'A'..'Z' || char in 'a'..'z' || char in '0'..'9' || char == '-' || char == '_' || char == '.' || char == '~') {
                    append(char)
                } else {
                    append('%').append(HEX[int shr 4]).append(HEX[int and 0x0F])
                }
            }
        }

        private const val HEX = "0123456789ABCDEF"
    }
}

private fun kotlinx.serialization.json.JsonElement.jsonObjectOrNull(): JsonObject? = this as? JsonObject

/**
 * 取任意标量的文本形式。
 *
 * 刻意不区分 string / number / bool：PeerTube 同一个字段在不同版本里类型会漂
 * （`duration` 有时是数字有时是字符串），按类型严格判断会让整条数据静默消失。
 */
private fun JsonObject.scalar(key: String): String? =
    (this[key] as? JsonPrimitive)?.content

/** 取一个文件节点的画面高度；`Audio only`（id=0）与缺失都返回 0。 */
private fun JsonObject.resolutionHeight(): Int? {
    val node = this["resolution"] ?: return null
    val asObject = node as? JsonObject
    // id 是数字不是字符串，不能走 scalar 的字符串假设
    if (asObject != null) return (asObject["id"] as? JsonPrimitive)?.content?.toIntOrNull()
    return (node as? JsonPrimitive)?.content?.toIntOrNull()
}

package dev.waylon.weft.provider.bilibili

import dev.waylon.weft.core.model.Container
import dev.waylon.weft.core.model.ProviderError
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive

/** 直播间（列表页与详情页共用）。 */
internal data class BiliLiveRoom(
    val roomId: Long,
    val title: String,
    val anchor: String,
    val cover: String,
    val area: String?,
    val online: Long,
    val live: Boolean = true,
)

/** 一路直播流。 */
internal data class BiliLiveStream(
    val url: String,
    val container: Container,
)

/**
 * 取流结果。
 *
 * "没开播"必须和"取流失败"分开：前者对用户是一句正常的人话（主播现在没开播），
 * 后者才是可重试的错误。合并成一个 null 会让 UI 只能给出"加载失败"。
 */
internal sealed interface BiliLiveResult {
    data class OnAir(val stream: BiliLiveStream) : BiliLiveResult
    data object Offline : BiliLiveResult
}

/**
 * 直播接口解析。
 *
 * 三件事都在这里做完，是为了让"取不到流"的判定能被测试固定：
 * 1. 首页 `index/getList` 的 `room_list` 是"模块 → 房间数组"的两层结构；
 * 2. 取流 `getRoomPlayInfo` 会同时给 flv / ts / fmp4 三套，得自己挑；
 * 3. 未开播时接口照样返回 200，只是没有可用码流——这必须当成"没开播"，
 *    而不是"网络错误"，否则用户会反复重试一个永远不会通的地址。
 */
internal object BiliLiveParser {

    /** fmp4 > ts > flv：HLS 起播快、抗抖动，fmp4 比 ts 省一层封装。 */
    private fun rank(protocol: String, format: String): Int = when {
        protocol == "http_hls" && format.startsWith("fmp4") -> 0
        protocol == "http_hls" -> 1
        protocol == "http_stream" -> 2
        else -> 3
    }

    fun parseRooms(body: String): List<BiliLiveRoom> {
        val root = rootOf(body)
        if ((root.int("code") ?: -1) != 0) return emptyList()
        val data = root["data"] as? JsonObject ?: return emptyList()
        val modules = data["room_list"] as? JsonArray ?: return emptyList()
        val rooms = mutableListOf<BiliLiveRoom>()
        for (module in modules) {
            val list = (module as? JsonObject)?.get("list") as? JsonArray ?: continue
            for (element in list) {
                val node = element as? JsonObject ?: continue
                val roomId = node.long("roomid") ?: continue
                val title = node.string("title").orEmpty().ifBlank { "房间 $roomId" }
                rooms += BiliLiveRoom(
                    roomId = roomId,
                    title = title,
                    anchor = node.string("uname").orEmpty(),
                    cover = node.string("cover").normalizeImageUrl(),
                    area = node.string("area_v2_name")?.takeIf { it.isNotBlank() },
                    online = node.long("online") ?: 0,
                    live = true,
                )
            }
        }
        // 同一房间可能同时出现在多个模块里，按在线人数排序并去重
        return rooms.distinctBy { it.roomId }.sortedByDescending { it.online }
    }

    /**
     * 分页版直播列表的解析：`data` 直接就是房间数组。
     *
     * 为什么不用看起来更"官配"的 `second/getList`：它要 WBI 签名，未签名一律 `-352`（真机实测），
     * 而 `room/v1/room/get_user_recommend` 带普通 UA + Referer 就能翻页，字段也齐（封面、标题、主播、人气）。
     * 首页那个 `index/getList` 是策划好的推荐位、不分页——所以首屏用它保质感，往下翻用这里保数量。
     */
    fun parseRecommendRooms(body: String): Pair<List<BiliLiveRoom>, Boolean> {
        val root = rootOf(body)
        if ((root.int("code") ?: -1) != 0) return emptyList<BiliLiveRoom>() to false
        val list = root["data"] as? JsonArray ?: return emptyList<BiliLiveRoom>() to false
        val rooms = list.mapNotNull { element ->
            val node = element as? JsonObject ?: return@mapNotNull null
            val roomId = node.long("roomid") ?: node.long("room_id") ?: return@mapNotNull null
            BiliLiveRoom(
                roomId = roomId,
                title = node.string("title").orEmpty().ifBlank { "房间 $roomId" },
                anchor = node.string("uname").orEmpty(),
                cover = (node.string("user_cover") ?: node.string("system_cover"))
                    .orEmpty().normalizeImageUrl(),
                area = node.string("areaName")?.takeIf { it.isNotBlank() },
                online = node.long("online") ?: 0,
                live = true,
            )
        }.distinctBy { it.roomId }
        // 拿满一页就认为还能翻：这个接口没有 has_more 字段。
        return rooms to rooms.isNotEmpty()
    }

    fun parseStream(body: String): BiliLiveStream? {
        val root = rootOf(body)
        if ((root.int("code") ?: -1) != 0) return null
        val data = root["data"] as? JsonObject ?: return null
        // live_status != 1 就是没开播（2 是轮播）
        if ((data.int("live_status") ?: 0) != 1) return null
        val playurl = ((data["playurl_info"] as? JsonObject)
            ?.get("playurl") as? JsonObject)
            ?.get("stream") as? JsonArray
            ?: return null

        data class Picked(val rank: Int, val qn: Int, val url: String, val container: Container)

        val candidates = mutableListOf<Picked>()
        for (streamNode in playurl) {
            val stream = streamNode as? JsonObject ?: continue
            val protocol = stream.string("protocol_name").orEmpty()
            val formats = stream["format"] as? JsonArray ?: continue
            for (formatNode in formats) {
                val format = formatNode as? JsonObject ?: continue
                val formatName = format.string("format_name").orEmpty()
                val codecs = format["codec"] as? JsonArray ?: continue
                for (codecNode in codecs) {
                    val codec = codecNode as? JsonObject ?: continue
                    val base = codec.string("base_url").orEmpty()
                    val urlInfo = (codec["url_info"] as? JsonArray)?.firstOrNull() as? JsonObject ?: continue
                    val host = urlInfo.string("host").orEmpty()
                    val extra = urlInfo.string("extra").orEmpty()
                    if (base.isBlank() || host.isBlank()) continue
                    // avc 优先：电视盒子对 hevc 硬解支持参差不齐
                    if (codec.string("codec_name") != "avc") continue
                    candidates += Picked(
                        rank = rank(protocol, formatName),
                        qn = codec.int("current_qn") ?: 0,
                        url = host + base + extra,
                        container = if (protocol == "http_hls") Container.HLS else Container.PROGRESSIVE,
                    )
                }
            }
        }
        val best = candidates.minWithOrNull(
            compareBy<Picked> { it.rank }.thenByDescending { it.qn },
        ) ?: return null
        return BiliLiveStream(url = best.url, container = best.container)
    }

    private fun rootOf(body: String): JsonObject = runCatching {
        Json.parseToJsonElement(body) as JsonObject
    }.getOrElse { throw ProviderError.UpstreamChanged("直播响应不是 JSON: ${body.take(120)}") }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonElement)?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }

    private fun JsonObject.long(key: String): Long? = string(key)?.toLongOrNull()

    private fun JsonObject.int(key: String): Int? = string(key)?.toIntOrNull()
}

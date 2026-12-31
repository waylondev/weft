package dev.waylon.weft.provider.subscription

import dev.waylon.weft.core.model.ProviderError
import dev.waylon.weft.core.network.WeftHttp
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** 列表里的一条。字段名跟 CMS v10 的 JSON 一一对应，不臆造。 */
internal data class VodItem(
    val id: String,
    val title: String,
    val poster: String?,
    val remarks: String?,
    val year: Int?,
    val typeName: String?,
)

internal data class VodPage(
    val items: List<VodItem>,
    val page: Int,
    val pageCount: Int,
    /** 服务端回显的每页条数（苹果CMS 的 `limit` 字段）；缺失为 0，分页启发式据此判断是否满页。 */
    val limit: Int = 0,
)

internal data class VodEpisode(
    val title: String,
    val url: String,
)

/** 一个播放线路（vod_play_from 的一列）。 */
internal data class VodLine(
    val from: String,
    val episodes: List<VodEpisode>,
)

internal data class VodDetail(
    val id: String,
    val title: String,
    val poster: String?,
    val summary: String?,
    val year: Int?,
    val area: String?,
    val typeName: String?,
    val remarks: String?,
    val lines: List<VodLine>,
) {
    /** 多条线路拉平成一串，分集编号对全片连续，播放页「下一集」才不用管线路。 */
    val episodes: List<VodEpisode> get() = lines.flatMap { it.episodes }
}

/**
 * CMS v10（苹果CMS / 海洋CMS）采集接口的读写。
 *
 * 这类接口的字段极不稳定：同一个 `ac=detail` 在不同站点上有的给 `vod_play_url`，
 * 有的给 `vod_play_url` + `vod_play_from`，有的干脆只给 `vod_url`。所以解析全部走
 * 容错读取（缺字段就是 null），拿不到内容时抛 [ProviderError.UpstreamChanged]，
 * 而不是让序列化异常穿到 UI 上。
 */
internal class CmsApi(private val http: WeftHttp) {

    suspend fun list(
        source: CmsSource,
        page: Int,
        typeId: String? = null,
        limit: Int? = null,
    ): VodPage {
        val url = buildUrl(
            source.api,
            buildList {
                add("ac" to "videolist")
                add("pg" to page.toString())
                if (limit != null && limit > 0) add("limit" to limit.toString())
                if (!typeId.isNullOrBlank()) add("t" to typeId)
            },
        )
        return parseList(fetch(url))
    }

    suspend fun search(source: CmsSource, keyword: String, page: Int): VodPage {
        val url = buildUrl(
            source.api,
            listOf("ac" to "videolist", "wd" to keyword, "pg" to page.toString()),
        )
        return parseList(fetch(url))
    }

    suspend fun detail(source: CmsSource, vodId: String): VodDetail {
        val url = buildUrl(source.api, listOf("ac" to "detail", "ids" to vodId))
        return parseDetail(fetch(url), vodId)
    }

    private suspend fun fetch(url: String): String = try {
        http.getText(url, timeoutMs = 10_000)
    } catch (e: ProviderError) {
        throw e
    } catch (e: Exception) {
        throw ProviderError.Network("采集接口不可用：${e.message}")
    }

    companion object {

        /** 拼查询串。采集地址本身常带 `?`，直接拼 `&` 会拼坏，所以统一在这里处理。 */
        internal fun buildUrl(base: String, params: List<Pair<String, String>>): String {
            val clean = base.trim()
            val hash = clean.indexOf('#')
            val noFragment = if (hash >= 0) clean.substring(0, hash) else clean
            val query = params.joinToString("&") { (k, v) -> "$k=${encode(v)}" }
            val sep = when {
                !noFragment.contains('?') -> "?"
                noFragment.endsWith("?") || noFragment.endsWith("&") -> ""
                else -> "&"
            }
            return noFragment + sep + query
        }

        /**
         * 标准 percent-encoding（UTF-8）。
         *
         * 中文关键词必须真正编码：只处理空格和 `&` 的话，中文会原样进 URL，
         * Ktor 那边再编一次就成了双重编码，采集站按 `%E6%B5%8B` 去匹配就拼不出结果。
         */
        internal fun encode(value: String): String {
            val builder = StringBuilder(value.length * 3)
            value.encodeToByteArray().forEach { byte ->
                val code = byte.toInt() and 0xFF
                val ch = code.toChar()
                if (ch.isLetterOrDigit() && code < 128 || ch in "-_.~") {
                    builder.append(ch)
                } else {
                    builder.append('%')
                    builder.append(HEX[code shr 4])
                    builder.append(HEX[code and 0x0F])
                }
            }
            return builder.toString()
        }

        private const val HEX = "0123456789ABCDEF"
        internal const val DEFAULT_PAGE_SIZE = 24

        internal fun parseList(body: String): VodPage {
            val root = rootOrNull(body) ?: throw ProviderError.UpstreamChanged("采集接口返回的不是 JSON")
            val list = (root["list"] as? JsonArray)?.mapNotNull { item ->
                val obj = item as? JsonObject ?: return@mapNotNull null
                val id = obj.str("vod_id") ?: return@mapNotNull null
                val name = obj.str("vod_name") ?: return@mapNotNull null
                VodItem(
                    id = id,
                    title = name,
                    poster = obj.str("vod_pic")?.takeIf { it.startsWith("http") },
                    remarks = obj.str("vod_remarks"),
                    year = obj.str("vod_year")?.take(4)?.toIntOrNull(),
                    typeName = obj.str("vod_class") ?: obj.str("type_name"),
                )
            }.orEmpty()
            val page = root["page"]?.toString()?.trim('"')?.toIntOrNull() ?: 1
            val pageCount = root["pagecount"]?.toString()?.trim('"')?.toIntOrNull() ?: 0
            val limit = root.int("limit") ?: 0
            return VodPage(items = list, page = page, pageCount = pageCount, limit = limit)
        }

        internal fun parseDetail(body: String, fallbackId: String): VodDetail {
            val root = rootOrNull(body) ?: throw ProviderError.UpstreamChanged("详情接口返回的不是 JSON")
            val obj = (root["list"] as? JsonArray)?.firstOrNull() as? JsonObject
                ?: throw ProviderError.NotFound("该内容在采集接口里已不存在")
            val id = obj.str("vod_id") ?: fallbackId
            val froms = obj.str("vod_play_from")?.split("$$$").orEmpty()
            val urls = obj.str("vod_play_url")?.split("$$$").orEmpty()
            val lines = urls.mapIndexed { index, raw ->
                VodLine(
                    from = froms.getOrNull(index)?.trim().orEmpty().ifBlank { "线路${index + 1}" },
                    episodes = parsePlayUrl(raw),
                )
            }.filter { it.episodes.isNotEmpty() }
            return VodDetail(
                id = id,
                title = obj.str("vod_name") ?: "未命名",
                poster = obj.str("vod_pic")?.takeIf { it.startsWith("http") },
                summary = (obj.str("vod_blurb") ?: obj.str("vod_content"))?.stripTags()?.take(400),
                year = obj.str("vod_year")?.take(4)?.toIntOrNull(),
                area = obj.str("vod_area"),
                typeName = obj.str("vod_class") ?: obj.str("type_name"),
                remarks = obj.str("vod_remarks"),
                lines = lines,
            )
        }

        /** `第01集$http://a.m3u8#第02集$http://b.m3u8`；也兼容只有 URL、没有名字的写法。 */
        internal fun parsePlayUrl(raw: String): List<VodEpisode> = raw
            .split('#')
            .mapNotNull { segment ->
                val text = segment.trim()
                if (text.isEmpty() || text == "$$$") return@mapNotNull null
                val cut = text.lastIndexOf('$')
                if (cut < 0) {
                    if (!text.startsWith("http")) return@mapNotNull null
                    VodEpisode(title = "", url = text)
                } else {
                    val name = text.substring(0, cut).trim()
                    val url = text.substring(cut + 1).trim()
                    if (!url.startsWith("http")) return@mapNotNull null
                    VodEpisode(title = name, url = url)
                }
            }

        /**
         * CMS 单站分页是否还有下一页（纯决策，便于单测）。
         *
         * 优先信任服务端 `pagecount`；它缺失时（部分老采集站不回总页数），
         * 只有「本页确实取满服务端页大小」才试探下一页，空页 / 短页立即判底，
         * 避免把同一批数据重复拼接或无限翻空页。
         */
        internal fun cmsNextPage(
            page: Int,
            pageCount: Int,
            returned: Int,
            pageSize: Int,
        ): Int? {
            if (pageCount > 0) return if (page < pageCount) page + 1 else null
            val size = pageSize.takeIf { it > 0 } ?: DEFAULT_PAGE_SIZE
            return if (returned > 0 && returned >= size) page + 1 else null
        }

        internal fun rootOrNull(body: String): JsonObject? = try {
            Json.parseToJsonElement(body.trim().removePrefix("\uFEFF")) as? JsonObject
        } catch (e: Exception) {
            null
        }
    }
}

internal fun JsonObject.str(name: String): String? {
    val element = this[name] ?: return null
    val primitive = element as? JsonPrimitive ?: return null
    val value = primitive.contentOrNull?.trim().orEmpty()
    return value.ifBlank { null }
}

internal fun JsonObject.int(name: String): Int? =
    (this[name] as? JsonPrimitive)?.contentOrNull?.trim()?.toIntOrNull()

private fun String.stripTags(): String = replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim()

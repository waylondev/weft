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
    /**
     * 当响应其实是 TVBox/LibreTV 订阅配置（含 `sites`/`urls`）而不是 CMS 列表时，
     * 原样带回配置文本，由上层把这条被误判成 CMS 的地址升级为多站聚合；正常列表为 null。
     * 复用本次业务请求的响应，不额外发一次"探测"请求。
     */
    val configBody: String? = null,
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
    /** 苹果 CMS 分类 id（vod_type_id / type_id），用于同分类相关推荐；缺失为 null。 */
    val typeId: String?,
    val remarks: String?,
    val lines: List<VodLine>,
) {
    /** 多条线路拉平成一串，分集编号对全片连续，播放页「下一集」才不用管线路。 */
    val episodes: List<VodEpisode> get() = lines.flatMap { it.episodes }
}

/**
 * CMS v10（苹果CMS / 海洋CMS）采集接口的读写。
 *
 * 这类接口的字段极不稳定：同一个 `ac=detail` 在不同站点上，`vod_play_from` 与
 * `vod_play_url` 的线路数可能对不上，封面 / 播放地址也可能是 `//host`、`/path` 形式的
 * 相对地址。所以解析全部走容错读取（缺字段就是 null、可无歧义的相对地址按站点 origin 补全），
 * 拿不到内容时抛 [ProviderError.UpstreamChanged]，而不是让序列化异常穿到 UI 上。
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
        return parseList(fetch(url), source.api)
    }

    suspend fun search(source: CmsSource, keyword: String, page: Int): VodPage {
        val url = buildUrl(
            source.api,
            listOf("ac" to "videolist", "wd" to keyword, "pg" to page.toString()),
        )
        return parseList(fetch(url), source.api)
    }

    suspend fun detail(source: CmsSource, vodId: String): VodDetail {
        val url = buildUrl(source.api, listOf("ac" to "detail", "ids" to vodId))
        return parseDetail(fetch(url), vodId, source.api)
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
            val endpoint = normalizeJsonEndpoint(noFragment)
            val query = params.joinToString("&") { (k, v) -> "$k=${encode(v)}" }
            val sep = when {
                !noFragment.contains('?') -> "?"
                noFragment.endsWith("?") || noFragment.endsWith("&") -> ""
                else -> "&"
            }
            return endpoint + sep + query
        }

        /**
         * 苹果 CMS 采集端点用路径段 `/at/json|xml/` 或查询 `at=json|xml` 选择输出格式。
         * 真实 TVBox 订阅里存在 `type=0` 却给 `/at/xml/` 的站（声明类型与实际格式不一致）；
         * 本客户端只实现 JSON，故发请求前把显式 XML 输出改写为 JSON——这是同一标准接口的合法
         * 格式参数，不是臆造能力。服务端若不支持 JSON，会在响应解析处得到明确错误，不静默按 XML 解析。
         */
        internal fun normalizeJsonEndpoint(api: String): String = api
            .replace(Regex("(/at/)xml(?=/|\\?|$)", RegexOption.IGNORE_CASE), "$1json")
            .replace(Regex("([?&]at=)xml(?=&|$)", RegexOption.IGNORE_CASE), "$1json")

        /** 非 JSON 响应的可操作错误：明确区分「返回了 XML」与一般的网关 / HTML 错误页。 */
        internal fun nonJsonError(body: String): ProviderError.UpstreamChanged {
            val head = body.trimStart().take(200)
            val isXml = head.startsWith("<?xml", ignoreCase = true) ||
                head.startsWith("<rss", ignoreCase = true) ||
                head.startsWith("<list", ignoreCase = true) ||
                head.startsWith("<vod", ignoreCase = true)
            return if (isXml) {
                ProviderError.UpstreamChanged("采集站返回的是 XML 接口，当前版本仅支持苹果 CMS JSON；可把订阅地址中的 at/xml 改为 at/json 后重试")
            } else {
                ProviderError.UpstreamChanged("采集接口返回的不是 JSON")
            }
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

        internal fun parseList(body: String, baseApi: String = ""): VodPage {
            val root = rootOrNull(body) ?: throw nonJsonError(body)
            // 无 .json 后缀的订阅地址在添加时被按 CMS 记录；若实际返回的是 TVBox 配置，
            // 不能当成"空列表 / 已到底"，而是把配置体交给上层展开成多站聚合。
            if (isSubscriptionConfig(root)) {
                return VodPage(emptyList(), page = 1, pageCount = 0, configBody = body)
            }
            val list = (root["list"] as? JsonArray)?.mapNotNull { item ->
                val obj = item as? JsonObject ?: return@mapNotNull null
                val id = obj.str("vod_id") ?: return@mapNotNull null
                val name = obj.str("vod_name") ?: return@mapNotNull null
                VodItem(
                    id = id,
                    title = name,
                    poster = resolveAbsolute(baseApi, obj.str("vod_pic")),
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

        internal fun parseDetail(body: String, fallbackId: String, baseApi: String = ""): VodDetail {
            val root = rootOrNull(body) ?: throw ProviderError.UpstreamChanged("详情接口返回的不是 JSON")
            val obj = (root["list"] as? JsonArray)?.firstOrNull() as? JsonObject
                ?: throw ProviderError.NotFound("该内容在采集接口里已不存在")
            val id = obj.str("vod_id") ?: fallbackId
            val froms = obj.str("vod_play_from")?.split("$$$").orEmpty()
            val urls = obj.str("vod_play_url")?.split("$$$").orEmpty()
            val lines = urls.mapIndexed { index, raw ->
                VodLine(
                    from = froms.getOrNull(index)?.trim().orEmpty().ifBlank { "线路${index + 1}" },
                    episodes = parsePlayUrl(raw, baseApi),
                )
            }.filter { it.episodes.isNotEmpty() }
            return VodDetail(
                id = id,
                title = obj.str("vod_name") ?: "未命名",
                poster = resolveAbsolute(baseApi, obj.str("vod_pic")),
                summary = (obj.str("vod_blurb") ?: obj.str("vod_content"))?.stripTags()?.take(400),
                year = obj.str("vod_year")?.take(4)?.toIntOrNull(),
                area = obj.str("vod_area"),
                typeName = obj.str("vod_class") ?: obj.str("type_name"),
                typeId = obj.str("type_id") ?: obj.str("vod_type_id"),
                remarks = obj.str("vod_remarks"),
                lines = lines,
            )
        }

        /**
         * `第01集$http://a.m3u8#第02集$http://b.m3u8`；也兼容只有 URL、没有名字的写法。
         * 相对 / 协议相对地址按 [baseApi] 的站点 origin 补全；无法无歧义补全的（如裸相对路径）丢弃。
         */
        internal fun parsePlayUrl(raw: String, baseApi: String = ""): List<VodEpisode> = raw
            .split('#')
            .mapNotNull { segment ->
                val text = segment.trim()
                if (text.isEmpty() || text == "$$$") return@mapNotNull null
                val cut = text.lastIndexOf('$')
                if (cut < 0) {
                    val resolved = resolveAbsolute(baseApi, text) ?: return@mapNotNull null
                    VodEpisode(title = "", url = resolved)
                } else {
                    val name = text.substring(0, cut).trim()
                    val url = text.substring(cut + 1).trim()
                    val resolved = resolveAbsolute(baseApi, url) ?: return@mapNotNull null
                    VodEpisode(title = name, url = resolved)
                }
            }

        /**
         * 把采集接口里的封面 / 播放地址补成绝对 URL（苹果 CMS 常见 `//cdn/x.jpg`、`/upload/x.jpg`）：
         * - `http(s)://` 原样返回；
         * - `//host/path` 协议相对：沿用 [baseApi] 的 scheme；
         * - `/path` 根相对：补 [baseApi] 的 `scheme://host[:port]`（不含 api 路径）；
         * - 其余（`mac:` 附件协议、不带前导 `/` 的裸相对路径、空值）返回 null——
         *   前者需要站点独立图片域名、后者可能相对播放页而非接口，缺少依据时不臆造错误地址。
         */
        internal fun resolveAbsolute(baseApi: String?, raw: String?): String? {
            val url = raw?.trim().orEmpty()
            if (url.isEmpty()) return null
            if (url.startsWith("http://", ignoreCase = true) ||
                url.startsWith("https://", ignoreCase = true)
            ) {
                return url
            }
            val base = baseApi?.trim().orEmpty()
            val scheme = if (base.startsWith("https://", ignoreCase = true)) "https" else "http"
            val authority = base.substringAfter("://", "").substringBefore('/')
            val origin = authority.takeIf { it.isNotEmpty() }?.let { "$scheme://$it" }
            return when {
                url.startsWith("//") -> "$scheme:$url"
                url.startsWith("/") && origin != null -> origin + url
                else -> null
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

        /**
         * 识别 TVBox / LibreTV 订阅配置根对象：带 `sites[]` 或 `urls[]` 数组，且不是 CMS 列表响应
         * （CMS 列表的标志是 `list[]`）。与 [SubscriptionParse.looksLikeCmsList] 互为反向兜底，
         * 用于"地址后缀与实际格式不符"时的运行时自愈。
         */
        internal fun isSubscriptionConfig(root: JsonObject): Boolean {
            val hasSites = root["sites"] is JsonArray
            val hasUrls = root["urls"] is JsonArray
            return (hasSites || hasUrls) && root["list"] !is JsonArray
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

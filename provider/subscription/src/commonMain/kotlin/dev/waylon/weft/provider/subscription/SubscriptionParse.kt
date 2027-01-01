package dev.waylon.weft.provider.subscription

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * TVBox / LibreTV 订阅配置的归一化解析。
 *
 * 一个订阅 JSON 可能同时包含：
 * - 内联 `sites[]`：每个站点是一条采集 / 爬虫配置；
 * - 顶层 `urls[]`：多个「子订阅仓」地址（字符串或 `{url,name}`），需要再拉一层。
 *
 * 本文件只做**纯解析与合并**（不发网络请求），网络递归在 [SubscriptionProvider]。
 * 不下载、不执行 JS/Python 爬虫（`type=3/4` 或 `csp_` 开头），也不解析 CMS XML（`type=1`），
 * 而是把它们计入 [SubscriptionSkipped]，由调用方向用户诚实说明，不伪装成可播源。
 */

/** 订阅里的一个原始站点；[key] 是上游 `site.key`，跨仓可能重复，全局化在 [mergeSources]。 */
internal data class RawSite(
    val key: String,
    val name: String,
    val api: String,
    val type: Int?,
    /** 是否参与聚合搜索（TVBox `searchable`，缺省可搜）；只影响搜索，不影响分类浏览。 */
    val searchable: Boolean = true,
)

/** 被跳过站点的分类计数。 */
internal data class SubscriptionSkipped(
    val disabled: Int = 0,
    /** JS / Python 爬虫（type=3/4 或 csp_ 前缀）：不下载 jar/ext、不执行脚本。 */
    val jsPython: Int = 0,
    /** CMS XML 接口（type=1）：当前只实现 CMS JSON，暂不解析。 */
    val xml: Int = 0,
    /** 缺名称 / 非 http 且无法识别 / 非 CMS 地址等。 */
    val invalid: Int = 0,
) {
    val total: Int get() = disabled + jsPython + xml + invalid

    fun plus(other: SubscriptionSkipped): SubscriptionSkipped = SubscriptionSkipped(
        disabled = disabled + other.disabled,
        jsPython = jsPython + other.jsPython,
        xml = xml + other.xml,
        invalid = invalid + other.invalid,
    )
}

/** 一个订阅 JSON 的解析结果。 */
internal data class ParsedSubscription(
    val sites: List<RawSite>,
    val childUrls: List<String>,
    val skipped: SubscriptionSkipped,
) {
    /** 既没有内联站点也没有子仓，调用方可据此做「其实是单个 CMS 地址」的兜底探测。 */
    val isEmpty: Boolean get() = sites.isEmpty() && childUrls.isEmpty()
}

/** 一个仓（根订阅或某个 `urls[]` 子仓）的解析结果；[parsed] 为 null 表示该仓拉取 / 解析失败。 */
internal data class RepoSites(
    val repoToken: String,
    val parsed: ParsedSubscription?,
)

/** 多仓合并后的可播站点与统计。 */
internal data class MergedSources(
    val sources: List<CmsSource>,
    val skipped: SubscriptionSkipped,
    val failedRepos: Int,
)

internal object SubscriptionParse {

    /** 解析一个订阅 JSON 文本；非 JSON / 空对象返回空结果而不是抛异常。 */
    fun parse(body: String): ParsedSubscription {
        val root = CmsApi.rootOrNull(body)
            ?: return ParsedSubscription(emptyList(), emptyList(), SubscriptionSkipped())

        var skipped = SubscriptionSkipped()
        val sites = mutableListOf<RawSite>()
        (root["sites"] as? JsonArray).orEmpty().forEach { element ->
            val obj = element as? JsonObject ?: return@forEach
            when (val decision = classify(obj)) {
                is Classified.Include -> sites += decision.site
                is Classified.Skip -> skipped = skipped.add(decision.reason)
            }
        }
        val childUrls = parseChildUrls(root["urls"] as? JsonArray)
        return ParsedSubscription(sites, childUrls, skipped)
    }

    /** 顶层 `urls[]`：兼容字符串数组与 `{url,name}`（个别配置用 `href`），去重保序、只收 http(s)。 */
    fun parseChildUrls(array: JsonArray?): List<String> {
        if (array == null) return emptyList()
        val out = LinkedHashSet<String>()
        array.forEach { element ->
            val url = when (element) {
                is JsonPrimitive -> element.contentOrNull
                is JsonObject -> element.str("url") ?: element.str("href")
                else -> null
            }?.trim()
            if (!url.isNullOrBlank() && url.startsWith("http", ignoreCase = true)) out += url
        }
        return out.toList()
    }

    /**
     * 合并根仓与各子仓：
     * - 用「仓标识 + 原始 site.key 的稳定 hash」生成全局唯一 key，避免多仓同名 `key="a"` 碰撞；
     * - 同一全局 key 去重（保留最先出现的站点）；
     * - 累加跳过统计，统计拉取失败的子仓数。
     */
    fun mergeSources(repos: List<RepoSites>): MergedSources {
        val seen = HashSet<String>()
        val sources = mutableListOf<CmsSource>()
        var skipped = SubscriptionSkipped()
        var failedRepos = 0
        repos.forEach { repo ->
            val parsed = repo.parsed
            if (parsed == null) {
                failedRepos++
                return@forEach
            }
            skipped = skipped.plus(parsed.skipped)
            parsed.sites.forEach { raw ->
                val globalKey = globalKey(repo.repoToken, raw.key)
                if (seen.add(globalKey)) {
                    sources += CmsSource(
                        key = globalKey,
                        name = raw.name,
                        api = raw.api,
                        searchable = raw.searchable,
                    )
                }
            }
        }
        return MergedSources(sources, skipped, failedRepos)
    }

    /** 根订阅仓标识：config.id 清洗成安全字符（不允许 `|`，它是 MediaId 分隔符）。 */
    fun repoToken(raw: String): String {
        val cleaned = raw.trim().lowercase()
            .replace(Regex("[^a-z0-9_.-]"), "-")
            .trim('-')
            .take(40)
        return cleaned.ifBlank { "repo" }
    }

    /** 子仓没有稳定 id，用其 URL 的稳定 hash 作仓标识。 */
    fun childRepoToken(url: String): String = "c" + url.hashCode().toUInt().toString(16)

    /** 全局站点 key：仓前缀 + 原始 key 的 32 位 hash（Kotlin String.hashCode 跨平台一致）。 */
    fun globalKey(repoToken: String, siteKey: String): String =
        "$repoToken-${siteKey.hashCode().toUInt().toString(16)}"

    /**
     * 后缀误判兜底：订阅地址实际返回的是单个 CMS 采集响应（含 `list` 数组），
     * 而不是 TVBox 配置（`sites` / `urls`）。
     */
    fun looksLikeCmsList(body: String): Boolean {
        val root = CmsApi.rootOrNull(body) ?: return false
        return root["list"] is JsonArray
    }

    private sealed class Classified {
        data class Include(val site: RawSite) : Classified()
        data class Skip(val reason: SkipReason) : Classified()
    }

    private enum class SkipReason { DISABLED, JS_PYTHON, XML, INVALID }

    private fun classify(obj: JsonObject): Classified {
        if (obj.str("disabled") in setOf("1", "true")) {
            return Classified.Skip(SkipReason.DISABLED)
        }
        val api = obj.str("api")
        val type = obj.int("type")
        val rawKey = obj.str("key")
        val name = obj.str("name") ?: rawKey

        // 爬虫优先按「是否为脚本爬虫」识别：csp_ 前缀无论 type 标什么都不下载、不执行。
        val isSpider = type == 3 || type == 4 ||
            api?.startsWith("csp_", ignoreCase = true) == true
        if (isSpider) return Classified.Skip(SkipReason.JS_PYTHON)

        // TVBox 规范：type=1 是 CMS XML；当前只实现 JSON，诚实跳过而不是发一个必失败的请求。
        if (type == 1) return Classified.Skip(SkipReason.XML)

        if (api == null || !api.startsWith("http", ignoreCase = true)) {
            return Classified.Skip(SkipReason.INVALID)
        }
        val looksCms = api.contains("api.php", ignoreCase = true) ||
            api.contains("provide/vod", ignoreCase = true)
        if (!looksCms) return Classified.Skip(SkipReason.INVALID)
        if (name.isNullOrBlank()) return Classified.Skip(SkipReason.INVALID)

        return Classified.Include(
            RawSite(
                key = rawKey ?: name,
                name = name,
                api = api,
                type = type,
                searchable = searchableOf(obj),
            ),
        )
    }

    /**
     * TVBox `sites[].searchable`：是否参与聚合搜索。缺省 / `1` / `true` 视为可搜，
     * 仅显式 `0` / `false`（含字符串形式）视为不可搜。布尔、数字、字符串统一按文本判定，
     * 避免依赖不同 kotlinx-serialization 版本的布尔类型 API。
     */
    private fun searchableOf(obj: JsonObject): Boolean {
        val value = (obj["searchable"] as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase()
        return value !in setOf("0", "false", "no", "off")
    }

    private fun SubscriptionSkipped.add(reason: SkipReason): SubscriptionSkipped = when (reason) {
        SkipReason.DISABLED -> copy(disabled = disabled + 1)
        SkipReason.JS_PYTHON -> copy(jsPython = jsPython + 1)
        SkipReason.XML -> copy(xml = xml + 1)
        SkipReason.INVALID -> copy(invalid = invalid + 1)
    }
}

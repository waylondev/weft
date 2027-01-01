package dev.waylon.weft.provider.subscription

import dev.waylon.weft.core.model.Capability
import dev.waylon.weft.core.model.Container
import dev.waylon.weft.core.model.Episode
import dev.waylon.weft.core.model.FeedPage
import dev.waylon.weft.core.model.FeedSection
import dev.waylon.weft.core.model.FeedSectionRef
import dev.waylon.weft.core.model.MediaDetail
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.model.PlaybackCandidate
import dev.waylon.weft.core.model.PlaybackSpec
import dev.waylon.weft.core.model.ProviderError
import dev.waylon.weft.core.model.Quality
import dev.waylon.weft.core.network.WeftHttp
import dev.waylon.weft.core.provider.VideoProvider
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 订阅源：用户自己填采集接口地址（或 TVBox / LibreTV 那种 JSON 订阅），程序只做解析与播放。
 *
 * 边界声明：本 provider **不内置、不分发任何采集地址**，也不内置任何内容。
 * 填什么、看什么、是否合法，完全由用户自己负责——和「我的播单」是同一套免责口径。
 *
 * 结构上刻意做成「一个订阅 = 首页一个类别」：
 * - `catalog()` 只读配置，不发请求，首页瞬间就能列出类别；
 * - `section(key, page)` 才去拉这一类的第一页，慢也只慢用户点进去的那一类。
 * 这和仓库现有的「先选类别，再看内容」的首页形态完全对齐，UI 一行都不用改。
 */
class SubscriptionProvider(
    private val subscriptions: () -> List<SubscriptionRef>,
    private val http: WeftHttp = WeftHttp(),
    private val clock: () -> Long,
) : VideoProvider {

    private val api = CmsApi(http)

    private data class Expanded(val merged: MergedSources, val at: Long)

    private val expanded = mutableMapOf<String, Expanded>()

    override val id: String = ID

    override val displayName: String = "订阅源"

    override val capabilities: Set<Capability> = setOf(Capability.FEED, Capability.SEARCH)

    /**
     * 类别 = 用户填的每一条订阅。
     *
     * 这里只读本地配置、不发请求：首页要先把类别列出来，一个连不上的采集地址
     * 不能把首屏一起拖进超时。TVBox 订阅里的 `sites` 要联网才知道，
     * 所以它只出现「这条订阅」这一个类别，站点在点进去之后才展开。
     */
    override fun catalog(): List<FeedSectionRef> =
        subscriptions().filter { it.enabled }.map { FeedSectionRef(key = it.id, title = it.name) }

    /** 有了 catalog 就不需要整页兜底；默认空表示「内容按类别现取」。 */
    override suspend fun home(): List<FeedSection> = emptyList()

    /** 不走 catalog 的源，聚合层会退回 home 整页渲染；这里给的就是那套类别卡片。 */
    override suspend fun section(key: String, page: Int): FeedPage? {
        val config = subscriptions().firstOrNull { it.id == key } ?: return null
        if (!config.enabled) return null
        return list(config, page)
    }

    override suspend fun sectionPage(sectionKey: String, page: Int): FeedPage =
        section(sectionKey, page) ?: FeedPage(emptyList())

    override suspend fun search(query: String, page: Int): FeedPage {
        val keyword = query.trim()
        // 跨站聚合没有可靠游标，搜索只给单批；page>1 直接空，不把同一页码广播给各站伪造翻页。
        if (keyword.length < 2 || page > 1) return FeedPage(emptyList())
        val configs = subscriptions().filter { it.enabled }
        if (configs.isEmpty()) return FeedPage(emptyList())
        val hits = mutableListOf<MediaItem>()
        val seen = mutableSetOf<String>()
        configs.forEach { config ->
            val merged = runCatching { sourcesOf(config) }.getOrNull() ?: return@forEach
            merged.sources
                // searchable=0 的站只提供分类 / 首页浏览，不参与聚合搜索；
                // 跳过而不是发一个它必然不支持的搜索请求（与 type=1 XML 的诚实跳过同理）。
                .filter { it.searchable }
                .forEach { source ->
                    // 每个站点单独限时：一个连不上的采集接口不能把整次搜索拖成"没有找到"。
                    val result = withTimeoutOrNull(SEARCH_TIMEOUT_MS) {
                        runCatching { api.search(source, keyword, 1) }.getOrNull()
                    }
                    result?.items?.forEach { item ->
                        if (seen.add("${source.key}|${item.id}")) {
                            hits += item.toCard(config.id, source)
                        }
                    }
                }
        }
        return FeedPage(items = hits.take(MAX_SEARCH_ITEMS))
    }

    override suspend fun detail(id: MediaId): MediaDetail {
        val target = parse(id.value)
        val config = configOf(target.configId)
        val source = sourceOf(config, target.siteKey)
        val detail = api.detail(source, target.vodId)
        val episodes = detail.episodes
        return MediaDetail(
            id = MediaId(this.id, valueOf(target.configId, target.siteKey, detail.id)),
            title = detail.title,
            summary = detail.summary,
            posterUrl = detail.poster,
            year = detail.year,
            genres = listOfNotNull(detail.typeName, detail.area),
            metrics = listOfNotNull(detail.year?.toString(), detail.remarks),
            author = source.name,
            providerLabel = displayName,
            episodes = episodes.mapIndexed { index, episode ->
                Episode(
                    id = valueOf(target.configId, target.siteKey, detail.id, lineEpisode(0, index)),
                    title = episode.title.ifBlank { "第 ${index + 1} 集" },
                    index = index + 1,
                )
            },
        )
    }

    override suspend fun resolve(id: MediaId, quality: Quality): PlaybackSpec {
        val target = parse(id.value)
        val config = configOf(target.configId)
        val source = sourceOf(config, target.siteKey)
        val detail = api.detail(source, target.vodId)
        val flat = detail.episodes
        if (flat.isEmpty()) throw ProviderError.Unsupported("这里没有可播放的线路")
        val index = target.episodeIndex ?: 0
        val episode = flat.getOrNull(index) ?: throw ProviderError.NotFound("这一集已经不存在")
        // 采集接口给的就是最终地址（多数是 m3u8，少数 mp4）；不猜、不拼、不代转。
        val container = when {
            episode.url.contains(".mpd", ignoreCase = true) -> Container.DASH
            episode.url.contains(".m3u8", ignoreCase = true) -> Container.HLS
            else -> Container.PROGRESSIVE
        }
        return PlaybackSpec(
            candidates = listOf(PlaybackCandidate(url = episode.url, container = container)),
            title = episode.title.ifBlank { detail.title },
        )
    }

    private suspend fun list(config: SubscriptionRef, page: Int): FeedPage {
        val merged = sourcesOf(config)
        val sources = merged.sources
        if (sources.isEmpty()) {
            throw ProviderError.NotFound(emptyMessage(merged))
        }
        // 直连单个 CMS 采集接口：上游有真实分页（pagecount / 满页启发式），保留翻页。
        if (config.kind == SubscriptionKind.CMS) {
            return listCms(config, sources.first(), page)
        }
        // TVBox 订阅是多站聚合：各站页码口径不同、没有跨站游标，首版诚实单批到底。
        return listAggregated(config, sources, page)
    }

    private suspend fun listCms(config: SubscriptionRef, source: CmsSource, page: Int): FeedPage {
        val result = withTimeoutOrNull(LIST_TIMEOUT_MS) {
            runCatching { api.list(source, page, limit = PAGE_SIZE) }.getOrNull()
        } ?: throw ProviderError.Network("采集接口超时或不可用：${source.name}")
        val seen = HashSet<String>()
        val items = result.items.mapNotNull { item ->
            if (seen.add("${source.key}|${item.id}")) item.toCard(config.id, source) else null
        }
        val pageSize = result.limit.takeIf { it > 0 } ?: PAGE_SIZE
        val nextPage = CmsApi.cmsNextPage(page, result.pageCount, result.items.size, pageSize)
        return FeedPage(items = items, nextPage = nextPage)
    }

    private suspend fun listAggregated(
        config: SubscriptionRef,
        sources: List<CmsSource>,
        page: Int,
    ): FeedPage {
        // 跨站聚合不伪造分页：第 2 页起直接空，nextPage 恒为 null（公共层据此判底）。
        if (page > 1) return FeedPage(emptyList())
        val items = mutableListOf<MediaItem>()
        val seen = HashSet<String>()
        // TVBox 订阅里动辄几十个站点，一页全拉就是几十个请求；按站点顺序取前几个，
        // 凑够一页就停——"内容够看"比"一次全拉"重要。
        for (source in sources) {
            if (items.size >= PAGE_SIZE) break
            val result = withTimeoutOrNull(LIST_TIMEOUT_MS) {
                runCatching { api.list(source, 1, limit = PAGE_SIZE) }.getOrNull()
            } ?: continue
            result.items.forEach { item ->
                if (seen.add("${source.key}|${item.id}")) items += item.toCard(config.id, source)
            }
        }
        return FeedPage(items = items.take(PAGE_SIZE), nextPage = null)
    }

    private fun emptyMessage(merged: MergedSources): String {
        val s = merged.skipped
        val parts = mutableListOf<String>()
        if (s.jsPython > 0) parts += "${s.jsPython} 个 JS/Python 爬虫站点（不下载、不执行）"
        if (s.xml > 0) parts += "${s.xml} 个 XML 格式站点（当前仅支持 CMS JSON）"
        if (s.disabled > 0) parts += "${s.disabled} 个已停用站点"
        if (s.invalid > 0) parts += "${s.invalid} 个无效或不支持的地址"
        if (merged.failedRepos > 0) parts += "${merged.failedRepos} 个子订阅仓拉取失败"
        return if (parts.isEmpty()) {
            "这条订阅里没有可用的采集接口"
        } else {
            "这条订阅里没有可播放的 CMS JSON 站点（已跳过：${parts.joinToString("、")}）。" +
                "可在订阅配置中改用 CMS JSON 采集接口。"
        }
    }

    private suspend fun configOf(configId: String): SubscriptionRef =
        subscriptions().firstOrNull { it.id == configId } ?: throw ProviderError.NotFound("订阅已删除")

    /**
     * 把一个订阅展开成采集接口清单与跳过统计。
     *
     * - CMS 直连：本身就是一条采集接口；
     * - TVBox JSON：拉根配置，展开内联 `sites[]` 与顶层 `urls[]` 子仓（子仓只再展开一层，
     *   并发拉取、单个失败不影响其它仓），合并时给站点生成全局唯一 key；结果缓存半小时。
     */
    private suspend fun sourcesOf(config: SubscriptionRef): MergedSources {
        if (config.kind == SubscriptionKind.CMS) {
            return MergedSources(
                sources = listOf(CmsSource(key = config.id, name = config.name, api = config.url)),
                skipped = SubscriptionSkipped(),
                failedRepos = 0,
            )
        }
        val cached = expanded[config.id]
        if (cached != null && clock() - cached.at < CONFIG_TTL_MS) return cached.merged

        val body = http.getText(config.url, timeoutMs = CONFIG_TIMEOUT_MS)
        val root = SubscriptionParse.parse(body)

        // 后缀误判兜底：被标成 TVBox、实际返回单个 CMS 采集响应（含 list 数组）。
        if (root.isEmpty && SubscriptionParse.looksLikeCmsList(body)) {
            val single = MergedSources(
                sources = listOf(CmsSource(key = config.id, name = config.name, api = config.url)),
                skipped = SubscriptionSkipped(),
                failedRepos = 0,
            )
            expanded[config.id] = Expanded(single, clock())
            return single
        }

        val repos = mutableListOf(RepoSites(SubscriptionParse.repoToken(config.id), root))
        val childUrls = root.childUrls.filter { it != config.url }.distinct()
        if (childUrls.isNotEmpty()) {
            val children = coroutineScope {
                childUrls.map { url ->
                    async {
                        val parsed = withTimeoutOrNull(CHILD_TIMEOUT_MS) {
                            runCatching {
                                SubscriptionParse.parse(
                                    http.getText(url, timeoutMs = CHILD_TIMEOUT_MS),
                                )
                            }.getOrNull()
                        }
                        RepoSites(SubscriptionParse.childRepoToken(url), parsed)
                    }
                }.awaitAll()
            }
            repos += children
        }

        val merged = SubscriptionParse.mergeSources(repos)
        expanded[config.id] = Expanded(merged, clock())
        return merged
    }

    private suspend fun sourceOf(config: SubscriptionRef, siteKey: String): CmsSource {
        val sources = sourcesOf(config).sources
        // 站点已随订阅更新消失时明确报错，不静默回退到第一个站（那会播错内容）。
        return sources.firstOrNull { it.key == siteKey }
            ?: throw ProviderError.NotFound("该站点已不在当前订阅中，可能订阅已更新，请返回重新进入")
    }

    private fun VodItem.toCard(configId: String, source: CmsSource) = MediaItem(
        id = MediaId(this@SubscriptionProvider.id, valueOf(configId, source.key, id)),
        title = title,
        subtitle = listOfNotNull(typeName, remarks).joinToString(" · ").ifBlank { source.name },
        posterUrl = poster,
        year = year,
        badge = source.name.take(6),
    )

    private data class Target(
        val configId: String,
        val siteKey: String,
        val vodId: String,
        val episodeIndex: Int?,
    )

    private fun valueOf(configId: String, siteKey: String, vodId: String, episode: String? = null): String =
        listOfNotNull(configId, siteKey, vodId, episode).joinToString(SEP)

    private fun lineEpisode(line: Int, index: Int) = "$line-$index"

    private fun parse(value: String): Target {
        val parts = value.split(SEP)
        if (parts.size < 3) throw ProviderError.NotFound("内容标识不完整")
        val episode = parts.getOrNull(3)?.substringAfter('-')?.toIntOrNull()
        return Target(
            configId = parts[0],
            siteKey = parts[1],
            vodId = parts[2],
            episodeIndex = episode,
        )
    }

    companion object {
        const val ID = "subscription"
        private const val SEP = "|"
        private const val PAGE_SIZE = 24
        private const val MAX_SEARCH_ITEMS = 40
        private const val LIST_TIMEOUT_MS = 6_000L
        private const val SEARCH_TIMEOUT_MS = 4_000L
        private const val CONFIG_TIMEOUT_MS = 12_000L
        private const val CHILD_TIMEOUT_MS = 8_000L
        private const val CONFIG_TTL_MS = 30 * 60 * 1000L
    }
}

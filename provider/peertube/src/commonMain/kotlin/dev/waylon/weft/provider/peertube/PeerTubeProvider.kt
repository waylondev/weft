package dev.waylon.weft.provider.peertube

import dev.waylon.weft.core.model.Capability
import dev.waylon.weft.core.model.FeedPage
import dev.waylon.weft.core.model.FeedSection
import dev.waylon.weft.core.model.FeedSectionRef
import dev.waylon.weft.core.model.MediaDetail
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.model.PlaybackSpec
import dev.waylon.weft.core.model.QualityPolicy
import dev.waylon.weft.core.model.ProviderError
import dev.waylon.weft.core.model.Quality
import dev.waylon.weft.core.model.RelatedPage
import dev.waylon.weft.core.network.WeftHttp
import dev.waylon.weft.core.provider.FilterableSearch
import dev.waylon.weft.core.provider.RelatedProvider
import dev.waylon.weft.core.provider.SearchFilter
import dev.waylon.weft.core.provider.SearchSort
import dev.waylon.weft.core.provider.VideoProvider
import kotlin.concurrent.Volatile

/**
 * PeerTube 源：联邦式开源视频平台，免注册、免 key、无防盗链。
 *
 * 定位与 archive 互补：archive 是「老片档案」，PeerTube 是「正在更新的独立创作者」，
 * 内容以科技、教育、纪录片为主，正好补上 B 站之外的英文内容缺口。
 *
 * 默认开启：默认实例 tilvids.com 国内网络可达（2026-12 实测分类、分页与全局搜索均 200）。
 * 首页分区是「热门 + 真实内容分类」（categoryOneOf 过滤、真分页），不再把热门/最新/
 * 最多播放这类排序伪装成内容分区；搜索走 sepiasearch 联邦索引；相关推荐取同分类。
 */
class PeerTubeProvider(
    private val http: WeftHttp = WeftHttp(),
    private val host: String = DEFAULT_HOST,
) : VideoProvider, RelatedProvider, FilterableSearch {

    private val api = PeerTubeApi(http)

    /**
     * host|uuid -> 内容分类 id 的进程内缓存（copy-on-write，仅用于省一次重复请求）。
     *
     * 详情主体已经请求过 /videos/:uuid，related 再请求一次是重复的国外实例往返（单跳 1–2s，
     * 串行两跳容易贴满 related 超时预算，真机弱网下相关推荐整列空）。detail() 成功时写入，
     * relatedPage() 命中即跳过。只缓存分类这一个小整数；并发写互相覆盖最多丢一条缓存，
     * 不可变 Map 整体替换 + volatile 可见性，不会损坏结构。
     */
    @Volatile
    private var categoryCache: Map<String, Int> = emptyMap()

    override val id: String = ID

    override val displayName: String = "PeerTube"

    override val capabilities: Set<Capability> = setOf(Capability.FEED, Capability.SEARCH)

    /**
     * 「热门」是全量 trending 流，后面是默认实例上实测有内容的真实分类（按内容量降序）。
     * catalog 契约要求瞬时返回、不发网络，所以分类表固定在此（与 B 站/A 站分区表同性质）；
     * 分类是否真有内容由 [section] 现取，空分类走统一空态而不是造假。
     */
    override fun catalog(): List<FeedSectionRef> =
        listOf(FeedSectionRef(KEY_HOT, "热门")) +
            CATEGORIES.map { FeedSectionRef(categoryKey(it.id), it.title) }

    override suspend fun section(key: String, page: Int): FeedPage? {
        val query = sectionQuery(key) ?: return null
        val start = (page - 1) * COUNT
        val listing = runCatching {
            api.listing(host, query.sort, COUNT, start, query.categoryId)
        }.getOrNull() ?: return null
        // 直播流不在这里做：列表接口拿不到稳定播放地址，硬塞卡片等于给用户一个点不开的入口。
        val items = listing.items.filterNot { it.isLive }.map(::toItem)
        if (items.isEmpty()) return FeedPage(emptyList(), nextPage = null)
        // 优先用上游 total 判底；total 缺失时退回“本页满员才有下一页”，空页由上面的分支终止。
        val hasMore = when {
            listing.total != null -> start + COUNT < listing.total
            else -> listing.items.size >= COUNT
        }
        return FeedPage(items, nextPage = if (hasMore) page + 1 else null)
    }

    /** 续页与首屏同一个分页接口；不实现会落到默认空页，表现为第一屏后立刻“到底”。 */
    override suspend fun sectionPage(sectionKey: String, page: Int): FeedPage =
        section(sectionKey, page) ?: FeedPage(emptyList())

    /**
     * 整页聚合路径（catalog 为空的旧入口/预热）仍可用：给热门第一页。
     * 首页正常流程走 [catalog] + [section]，不会调到这里。
     */
    override suspend fun home(): List<FeedSection> =
        section(KEY_HOT, 1)?.items?.takeIf { it.isNotEmpty() }?.let { items ->
            listOf(FeedSection(KEY_HOT, "热门", items, id))
        }.orEmpty()

    /**
     * 相关推荐：PeerTube 官方 recommendations 端点在默认实例被网关拦截（空 400），
     * 退而取「同一内容分类」的热门流并排除自己——是真实的同分类内容，不是关键词搜索伪装。
     *
     * 真分页：[PeerTubeApi.listing] 支持 `start` 偏移与 `total`（2026-12 实测分类流
     * start=0/14 两页零重叠、total 稳定），按固定页大小推进。偏移始终按上游原始列表计算，
     * 过滤掉自己 / 直播不回退 start，避免翻页重叠或丢条。拿不到分类（无法构造推荐）返回空页；
     * 网络 / 超时异常上抛，由详情页决定首屏隐藏还是翻页尾部重试。
     */
    override suspend fun relatedPage(id: MediaId, page: Int, limit: Int): RelatedPage {
        val (videoHost, uuid) = PtVideo.decode(id.value) ?: return RelatedPage(emptyList(), null)
        val categoryId = categoryIdFor(videoHost, uuid) ?: return RelatedPage(emptyList(), null)
        // 单页收敛到一屏多一点：调用方给的 limit 只作期望页大小，clamp 后 start 与 count
        // 必须用同一个固定值，翻页偏移才不会错位。
        val pageSize = limit.coerceIn(1, RELATED_FETCH)
        val start = (page - 1) * pageSize
        val listing = api.listing(videoHost, SORT_TRENDING, pageSize, start, categoryId)
        val items = listing.items
            .filterNot { it.isLive || it.uuid == uuid }
            .map(::toItem)
        // 优先用上游 total 判底；total 缺失时退回「本页原始条数满员才有下一页」。
        val hasMore = when {
            listing.total != null -> start + pageSize < listing.total
            else -> listing.items.size >= pageSize
        }
        return RelatedPage(items, if (hasMore) page + 1 else null)
    }

    /** 命中分类缓存直接返回；未命中才请求一次详情，成功后回填。失败/无分类返回 null 且不缓存。 */
    private suspend fun categoryIdFor(videoHost: String, uuid: String): Int? {
        val key = "$videoHost|$uuid"
        categoryCache[key]?.let { return it }
        val categoryId = runCatching { api.detail(videoHost, uuid).categoryId }.getOrNull()
        if (categoryId != null) rememberCategory(key, categoryId)
        return categoryId
    }

    private fun rememberCategory(key: String, categoryId: Int) {
        // 粗粒度上限：超长会话也不让缓存无限增长；满了整体清空，下次按需重新拉。
        val current = categoryCache
        categoryCache = if (current.size >= CATEGORY_CACHE_MAX) {
            mapOf(key to categoryId)
        } else {
            current + (key to categoryId)
        }
    }

    override suspend fun search(query: String, page: Int): FeedPage =
        search(query, page, SearchFilter.Default)

    override suspend fun search(query: String, page: Int, filter: SearchFilter): FeedPage {
        val keyword = query.trim()
        if (keyword.isEmpty()) return FeedPage(emptyList())
        val start = (page - 1) * COUNT
        val videos = api.searchGlobal(
            keyword,
            count = COUNT,
            start = start,
            sort = searchSortParam(filter.sort),
        ).filterNot { it.isLive }
        return FeedPage(
            items = videos.map(::toItem),
            nextPage = if (videos.size >= COUNT) page + 1 else null,
        )
    }

    /** 联邦搜索实测支持的排序：综合 / 最新 / 最多播放；没有弹幕排序，不暴露该选项。 */
    override val supportedSorts: Set<SearchSort> =
        setOf(SearchSort.Relevance, SearchSort.Latest, SearchSort.Views)

    override suspend fun detail(id: MediaId): MediaDetail {
        val (videoHost, uuid) = PtVideo.decode(id.value)
            ?: throw ProviderError.Unsupported("PeerTube 视频 id 格式应为 host|uuid：${id.value}")
        val detail = api.detail(videoHost, uuid)
        // 详情主体已拿到分类，顺手回填，relatedPage() 不必再请求一次详情。
        detail.categoryId?.let { rememberCategory("$videoHost|$uuid", it) }
        return MediaDetail(
            id = MediaId(this.id, id.value),
            title = detail.name,
            summary = detail.description,
            posterUrl = detail.thumbnailUrl,
            backdropUrl = detail.thumbnailUrl,
            year = detail.publishedYear,
            genres = emptyList(),
            author = detail.channel,
            providerLabel = displayName,
            isLive = detail.isLive,
        )
    }

    override suspend fun resolve(id: MediaId, quality: Quality): PlaybackSpec {
        val (videoHost, uuid) = PtVideo.decode(id.value)
            ?: throw ProviderError.Unsupported("PeerTube 视频 id 格式应为 host|uuid：${id.value}")
        val detail = api.detail(videoHost, uuid)
        return PlaybackSpec(
            candidates = QualityPolicy.apply(detail.candidates, quality),
            durationMs = detail.durationSec?.times(1000L),
            isLive = detail.isLive,
            title = detail.name,
        )
    }

    private fun toItem(video: PtVideo) = MediaItem(
        id = MediaId(this.id, video.mediaValue),
        title = video.name,
        // 频道是作者而不是分集名：放 author 才会进卡片的「作者 · 日期」，
        // 放进 subtitle 会被 composeTitle 误当成集名拼到播放标题后面。
        author = video.channel,
        posterUrl = video.thumbnailUrl,
        backdropUrl = video.thumbnailUrl,
        year = video.year,
        publishedAt = video.publishedAt,
        views = video.views,
        badge = "PeerTube",
        durationMs = video.durationSec?.times(1000L),
    )

    companion object {
        const val ID = "peertube"

        /** 默认实例：tilvids 是教育/科技向的公开实例，内容稳定、审核正常。 */
        const val DEFAULT_HOST = "tilvids.com"

        private const val COUNT = 20

        /** 相关推荐单次最多拉取条数：够一屏（约 10 张）加横滑余量，避免为 30 条拉整页大响应。 */
        private const val RELATED_FETCH = 14

        /** 分类缓存条目上限，超过后整体清空（仅缓存加速，清空无正确性影响）。 */
        private const val CATEGORY_CACHE_MAX = 256
        private const val SORT_TRENDING = "-trending"

        /** 全量热门分区 key（沿用旧值 trending，避免任何内存态选中失效）。 */
        const val KEY_HOT = "trending"
        private const val CATEGORY_PREFIX = "cat:"

        internal fun categoryKey(categoryId: Int): String = "$CATEGORY_PREFIX$categoryId"

        /**
         * 搜索排序 → sepiasearch `sort` 参数（2026-12-31 真实请求验证返回顺序生效）：
         * 综合不传（联邦相关度），最新 `-createdAt`，最多播放 `-views`。
         * 弹幕排序上游不支持，fail-closed 抛出而不是静默降级成综合（那等于假排序）。
         */
        internal fun searchSortParam(sort: SearchSort): String? = when (sort) {
            SearchSort.Relevance -> null
            SearchSort.Latest -> "-createdAt"
            SearchSort.Views -> "-views"
            SearchSort.Danmaku ->
                throw ProviderError.Unsupported("PeerTube 搜索不支持按弹幕排序")
        }

        /** 分区 key → 上游排序与分类过滤；不认识的 key（如已下线的旧排序榜）返回 null。 */
        internal fun sectionQuery(key: String): SectionQuery? = when {
            key == KEY_HOT -> SectionQuery(SORT_TRENDING, null)
            key.startsWith(CATEGORY_PREFIX) ->
                key.removePrefix(CATEGORY_PREFIX).toIntOrNull()
                    ?.let { SectionQuery(SORT_TRENDING, it) }
            else -> null
        }

        internal data class SectionQuery(val sort: String, val categoryId: Int?)

        /**
         * 默认实例上实测有内容的真实分类（2026-12，`categoryOneOf=<id>` 逐一验证，
         * 顺序按当时视频量降序）。id 与英文 label 是 PeerTube 官方分类枚举，
         * 这里只给中文展示名；上游若调整枚举需同步本表。
         */
        private data class Category(val id: Int, val title: String)

        private val CATEGORIES: List<Category> = listOf(
            Category(15, "科技"),
            Category(13, "教育"),
            Category(10, "娱乐"),
            Category(7, "游戏"),
            Category(12, "教程"),
            Category(11, "新闻时政"),
            Category(6, "旅行"),
            Category(1, "音乐"),
            Category(2, "电影"),
            Category(9, "喜剧"),
            Category(3, "交通工具"),
            Category(18, "美食"),
            Category(4, "艺术"),
            Category(5, "体育"),
            Category(8, "人物"),
            Category(14, "公益"),
        )
    }
}

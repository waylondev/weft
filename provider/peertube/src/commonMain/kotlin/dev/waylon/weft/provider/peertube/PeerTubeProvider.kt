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
import dev.waylon.weft.core.network.WeftHttp
import dev.waylon.weft.core.provider.FilterableSearch
import dev.waylon.weft.core.provider.RelatedProvider
import dev.waylon.weft.core.provider.SearchFilter
import dev.waylon.weft.core.provider.SearchSort
import dev.waylon.weft.core.provider.VideoProvider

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
     * 拿不到分类或请求失败一律空列表，不影响详情页与连播主流程。
     */
    override suspend fun related(id: MediaId, limit: Int): List<MediaItem> {
        val (videoHost, uuid) = PtVideo.decode(id.value) ?: return emptyList()
        val categoryId = runCatching { api.detail(videoHost, uuid).categoryId }.getOrNull()
            ?: return emptyList()
        val listing = runCatching {
            api.listing(videoHost, SORT_TRENDING, limit + 2, 0, categoryId)
        }.getOrNull() ?: return emptyList()
        return listing.items
            .filterNot { it.isLive || it.uuid == uuid }
            .take(limit)
            .map(::toItem)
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

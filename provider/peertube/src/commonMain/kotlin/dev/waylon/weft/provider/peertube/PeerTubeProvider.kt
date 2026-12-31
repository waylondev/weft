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
import dev.waylon.weft.core.provider.VideoProvider

/**
 * PeerTube 源：联邦式开源视频平台，免注册、免 key、无防盗链。
 *
 * 定位与 archive 互补：archive 是「老片档案」，PeerTube 是「正在更新的独立创作者」，
 * 内容以科技、教育、纪录片为主，正好补上 B 站之外的英文内容缺口。
 *
 * 默认开启：默认实例 tilvids.com 国内网络可达（2026-12 实测榜单与全局搜索均 200）；
 * 三个榜单走 catalog + 真分页，搜索走 sepiasearch 联邦索引。
 */
class PeerTubeProvider(
    private val http: WeftHttp = WeftHttp(),
    private val host: String = DEFAULT_HOST,
) : VideoProvider {

    private val api = PeerTubeApi(http)

    override val id: String = ID

    override val displayName: String = "PeerTube"

    override val capabilities: Set<Capability> = setOf(Capability.FEED, Capability.SEARCH)

    /**
     * 三个固定榜单就是它的“分区”：catalog 瞬时给出，首页与 B 站/A 站走同一套
     * 分区骨架 + 按需第一页 + 滚动续页，不再用 home() 一次性灌完、滚到底就停。
     */
    override fun catalog(): List<FeedSectionRef> =
        RANKINGS.map { FeedSectionRef(key = it.key, title = it.title) }

    override suspend fun section(key: String, page: Int): FeedPage? {
        val rank = RANKINGS.firstOrNull { it.key == key } ?: return null
        val start = (page - 1) * COUNT
        val listing = runCatching { api.listing(host, rank.sort, COUNT, start) }.getOrNull()
            ?: return null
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
     * 整页聚合路径（catalog 为空的旧入口/预热）仍可用：拼三个榜单第一页。
     * 首页正常流程走 [catalog] + [section]，不会调到这里。
     */
    override suspend fun home(): List<FeedSection> =
        RANKINGS.mapNotNull { rank ->
            section(rank.key, 1)?.items?.takeIf { it.isNotEmpty() }?.let { items ->
                FeedSection(key = rank.key, title = rank.title, items = items, providerId = id)
            }
        }

    override suspend fun search(query: String, page: Int): FeedPage {
        val keyword = query.trim()
        if (keyword.isEmpty()) return FeedPage(emptyList())
        val start = (page - 1) * COUNT
        val videos = api.searchGlobal(keyword, count = COUNT, start = start)
            .filterNot { it.isLive }
        return FeedPage(
            items = videos.map(::toItem),
            nextPage = if (videos.size >= COUNT) page + 1 else null,
        )
    }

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

        /** 三个固定榜单：key 是分区标识，title 是 chip 文案，sort 是上游排序参数。 */
        private data class Rank(val key: String, val title: String, val sort: String)

        private val RANKINGS: List<Rank> = listOf(
            Rank("trending", "本周热门", "-trending"),
            Rank("recent", "最新上传", "-publishedAt"),
            Rank("popular", "播放最多", "-views"),
        )
    }
}

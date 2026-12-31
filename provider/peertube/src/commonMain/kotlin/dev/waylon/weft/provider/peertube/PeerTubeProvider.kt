package dev.waylon.weft.provider.peertube

import dev.waylon.weft.core.model.Capability
import dev.waylon.weft.core.model.FeedPage
import dev.waylon.weft.core.model.FeedSection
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
 * 默认关闭（和 archive 一样），用户在「源管理」里打开才出现。
 */
class PeerTubeProvider(
    private val http: WeftHttp = WeftHttp(),
    private val host: String = DEFAULT_HOST,
) : VideoProvider {

    private val api = PeerTubeApi(http)

    override val id: String = ID

    override val displayName: String = "PeerTube"

    override val capabilities: Set<Capability> = setOf(Capability.FEED, Capability.SEARCH)

    override suspend fun home(): List<FeedSection> {
        val sections = listOf(
            Triple("trending", "PeerTube · 本周热门", "-trending"),
            Triple("recent", "PeerTube · 最新上传", "-publishedAt"),
            Triple("popular", "PeerTube · 播放最多", "-views"),
        )
        return sections.mapNotNull { (key, title, sort) ->
            val videos = runCatching { api.listing(host, sort, COUNT) }.getOrElse { emptyList() }
            // 直播流不在这里做：列表接口拿不到稳定播放地址，硬塞卡片等于给用户一个点不开的入口
            val items = videos.filterNot { it.isLive }.map(::toItem)
            if (items.isEmpty()) null else FeedSection(key = key, title = title, items = items)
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
    }
}

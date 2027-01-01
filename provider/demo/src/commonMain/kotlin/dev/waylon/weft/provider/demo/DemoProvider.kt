package dev.waylon.weft.provider.demo

import dev.waylon.weft.core.model.Capability
import dev.waylon.weft.core.model.FeedPage
import dev.waylon.weft.core.model.FeedSection
import dev.waylon.weft.core.model.MediaDetail
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.model.PlaybackSpec
import dev.waylon.weft.core.model.ProviderError
import dev.waylon.weft.core.model.Quality
import dev.waylon.weft.core.provider.VideoProvider

/**
 * 演示源。存在的意义是「装完就能播」：不依赖任何账号、任何配置，
 * 同时把三种容器和多候选降级都覆盖到，方便回归播放链路。
 */
class DemoProvider : VideoProvider {

    override val id: String = ID

    override val displayName: String = "Weft 演示源"

    // 不声明 SUBTITLE：演示片没有字幕轨（MediaDetail.subtitles 为空、也未实现
    // SubtitleProvider），声明了会在源管理页显示一个实际不存在的「字幕」标签。
    override val capabilities: Set<Capability> =
        setOf(Capability.FEED, Capability.SEARCH)

    override suspend fun home(): List<FeedSection> {
        val sections = DemoCatalog.items.groupBy { it.section }
        return buildList {
            sections[DemoCatalog.SECTION_FEATURED]?.let {
                add(FeedSection(DemoCatalog.SECTION_FEATURED, "精选演示", it.map(::toItem)))
            }
            sections[DemoCatalog.SECTION_FORMATS]?.let {
                add(FeedSection(DemoCatalog.SECTION_FORMATS, "格式与降级验证", it.map(::toItem)))
            }
        }
    }

    override suspend fun search(query: String, page: Int): FeedPage {
        val keyword = query.trim()
        if (keyword.isEmpty()) return FeedPage(emptyList())
        return FeedPage(
            DemoCatalog.items
                .filter { it.title.contains(keyword, ignoreCase = true) || it.summary.contains(keyword, true) }
                .map(::toItem),
        )
    }

    override suspend fun detail(id: MediaId): MediaDetail {
        val item = DemoCatalog.byId(id.value) ?: throw ProviderError.NotFound("演示源没有 ${id.value}")
        return MediaDetail(
            id = MediaId(this.id, item.id),
            title = item.title,
            summary = item.summary,
            year = item.year,
            genres = item.genres,
            author = "公共测试流",
            providerLabel = displayName,
            episodes = listOf(
                dev.waylon.weft.core.model.Episode(id = item.id, title = item.tagline, index = 1),
            ),
        )
    }

    override suspend fun resolve(id: MediaId, quality: Quality): PlaybackSpec {
        val item = DemoCatalog.byId(id.value) ?: throw ProviderError.NotFound("演示源没有 ${id.value}")
        return PlaybackSpec(
            candidates = item.candidates,
            title = item.title,
            subtitles = emptyList(),
        )
    }

    private fun toItem(item: DemoItem): MediaItem = MediaItem(
        id = MediaId(this.id, item.id),
        title = item.title,
        subtitle = item.tagline,
        year = item.year,
        badge = "演示",
    )

    companion object {
        const val ID = "demo"
    }
}

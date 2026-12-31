package dev.waylon.weft.provider.archive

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
 * Internet Archive 源：公共领域影片为主，免 key、免登录。
 * 默认关闭，用户可在「源管理」里打开。
 */
class ArchiveProvider(
    private val http: WeftHttp = WeftHttp(),
) : VideoProvider {

    private val api = ArchiveApi(http)

    override val id: String = ID

    override val displayName: String = "Internet Archive"

    override val capabilities: Set<Capability> = setOf(Capability.FEED, Capability.SEARCH)

    override suspend fun home(): List<FeedSection> {
        val sections = listOf(
            "featured" to "经典长片 · 高热度",
            "cartoon" to "老动画",
            "noir" to "黑色电影",
        )
        return sections.mapNotNull { (key, title) ->
            val query = when (key) {
                "cartoon" -> "collection:classic_cartoons AND mediatype:movies"
                "noir" -> "collection:film_noir AND mediatype:movies"
                else -> "collection:feature_films AND mediatype:movies"
            }
            val docs = runCatching { api.search(query, rows = 18, page = 1) }.getOrElse { emptyList() }
            if (docs.isEmpty()) null else FeedSection(key = key, title = title, items = docs.map(::toItem))
        }
    }

    override suspend fun search(query: String, page: Int): FeedPage {
        val keyword = query.trim()
        if (keyword.isEmpty()) return FeedPage(emptyList())
        val docs = api.search("(${keyword}) AND mediatype:movies", rows = 24, page = page)
        return FeedPage(items = docs.map(::toItem), nextPage = if (docs.size >= 24) page + 1 else null)
    }

    override suspend fun detail(id: MediaId): MediaDetail {
        val identifier = id.value
        val candidates = runCatching { api.files(identifier) }.getOrElse { emptyList() }
        val docs = runCatching { api.search("identifier:${identifier}", rows = 1, page = 1) }.getOrElse { emptyList() }
        val doc = docs.firstOrNull()
        return MediaDetail(
            id = MediaId(this.id, identifier),
            title = doc?.title ?: identifier,
            summary = doc?.summary,
            posterUrl = ArchiveApi.posterUrl(identifier),
            backdropUrl = ArchiveApi.posterUrl(identifier),
            year = doc?.year,
            genres = doc?.subjects?.take(4) ?: emptyList(),
            author = doc?.creator,
            providerLabel = displayName,
            episodes = if (candidates.isEmpty()) {
                emptyList()
            } else {
                listOf(
                    dev.waylon.weft.core.model.Episode(
                        id = identifier,
                        title = "正片 · ${candidates.size} 个清晰度",
                        index = 1,
                    ),
                )
            },
        )
    }

    override suspend fun resolve(id: MediaId, quality: Quality): PlaybackSpec {
        val candidates = api.files(id.value)
        if (candidates.isEmpty()) throw ProviderError.NotFound("该条目没有可播放的 MP4 文件")
        return PlaybackSpec(candidates = QualityPolicy.apply(candidates, quality), title = id.value)
    }

    private fun toItem(doc: ArchiveDoc) = MediaItem(
        id = MediaId(this.id, doc.identifier),
        title = doc.title,
        // 年份 / 创作者是结构化元信息，不是分集名：分别进 year / author，
        // 否则卡片会退化成「年份 · 年份」，播放标题也会被拼上年份或作者。
        author = doc.creator,
        posterUrl = ArchiveApi.posterUrl(doc.identifier),
        backdropUrl = ArchiveApi.posterUrl(doc.identifier),
        year = doc.year,
        badge = "Archive",
    )

    companion object {
        const val ID = "archive"
    }
}

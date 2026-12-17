package dev.waylon.weft.provider.bilibili

import co.touchlab.kermit.Logger
import dev.waylon.weft.core.model.Capability
import dev.waylon.weft.core.model.CommentPage
import dev.waylon.weft.core.model.MediaComment
import dev.waylon.weft.core.model.Episode
import dev.waylon.weft.core.model.FeedPage
import dev.waylon.weft.core.model.FeedSection
import dev.waylon.weft.core.model.MediaDetail
import dev.waylon.weft.core.model.DanmakuComment
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.SubtitleDocument
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.model.PlaybackSpec
import dev.waylon.weft.core.model.QualityPolicy
import dev.waylon.weft.core.model.ProviderError
import dev.waylon.weft.core.model.Quality
import dev.waylon.weft.core.network.WeftHttp
import dev.waylon.weft.core.provider.DanmakuProvider
import dev.waylon.weft.core.provider.SearchDiscovery
import dev.waylon.weft.core.provider.SubtitleProvider
import dev.waylon.weft.core.provider.VideoProvider
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 哔哩哔哩源。
 *
 * 定位：用平台自己的公开网页接口，不解析网页、不破解 App 签名、不碰需要登录的能力（1080P+ / 番剧 / 弹幕）。
 * 拿不到的东西就让用户看到「无登录仅 720P」这个事实，而不是假装能播。
 */
class BiliProvider(
    private val http: WeftHttp = WeftHttp(),
) : VideoProvider, SearchDiscovery, DanmakuProvider, SubtitleProvider {

    private val api = BiliApi(http)

    private val sections: List<Triple<String, String, suspend () -> List<BiliVideo>>> = listOf(
        Triple("popular", "哔哩哔哩 · 热门", suspend { api.popular(ps = 16) }),
        Triple("rank_all", "全站排行", suspend { api.ranking(rid = 0, ps = 16) }),
        Triple("rank_anime", "动画排行", suspend { api.ranking(rid = 1, ps = 16) }),
        Triple("rank_game", "游戏排行", suspend { api.ranking(rid = 4, ps = 16) }),
        Triple("rank_knowledge", "知识排行", suspend { api.ranking(rid = 36, ps = 16) }),
    )

    /** 列表页已经拿到的元信息，详情页直接复用，省一次必然 412 的 view 请求。 */
    private val meta = LinkedHashMap<String, BiliVideo>()

    /** 分区级缓存：命中的分区直接返回，只补抓缺失的分区，供上层渐进式刷新。 */
    private val sectionCache = LinkedHashMap<String, Pair<Long, FeedSection>>()

    private val log = Logger.withTag("WeftBili")

    /** 热搜缓存：热词半小时内几乎不变，没必要每次进搜索页都签一次名。 */
    private var hotCache: Pair<Long, List<String>>? = null

    private val start = kotlin.time.TimeSource.Monotonic.markNow()

    private val clock: () -> Long = { start.elapsedNow().inWholeMilliseconds }

    /** 注入 / 清除登录态。上层从本地存档恢复时也走这里，Provider 自己不碰存储。 */
    fun setSession(cookie: String?) = api.setSession(cookie)

    val hasSession: Boolean get() = api.hasSession

    suspend fun qrTicket(): BiliQr = api.qrTicket()

    suspend fun qrPoll(key: String): BiliQrState = api.qrPoll(key)

    suspend fun me(): BiliMe? = api.me()

    override val id: String = ID

    override val displayName: String = "哔哩哔哩"

    override val capabilities: Set<Capability> =
        setOf(Capability.FEED, Capability.SEARCH, Capability.DANMAKU, Capability.SUBTITLE, Capability.COMMENT)

    override suspend fun home(): List<FeedSection> {
        val now = clock()
        val hits = sections.mapNotNull { (key, _, _) ->
            sectionCache[key]?.takeIf { now - it.first < HOME_TTL_MS }?.second
        }
        val misses = sections.filter { (key, _, _) ->
            sectionCache[key]?.let { now - it.first < HOME_TTL_MS } != true
        }
        if (misses.isEmpty()) return hits
        // 分波抓取：模拟器/弱网下同一 host 的并发 TLS 握手非常贵，一次放 5 个会有一部分
        // 直接失败（B 站侧也会对突发并发返回 412）。每波 2 个、波内并发，稳定得多。
        val fetched = ArrayList<FeedSection>()
        val deadline = clock() + HOME_BUDGET_MS
        for (wave in misses.chunked(2)) {
            if (clock() >= deadline) {
                log.w { "budget out, skip ${wave.map { it.first }}" }
                break
            }
            fetched += coroutineScope {
                wave.map { (key, title, loader) ->
                    async {
                        val videos = withTimeoutOrNull(SECTION_TIMEOUT_MS) {
                            runCatching { loader() }
                                .onFailure { log.w { "$key failed: ${it::class.simpleName} ${it.message}" } }
                                .getOrElse { emptyList() }
                        } ?: run {
                            log.w { "$key timeout" }
                            emptyList()
                        }
                        log.v { "$key -> ${videos.size}" }
                        if (videos.isEmpty()) null else FeedSection(key, title, videos.map(::toItem))
                    }
                }.awaitAll().filterNotNull()
            }
        }
        fetched.forEach { sectionCache[it.key] = clock() to it }
        val merged = LinkedHashMap<String, FeedSection>()
        hits.forEach { merged[it.key] = it }
        fetched.forEach { merged[it.key] = it }
        return sections.mapNotNull { merged[it.first] }
    }

    override suspend fun search(query: String, page: Int): FeedPage {
        val keyword = query.trim()
        if (keyword.isEmpty()) return FeedPage(emptyList())
        val videos = runCatching { api.search(keyword, page) }.getOrElse { emptyList() }
        return FeedPage(
            items = videos.map(::toItem),
            nextPage = if (videos.isNotEmpty()) page + 1 else null,
        )
    }

    override suspend fun hotKeywords(limit: Int): List<String> {
        if (limit <= 0) return emptyList()
        val now = clock()
        hotCache?.takeIf { now - it.first < HOT_TTL_MS }?.let { return it.second.take(limit) }
        val fetched = runCatching { api.hotKeywords() }.getOrElse { emptyList() }
        if (fetched.isEmpty()) {
            // 拿不到就沿用旧缓存，别让搜索页的热搜区忽然消失
            return hotCache?.second?.take(limit) ?: emptyList()
        }
        hotCache = now to fetched
        return fetched.take(limit)
    }

    override suspend fun subtitles(id: MediaId): List<SubtitleDocument> {
        val value = id.value
        val bvid = value.substringBefore('|', missingDelimiterValue = value)
        val cid = value.substringAfter('|', missingDelimiterValue = "").toLongOrNull() ?: return emptyList()
        return runCatching { api.subtitles(bvid, cid) }.getOrElse { emptyList() }
    }

    override suspend fun danmaku(id: MediaId): List<DanmakuComment> {
        // bili 的集 id 形如 "BV1xx|cid"；cid 是弹幕的唯一锚点
        val value = id.value
        val bvid = bvidOf(value)
        val cid = cidOf(value)
            ?: value.toLongOrNull()
            ?: return emptyList()
        // 分段数按时长算：先问一次分集列表（通常已缓存上游），拿不到时长就退回整段 XML
        val durationSec = runCatching { api.pages(bvid) }
            .getOrNull()
            ?.firstOrNull { it.cid == cid }
            ?.durationSec
            ?: 0
        if (durationSec <= SEGMENT_SECONDS_FOR_XML_ONLY) {
            return runCatching { api.danmaku(cid) }.getOrElse { emptyList() }
        }
        return api.danmakuSliced(cid, durationSec)
    }

    override suspend fun comments(id: MediaId, page: Int): CommentPage {
        val bvid = bvidOf(id.value)
        val aid = BvId.toAid(bvid)
            ?: throw ProviderError.Unsupported("无法从 $bvid 解析出 av 号，评论区暂不可用")
        return api.comments(aid, page).let { raw ->
            CommentPage(
                items = raw.items.map {
                    MediaComment(
                        id = it.id.toString(),
                        author = it.user,
                        avatarUrl = it.avatar.takeIf { avatar -> avatar.isNotBlank() },
                        text = it.content,
                        likes = it.likes,
                        replies = it.replies,
                        postedAtSec = it.ctimeSec.takeIf { sec -> sec > 0 },
                    )
                },
                total = raw.total,
                nextPage = raw.nextPage,
            )
        }
    }

    override suspend fun detail(id: MediaId): MediaDetail {
        val bvid = bvidOf(id.value)
        val pages = runCatching { api.pages(bvid) }.getOrElse { emptyList() }
        val info = meta[bvid]
        val title = info?.title ?: pages.firstOrNull()?.title ?: bvid
        val episodes = if (pages.size <= 1) {
            listOf(Episode(id = bvid, title = "正片", index = 1, durationMs = (info?.durationSec ?: 0) * 1000L))
        } else {
            pages.map { page ->
                Episode(
                    id = "$bvid|${page.cid}",
                    title = "P${page.index} · ${page.title}",
                    index = page.index,
                    durationMs = page.durationSec * 1000L,
                )
            }
        }
        return MediaDetail(
            id = MediaId(this.id, bvid),
            title = title,
            summary = info?.let { buildSummary(it) },
            posterUrl = info?.cover,
            backdropUrl = info?.cover,
            year = info?.pubYear,
            rating = null,
            genres = listOfNotNull(info?.category),
            author = info?.owner,
            episodes = episodes,
            providerLabel = displayName,
        )
    }

    override suspend fun resolve(id: MediaId, quality: Quality): PlaybackSpec {
        val bvid = bvidOf(id.value)
        val cid = cidOf(id.value) ?: api.pages(bvid).firstOrNull()?.cid
            ?: throw ProviderError.NotFound("拿不到该视频的分集信息")
        val stream = api.stream(bvid, cid)
        return PlaybackSpec(
            candidates = QualityPolicy.apply(stream.candidates, quality),
            durationMs = stream.durationMs.takeIf { it > 0 },
            title = meta[bvid]?.title,
        )
    }

    /** 6 分钟以内一条 XML 就够，省掉分段请求。 */
    private val SEGMENT_SECONDS_FOR_XML_ONLY = 360

    private fun toItem(video: BiliVideo): MediaItem {
        meta[video.bvid] = video
        if (meta.size > 240) meta.remove(meta.keys.first())
        return MediaItem(
            id = MediaId(this.id, video.bvid),
            title = video.title,
            subtitle = listOfNotNull(video.owner.takeIf { it.isNotBlank() }, viewsLabel(video.views))
                .joinToString(" · ")
                .takeIf { it.isNotBlank() },
            posterUrl = video.cover,
            backdropUrl = video.cover,
            year = video.pubYear,
            badge = "B站",
            durationMs = (video.durationSec * 1000L).takeIf { it > 0 },
        )
    }

    private fun buildSummary(video: BiliVideo): String = listOfNotNull(
        video.owner.takeIf { it.isNotBlank() }?.let { "UP 主 · $it" },
        viewsLabel(video.views)?.let { "播放 · $it" },
        video.category?.let { "分区 · $it" },
    ).joinToString("    ")

    private fun viewsLabel(views: Long?): String? {
        val v = views ?: return null
        return when {
            v >= 100_000_000 -> "${(v / 10_000_000) / 10.0} 亿"
            v >= 10_000 -> "${(v / 1_000) / 10.0} 万"
            else -> v.toString()
        }
    }

    private fun bvidOf(value: String): String = value.substringBefore('|')

    private fun cidOf(value: String): Long? =
        value.substringAfter('|', "").toLongOrNull()

    companion object {
        const val ID = "bili"

        /** 首页结果在内存里留 3 分钟：TV 上反复进出首页不该重复冷启动握手。 */
        private const val HOME_TTL_MS = 180_000L
        private const val SECTION_TIMEOUT_MS = 9_000L
        private const val HOT_TTL_MS = 30 * 60 * 1000L
    private const val HOME_BUDGET_MS = 16_000L
    }
}

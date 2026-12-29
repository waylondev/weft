package dev.waylon.weft.provider.acfun

import dev.waylon.weft.core.model.Capability
import dev.waylon.weft.core.model.Container
import dev.waylon.weft.core.model.DanmakuComment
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
import dev.waylon.weft.core.provider.DanmakuProvider
import dev.waylon.weft.core.provider.VideoProvider
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/**
 * AcFun（A 站）内容源。
 *
 * ## 边界与实测结论（2026-12-29 复测）
 * - 排行 `/rest/pc-direct/rank/channel`：可用，每个频道日榜/周榜各 10 条（MONTH 不支持），
 *   无页码；日榜+周榜去重后一次给完，不做本地切片。
 * - 搜索 `/rest/pc-direct/search/video`：**真分页**，页码参数是 `pCursor`（从 1 起，每页 30），
 *   totalNum=600、pageNum=20（总页数）；旧的 `pageNo` 会被忽略、永远返回第一页，勿再用。
 * - 详情：视频页 HTML 里的 `window.videoInfo` 含全部信息与播放地址。
 * - 播放：`ksPlayJson` 给 5 档 HLS（1080p+/1080p/720p/540p/360p），地址带 pkey，
 *   **实测不带 Referer 也能取到 m3u8**；这里仍带上 Referer，避免以后收紧防盗链后整源不可播。
 * - 页面形态：桌面 UA 拿完整版（带分 P 播放地址），移动/TV UA 拿 SEO 版（只有第 1 个 P 的地址），
 *   所以抓页面固定用桌面 UA。
 * - 分 P：`videoList` 给每个 P 的标题与时长，第 n 个 P 的页面是 `/v/ac{稿件号}_{n}`（n 从 2 起），
 *   且该页同样带自己的 `ksPlayJson`——所以多 P 不需要签名接口，按后缀重新取页面即可。
 * - 弹幕 `/rest/pc-direct/new-danmaku/list`：需要 `resourceId`（= `currentVideoInfo.id`，
 *   分 P 时每 P 不同）+ `resourceType=9` + `count<=200` + `pcursor`，GET 即可，
 *   `pcursor=no_more` 表示到底。第一版失败就是漏了 `resourceType` 与 `count`。
 *
 * 能力位：FEED + SEARCH + DANMAKU——这是上游真实能给的东西，不多声明一个字。
 */
class AcFunProvider(
    private val http: WeftHttp = WeftHttp(),
) : VideoProvider, DanmakuProvider {

    /** 一个排行分区。catalog 必须瞬时返回，所以这张表是常量而不是请求结果。 */
    data class Channel(val id: Int, val title: String)

    override val id: String = ID

    override val displayName: String = "A站"

    override val capabilities: Set<Capability> =
        setOf(Capability.FEED, Capability.SEARCH, Capability.DANMAKU)

    // ---- 分区表：逐个实测过 rankList 非空，空分区不进表（进了就是首页一行空白） ----

    override fun catalog(): List<FeedSectionRef> = CHANNELS.map { FeedSectionRef(key = keyOf(it.id), title = it.title) }

    /**
     * 首页只给「热榜 + 四个稳定分区」这几行，且并发取。
     *
     * 12 个分区全取一遍就是 12 个请求，冷启动会把首屏拖到三四秒；
     * 其余分区靠 [catalog] 让用户点进去现取（[section]），那才是它该付出的代价。
     */
    override suspend fun home(): List<FeedSection> = coroutineScope {
        val rows = HOME_CHANNELS.map { channel ->
            channel to async { runCatching { section(keyOf(channel.id), page = 1) }.getOrNull() }
        }
        rows.mapNotNull { (channel, deferred) ->
            val items = deferred.await()?.items.orEmpty()
            items.takeIf { it.isNotEmpty() }?.let {
                FeedSection(key = keyOf(channel.id), title = channel.title, items = it, providerId = id)
            }
        }
    }

    /**
     * 分区第一页。
     *
     * A 站这个入口没有页码：实测 `startPage` / `pageNo` / `page` / `p` 全被忽略，
     * 每次只回固定 10 条；分区列表类接口（region/list、newlist）直接 404。
     * 所以这里做两件事：
     * 1. 把日榜和周榜拼起来（实测两批只重叠 1 条），一屏给到约 19 条真实内容，
     *    比"滑两下就到底"好用，且一条不重复；
     * 2. `nextPage` 只在上游真的还能往下给时才返回——现在恒为 null。
     *    将来 A 站把页码还回来，只要在这个函数里接上 nextPage，界面一行都不用改。
     */
    override suspend fun section(key: String, page: Int): FeedPage? {
        val channelId = channelIdOf(key) ?: return null
        // 上游没有页码：第二页起如实说"没有了"，不发无用请求。
        if (page > 1) return FeedPage(emptyList(), nextPage = null)
        val cards = ArrayList<AcFunCard>()
        val seen = HashSet<String>()
        for (period in listOf("DAY", "WEEK")) {
            // 单个周期失败不该把整行打空：另一个周期能给的照常给。
            val body = runCatching {
                http.getText(rankUrl(channelId, period), headers = WEB_HEADERS, timeoutMs = 10_000)
            }.getOrNull() ?: continue
            AcFunParser.parseRank(body).forEach { card ->
                if (seen.add(card.id)) cards += card
            }
        }
        if (cards.isEmpty()) return FeedPage(emptyList())
        return FeedPage(cards.map { it.toItem() }, nextPage = null)
    }

    override suspend fun search(query: String, page: Int): FeedPage {
        val keyword = query.trim()
        if (keyword.isEmpty()) return FeedPage(emptyList())
        val body = http.getText(searchUrl(keyword, page), headers = WEB_HEADERS, timeoutMs = 12_000)
        val result = AcFunParser.parseSearch(body)
        // pCursor 真分页：优先按总页数判断；上游没给总数时，本页满 30 条才认为可能还有下一页。
        val hasMore = when {
            result.totalPages > 0 -> page < result.totalPages
            result.cards.size >= AcFunParser.SEARCH_PAGE_SIZE -> true
            else -> false
        }
        return FeedPage(
            items = result.cards.map { it.toItem() },
            nextPage = if (hasMore) page + 1 else null,
        )
    }

    override suspend fun detail(id: MediaId): MediaDetail {
        val video = load(id)
        val base = baseValue(id.value)
        val metrics = buildList {
            video.views?.let { add("${it} 播放") }
            video.danmaku?.let { add("${it} 弹幕") }
            video.likes?.let { add("${it} 赞") }
            video.publishedLabel?.let { add(it) }
            video.channel?.let { add(it) }
        }
        // 多 P 才给分集。第 1 个 P 的页面就是稿件本身（不带后缀），
        // 第 n 个 P 是 `/v/ac{稿件号}_{n}`，所以分集 id 就是页面上的那串值。
        val episodes = if (video.parts.size > 1) {
            video.parts.mapIndexed { index, part ->
                Episode(
                    id = pageValue(base, index),
                    title = part.title.ifBlank { "P${index + 1}" },
                    index = index + 1,
                    durationMs = part.durationMs,
                )
            }
        } else {
            emptyList()
        }
        return MediaDetail(
            id = MediaId(providerId = this.id, value = base),
            title = video.title,
            summary = video.description,
            posterUrl = video.cover,
            backdropUrl = video.cover,
            genres = video.tags.take(6),
            metrics = metrics,
            author = video.author,
            episodes = episodes,
            providerLabel = displayName,
        )
    }

    override suspend fun resolve(id: MediaId, quality: Quality): PlaybackSpec {
        val html = http.getText(videoUrl(id.value), headers = WEB_HEADERS, timeoutMs = 12_000)
        val video = AcFunParser.parseVideoInfo(html)
            ?: throw ProviderError.UpstreamChanged("A站视频页结构已变更")
        val plays = video.plays
            .filter { it.url.startsWith("http") }
            .distinctBy { it.url }
        // 少数内容上游只发「有标题没有地址」的页面（同站其他视频正常，说明是这条内容自己的问题），
        // 换地址重试也一样——直接说清楚，别让用户以为是内容被删了。
        if (plays.isEmpty()) throw ProviderError.Unsupported("A站没有给出这条内容的播放地址，换一条试试")
        // SEO 版页面只给第 1 个 P 的地址（playInfo.streams 与 URL 后缀无关），
        // 拿它播 P2 就是「标题是 P2、画面是 P1」。宁可报错也不静默错片。
        if (video.playsWholeItem && partIndex(id.value) > 0) {
            throw ProviderError.NotFound("这个分 P 暂时没有可用的播放地址，请选择其他分 P")
        }

        // A 站给的是竖屏时 width/height 会反过来（1080x1920），清晰度得按短边算，
        // 否则「1080p 上限」会把竖屏 1080p 当成 1920 而误判。
        fun effectiveHeight(play: AcFunPlay): Int? =
            listOfNotNull(play.width, play.height).minOrNull()

        val all = plays.map { play ->
            PlaybackCandidate(
                url = play.url,
                container = Container.HLS,
                height = effectiveHeight(play),
                bandwidth = play.bitrateKbps?.times(1000),
                headers = PLAY_HEADERS,
            )
        }.sortedBy { it.height ?: 0 }

        val capped = all.filter { (it.height ?: 0) <= quality.maxHeight }.ifEmpty { all }
        return PlaybackSpec(
            candidates = capped,
            durationMs = video.durationMs,
            title = video.title,
        )
    }

    /**
     * 弹幕：按 `resourceId` 分页拉全量，页大小 200（上游上限），最多 [MAX_DANMAKU_PAGES] 页。
     *
     * 上限是必要的：直播回放这类内容的弹幕量没有尽头，不设限就等于让播放页一直等。
     * 拿到的按时间排序后返回——播放器自己还要按时间索引，不排也一样，排了日志更好看。
     *
     * 分 P 时 `resourceId` 是每个 P 自己的（见 [AcFunVideo.resourceId]），
     * 所以第 2 个 P 拿到的是它自己的弹幕，不会串到第 1 个 P 上。
     */
    override suspend fun danmaku(id: MediaId): List<DanmakuComment> {
        val video = load(id)
        val index = partIndex(id.value)
        val resourceId = video.parts.getOrNull(index)?.resourceId ?: video.resourceId ?: return emptyList()
        val comments = ArrayList<DanmakuComment>(256)
        var cursor = "1"
        var pages = 0
        while (pages < MAX_DANMAKU_PAGES) {
            val page = AcFunParser.parseDanmaku(
                http.getText(danmakuUrl(resourceId, cursor), headers = WEB_HEADERS, timeoutMs = 8_000),
            )
            comments += page.comments
            cursor = page.nextCursor ?: break
            pages++
        }
        return comments.sortedBy { it.progressMs }
    }

    // ---- 内部 ----

    private suspend fun load(id: MediaId): AcFunVideo {
        val body = http.getText(videoUrl(id.value), headers = WEB_HEADERS, timeoutMs = 12_000)
        return AcFunParser.parseVideoInfo(body)
            ?: throw ProviderError.UpstreamChanged("A站视频页结构已变更")
    }

    private fun AcFunCard.toItem() = MediaItem(
        id = MediaId(providerId = this@AcFunProvider.id, value = id),
        title = title,
        // 作者 / 播放走结构化字段；频道名已作为封面角标，不再拼进副标题。
        author = author,
        views = views,
        posterUrl = cover,
        durationMs = durationMs,
        badge = channel,
    )

    private fun keyOf(channelId: Int): String = "c$channelId"

    private fun channelIdOf(key: String): Int? = key.removePrefix("c").toIntOrNull()

    /** 稿件号：去掉分 P 后缀。`49120384_2` → `49120384`。 */
    private fun baseValue(value: String): String = value.substringBefore('_')

    /** 媒体值里的分 P 序号（从 0 起）：`49120384` → 0，`49120384_3` → 2。 */
    private fun partIndex(value: String): Int {
        val suffix = value.substringAfter('_', "")
        return (suffix.toIntOrNull() ?: 1) - 1
    }

    /** 第 [index] 个 P 的平台页面值：第 1 个是稿件本身，之后是 `{稿件号}_{n}`。 */
    private fun pageValue(base: String, index: Int): String = if (index == 0) base else "${base}_${index + 1}"

    private fun rankUrl(channelId: Int, period: String = "DAY") =
        "https://www.acfun.cn/rest/pc-direct/rank/channel?channelId=$channelId&rankPeriod=$period"

    private fun searchUrl(keyword: String, page: Int) =
        "https://www.acfun.cn/rest/pc-direct/search/video?keyword=${percentEncode(keyword)}" +
            "&pCursor=$page&pageSize=${AcFunParser.SEARCH_PAGE_SIZE}&sortType=1&channelId=0&type=video"

    /** `resourceType=9` 与 `count` 是必填：少一个上游就回 `result=21 参数格式错误`。 */
    private fun danmakuUrl(resourceId: String, cursor: String): String = buildString {
        append("https://www.acfun.cn/rest/pc-direct/new-danmaku/list")
        append("?resourceId=").append(resourceId)
        append("&resourceType=9&enableAdvanced=true")
        append("&pcursor=").append(cursor)
        append("&count=$DANMAKU_PAGE_SIZE")
        append("&sortType=1&asc=true")
    }

    private fun videoUrl(acId: String) = "https://www.acfun.cn/v/ac$acId"

    companion object {
        const val ID = "acfun"

        val CHANNELS: List<Channel> = listOf(
            Channel(0, "热榜"),
            Channel(60, "搞笑"),
            Channel(63, "资讯"),
            Channel(68, "电影杂谈"),
            Channel(59, "主机单机"),
            Channel(1, "MMD·3D"),
            Channel(58, "演奏·乐器"),
            Channel(69, "搏击·健身"),
            Channel(70, "汽车"),
            Channel(123, "综合舞蹈"),
            Channel(125, "新鲜事&正能量"),
            Channel(201, "美妆·造型"),
        )

        /** 首页默认出这四行：一个总榜 + 三个内容最杂的分区。 */
        private val HOME_CHANNELS: List<Channel> = CHANNELS.take(4)

        /**
         * 要明文 HTML，不要压缩体：视频页里的 `ksPlayJson` 要靠正则和括号配平从原文里抠出来，
         * 走一次透明解压对结果没影响，但少一层黑盒。
         *
         * 另：少数内容上游只发「有标题、没有播放地址」的页面（同站其他视频正常），
         * 关不关压缩都一样，那是内容自己的问题，[AcFunProvider.resolve] 会明确告知。
         */
        private val WEB_HEADERS = mapOf(
            "User-Agent" to USER_AGENT,
            "Referer" to "https://www.acfun.cn/",
            "Accept-Encoding" to "identity",
        )

        /** 播放地址虽然是 CDN 直连，带上 Referer 只是防上游以后收紧防盗链，不额外发请求。 */
        private val PLAY_HEADERS = mapOf("Referer" to "https://www.acfun.cn/")

        /**
         * **必须是桌面 UA**。实测（2026-12）：同一个视频页，桌面 UA 返回带
         * `currentVideoInfo.ksPlayJson` 的完整数据，每个分 P 各有自己的播放地址；
         * 换成移动/TV UA 就退回 SEO 精简版——只有稿件级信息，播放地址挪到
         * `var playInfo` 且恒为第 1 个 P 的。用 TV UA 会在多 P 上静默播错片。
         * 排行/搜索/弹幕接口对这个 UA 同样正常（都实测过）。
         */
        private const val USER_AGENT =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

        /** 只做必要的百分号编码：关键词里常见中文、空格、`&`。 */
        internal fun percentEncode(value: String): String = buildString {
            value.encodeToByteArray().forEach { byte ->
                val code = byte.toInt() and 0xFF
                val ch = code.toChar()
                if (ch.isLetterOrDigit() && code < 0x80 || ch in "-._~") {
                    append(ch)
                } else {
                    append('%').append(HEX[code shr 4]).append(HEX[code and 0x0F])
                }
            }
        }

        /** 上游单页上限 200；20 页 = 4000 条，再多就不是正常投稿了。 */
        private const val DANMAKU_PAGE_SIZE = 200
        private const val MAX_DANMAKU_PAGES = 20

        private const val HEX = "0123456789ABCDEF"
    }
}

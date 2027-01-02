package dev.waylon.weft.provider.bilibili

import co.touchlab.kermit.Logger
import java.util.concurrent.ConcurrentHashMap
import dev.waylon.weft.core.model.Capability
import dev.waylon.weft.core.model.Counts
import dev.waylon.weft.core.model.CollectionInfo
import dev.waylon.weft.core.model.CommentPage
import dev.waylon.weft.core.model.MediaComment
import dev.waylon.weft.core.model.Episode
import dev.waylon.weft.core.model.FeedPage
import dev.waylon.weft.core.model.FeedSection
import dev.waylon.weft.core.model.FeedKeys
import dev.waylon.weft.core.model.FeedSectionRef
import dev.waylon.weft.core.model.MediaDetail
import dev.waylon.weft.core.model.DanmakuComment
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.SubtitleDocument
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.model.PlaybackCandidate
import dev.waylon.weft.core.model.PlaybackSpec
import dev.waylon.weft.core.model.QualityPolicy
import dev.waylon.weft.core.model.ProviderError
import dev.waylon.weft.core.model.RelatedPage
import dev.waylon.weft.core.model.Quality
import dev.waylon.weft.core.network.WeftHttp
import dev.waylon.weft.core.provider.CommentSort
import dev.waylon.weft.core.provider.AccountProvider
import dev.waylon.weft.core.provider.AuthorCollectionProvider
import dev.waylon.weft.core.provider.CloudFavoriteProvider
import dev.waylon.weft.core.provider.CollectionProvider
import dev.waylon.weft.core.provider.DanmakuProvider
import dev.waylon.weft.core.provider.FilterableSearch
import dev.waylon.weft.core.provider.LibraryFolder
import dev.waylon.weft.core.provider.LibraryProvider
import dev.waylon.weft.core.provider.ReactionProvider
import dev.waylon.weft.core.provider.SearchFilter
import dev.waylon.weft.core.provider.RelatedProvider
import dev.waylon.weft.core.provider.SearchDiscovery
import dev.waylon.weft.core.provider.SubtitleProvider
import dev.waylon.weft.core.provider.VideoProvider
import dev.waylon.weft.core.provider.WatchReporter
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/**
 * B站（哔哩哔哩）源。
 *
 * 定位：用平台自己的公开网页接口，不解析网页、不破解 App 签名、不碰需要登录的能力（1080P+ / 番剧 / 弹幕）。
 * 拿不到的东西就让用户看到「无登录仅 720P」这个事实，而不是假装能播。
 */
class BiliProvider(
    private val http: WeftHttp = WeftHttp(),
) : VideoProvider, AccountProvider, SearchDiscovery, FilterableSearch, DanmakuProvider, SubtitleProvider, RelatedProvider,
    CollectionProvider, AuthorCollectionProvider, LibraryProvider, WatchReporter, ReactionProvider, CloudFavoriteProvider {

    private val api = BiliApi(http)

    /**
     * 首页分区。
     *
     * 顺序就是首页从上到下的顺序：**热门在最前**（它最像"今天有什么好看"），
     * 之后按题材排（动画/影视/游戏/知识/音乐/生活/全站），直播紧随其后，
     * 几乎不变的「入站必刷」压在最末——
     * 直播封面是塞满弹幕截图和贴纸的图，拉成首屏横幅既糊又乱（见 HomeOrdering 注释）。
     *
     * 行数给到 8 行：云视听那类应用首页之所以"有东西可看"，靠的就是行数够，
     * 三行以内滑两下就到底，用户会觉得这个应用没内容。
     */
    private data class Spec(
        val key: String,
        val title: String,
        /** page 从 1 开始。 */
        val load: suspend (Int) -> List<MediaItem>,
        /**
         * 上游是否真的按页码翻页。
         *
         * true（推荐/热门/直播）：页码是上游认的参数，一页可能只给十几条甚至更少，
         * 但只要这一页不是空的，下一页就还有东西——不能拿"够不够一页"当到底条件，
         * 那会让首页推荐在第一屏就打上"已经到底了"。
         * false（榜单/入站必刷）：接口一次给整张固定清单、没有页码，一次性全量返回，
         * 不做本地切片，也不返回下一页。
         */
        val paged: Boolean = false,
    )

    /**
     * 分区表。**顺序就是「热门」里 chip 的顺序**（推荐是首页第一个页签，单独取）。
     *
     * 分页只认真实的上游能力，不自己造页码：
     * - 推荐 `fresh_idx`、热门 `pn`、直播 `page`：服务端按页返回，[Spec.paged]=true，一页一页接；
     * - 排行榜 `ranking/v2`、入站必刷 `popular/precious`：服务端一次给整张固定清单、没有页码，
     *   这里一次性返回全部，网格自然滚动到底，**不做本地切片、不伪造下一页**。
     */
    private val specs: List<Spec> = listOf(
        // 推荐 = B 站自己的首页推荐流，不是热门榜。fresh_idx 0 起，每加一换一批。
        Spec("recommend", "推荐", { page ->
            api.recommend(freshIdx = page - 1, ps = PAGE_SIZE).map(::toItem)
        }, paged = true),
        Spec("popular", "热门", { page -> popularPage(page) }, paged = true),
        Spec("rank_all", "全站排行", { rankAll(rid = 0) }),
        // 直播紧跟榜单入口：它是这里唯一"非点播"的类型，跟着"全站/必刷"放比塞在一排题材后面好找。
        // （这条不再承担首屏横幅图，位置与封面观感无关了。）
        Spec("live", "正在直播", { page ->
            api.liveRooms(limit = PAGE_SIZE, page = page).map(::toLiveItem)
        }, paged = true),
        // 以下是题材排行：rid 就是 B 站排行榜接口认得的分区号，接口支持多少就开多少。
        // 注意 13（番剧）走的是另一套 bangumi 接口，这里取不到，所以不在表里。
        Spec("rank_anime", "动画排行", { rankAll(rid = 1) }),
        Spec("rank_film", "影视排行", { rankAll(rid = 181) }),
        Spec("rank_game", "游戏排行", { rankAll(rid = 4) }),
        Spec("rank_knowledge", "知识排行", { rankAll(rid = 36) }),
        // 校园学习（208）是知识区下的二级分区：公开课、四六级、考研、竞赛都归这里。
        // ranking/v2 不认二级 rid，所以走老版分区榜；这是真分区，不是拿关键词搜索冒充。
        Spec("rank_study", "校园学习", { regionRankAll(rid = 208) }),
        // 科技区是 B 站 AI / 数码 / 极客内容的实际归属地：B 站没有「AI」分区，
        // 排行接口按 rid 只认 188（科技）/36（知识）——想给"技术前沿"一个入口，只能开这一区。
        Spec("rank_tech", "科技排行", { rankAll(rid = 188) }),
        Spec("rank_doc", "纪录片排行", { rankAll(rid = 177) }),
        Spec("rank_music", "音乐排行", { rankAll(rid = 3) }),
        Spec("rank_life", "生活排行", { rankAll(rid = 160) }),
        Spec("rank_guichu", "鬼畜排行", { rankAll(rid = 119) }),
        Spec("rank_dance", "舞蹈排行", { rankAll(rid = 129) }),
        Spec("rank_fashion", "时尚排行", { rankAll(rid = 155) }),
        Spec("rank_food", "美食排行", { rankAll(rid = 211) }),
        Spec("rank_animal", "动物圈排行", { rankAll(rid = 217) }),
        Spec("rank_car", "汽车排行", { rankAll(rid = 223) }),
        Spec("rank_sport", "运动排行", { rankAll(rid = 234) }),
        Spec("rank_ent", "娱乐排行", { rankAll(rid = 5) }),
        Spec("rank_movie", "电影排行", { rankAll(rid = 23) }),
        Spec("rank_guochuang", "国创排行", { rankAll(rid = 168) }),
        // 入站必刷是 B 站那份几乎不变的经典清单：不跟热点走，放在题材分区后面，
        // 先让用户看到"今天的动画/影视/游戏在排什么"，想看经典再往右翻一格。
        Spec("precious", "入站必刷", { preciousAll() }),
    )

    /** 类别列表：不发网络请求，首页可以立刻把 chips 画出来。 */
    override fun catalog(): List<FeedSectionRef> = specs.map { FeedSectionRef(it.key, it.title) }

    /**
     * 按需取一页。首页切到哪个区才抓哪个区——这也是"首屏不再等九个请求"的原因。
     */
    override suspend fun section(key: String, page: Int): FeedPage? {
        val spec = specs.firstOrNull { it.key == key } ?: return null
        // 固定清单（整榜/必刷）只有一页：第二页起直接结束，不重复请求、也不返回同一批。
        if (!spec.paged && page > 1) return FeedPage(emptyList(), nextPage = null)
        // 失败要抛给 ProviderHub 判成「没取到」，不能就地吞成空列表：
        // 吞了之后界面分不清「断网」和「这个分区真的没有内容」，断网也只会说"暂时没有内容"。
        val items = try {
            spec.load(page)
        } catch (t: Throwable) {
            log.w { "$key p$page failed: ${t::class.simpleName} ${t.message}" }
            throw t
        }
        log.v { "$key p$page -> ${items.size}" }
        // 只有服务端真按页码给的（paged）才续页；固定清单一次给全，next 恒为 null。
        val next = if (items.isEmpty() || !spec.paged) null else page + 1
        return FeedPage(items = items, nextPage = next)
    }

    /**
     * 热门第 N 页；被风控时回落各榜单切片，别让"滑到底"直接断流。
     *
     * 回落到底还是空，说明这一轮一个接口都没通（断网/风控），直接抛：
     * 返回空列表会让界面说"这个分区暂时没有内容"，把"网没通"说成"这里没东西"。
     */
    private suspend fun popularPage(page: Int): List<MediaItem> {
        var reachable = false
        val direct = runCatching { api.popular(ps = PAGE_SIZE, pn = page) }
            .onSuccess { reachable = true }
            .onFailure { log.w { "popular pn=$page failed: ${it::class.simpleName} ${it.message}" } }
            .getOrDefault(emptyList())
        if (direct.isNotEmpty()) return direct.map(::toItem)
        log.w { "popular pn=$page 空，回落整榜" }
        // 仅第一页允许用整榜兜底一次；续页失败就停止，不能拿第一页的榜重复凑下一页。
        if (page == 1) {
            for (rid in listOf(0, 1, 4, 36)) {
                val all = runCatching { api.ranking(rid = rid, ps = RANK_DEPTH) }
                    .onSuccess { reachable = true }
                    .onFailure { log.w { "ranking $rid failed: ${it::class.simpleName} ${it.message}" } }
                    .getOrElse { emptyList() }
                if (all.isNotEmpty()) return all.map(::toItem)
            }
        }
        if (!reachable) error("popular pn=$page 一个接口都没通")
        return emptyList()
    }

    /** 入站必刷：接口一次给固定全集（实测约 98 条），直接全量返回，不做本地分页。 */
    private suspend fun preciousAll(): List<MediaItem> =
        api.precious(ps = PRECIOUS_DEPTH).map(::toItem)

    /**
     * 榜单：ranking/v2 没有页码，一次返回整张榜（各分区实测约 90–100 条），
     * 直接全量交给网格滚动，不做本地切片。
     *
     * 十分钟内复用同一张榜：避免重复拉整榜，也避免榜单顺序在两次请求间微调导致内容跳动。
     */
    private suspend fun rankAll(rid: Int): List<MediaItem> =
        cachedRank("rank:$rid") { api.ranking(rid = rid, ps = RANK_DEPTH) }

    /**
     * 二级分区榜（校园学习 208 等）：`ranking/v2` 对这类 rid 直接回 -400，
     * 走老版 `ranking/region`——同样是一次给整张榜、没有页码的真分区榜。
     */
    private suspend fun regionRankAll(rid: Int): List<MediaItem> =
        cachedRank("region:$rid") { api.regionRanking(rid = rid, ps = RANK_DEPTH) }

    private suspend fun cachedRank(key: String, fetch: suspend () -> List<BiliVideo>): List<MediaItem> {
        val now = clock()
        val cached = rankCache[key]?.takeIf { now - it.first < RANK_TTL_MS }?.second
        val all = cached ?: fetch().also { rankCache[key] = now to it }
        return all.map(::toItem)
    }

    /**
     * 列表页已经拿到的元信息，详情页直接复用，省一次必然 412 的 view 请求。
     *
     * 必须是并发容器：首页 9 个分区 + 续页协程在写，详情页点赞在读，用 LinkedHashMap
     * 会在真机上偶发 ConcurrentModificationException，外层 runCatching 一吞就变成
     * "点了没反应、日志里什么都没有"。
     */
    private val meta = ConcurrentHashMap<String, BiliVideo>()

    /** 直播间元信息同样来自列表页：取流接口不给标题，二次请求又要吃 -352。 */
    private val liveCache = ConcurrentHashMap<Long, BiliLiveRoom>()

    /**
     * 分区级缓存：命中的分区直接返回，只补抓缺失的分区，供上层渐进式刷新。
     * 首页分波 async 并发写、详情/续页并发读，必须用并发容器（同 [meta]）。
     */
    private val sectionCache = ConcurrentHashMap<String, Pair<Long, FeedSection>>()

    /** 榜单缓存：`rank:<rid>` / `region:<rid>` -> (抓取时刻, 整张榜)。续页反复切片同一张榜，没必要每页重拉。 */
    private val rankCache = ConcurrentHashMap<String, Pair<Long, List<BiliVideo>>>()

    private val log = Logger.withTag("WeftBili")

    /** 热搜缓存：热词半小时内几乎不变，没必要每次进搜索页都签一次名。 */
    private var hotCache: Pair<Long, List<String>>? = null

    private val start = kotlin.time.TimeSource.Monotonic.markNow()

    private val clock: () -> Long = { start.elapsedNow().inWholeMilliseconds }

    /** 注入 / 清除登录态。上层从本地存档恢复时也走这里，Provider 自己不碰存储。 */
    /** 内部用：账号把自己的 cookie 交给自己。宿主只走 [AccountProvider.restoreSession]。 */
    private fun setSession(cookie: String?) = api.setSession(cookie)

    /** csrf 被内部补全后，把最新 cookie 交回上层落盘。 */
    // ---- AccountProvider：把 B 站自己的形态翻译成中立形态，宿主不认识 BiliQr/BiliMe ----

    override fun restoreSession(session: String) = setSession(session)

    override fun clearSession() = setSession(null)

    override fun onSessionRefreshed(block: (String) -> Unit) {
        api.onSessionRefreshed = block
    }

    val hasSession: Boolean get() = api.hasSession

    override suspend fun qrTicket(): AccountProvider.QrTicket =
        api.qrTicket().let { AccountProvider.QrTicket(content = it.url, key = it.key) }

    override suspend fun qrPoll(key: String): AccountProvider.QrState = when (val state = api.qrPoll(key)) {
        BiliQrState.Waiting -> AccountProvider.QrState.Waiting
        BiliQrState.Scanned -> AccountProvider.QrState.Scanned
        BiliQrState.Expired -> AccountProvider.QrState.Expired
        is BiliQrState.Confirmed -> AccountProvider.QrState.Confirmed(state.cookie)
        BiliQrState.ConfirmedWithoutCookie -> AccountProvider.QrState.ConfirmedWithoutSession
        is BiliQrState.Unknown -> AccountProvider.QrState.Unknown(state.code)
    }

    override suspend fun me(): AccountProvider.User? =
        api.me()?.let { AccountProvider.User(id = it.mid.toString(), name = it.name, avatarUrl = it.face) }

    override val id: String = ID

    override val displayName: String = "B站"

    override val loginHint: String =
        "当前版本播放最高 720P，大会员画质暂不支持，本应用不会绕过平台限制。"

    override val capabilities: Set<Capability> =
        setOf(
            Capability.FEED,
            Capability.SEARCH,
            Capability.LIVE,
            Capability.DANMAKU,
            Capability.SUBTITLE,
            Capability.COMMENT,
            Capability.AUTHOR_COLLECTION,
        )

    override suspend fun home(): List<FeedSection> {
        val now = clock()
        val hits = specs.mapNotNull { spec ->
            sectionCache[spec.key]?.takeIf { now - it.first < HOME_TTL_MS }?.second
        }
        val misses = specs.filter { spec ->
            sectionCache[spec.key]?.let { now - it.first < HOME_TTL_MS } != true
        }
        if (misses.isEmpty()) return hits
        // 分波抓取：模拟器/弱网下同一 host 的并发 TLS 握手非常贵，一次放 5 个会有一部分
        // 直接失败（B 站侧也会对突发并发返回 412）。每波 2 个、波内并发，稳定得多。
        //
        // 首页现在已经改成"按需取一个分区"，这条路只剩兜底（也仍被单测和别的端用着）。
        val fetched = ArrayList<FeedSection>()
        val deadline = clock() + HOME_BUDGET_MS
        for (wave in misses.chunked(2)) {
            if (clock() >= deadline) {
                log.w { "budget out, skip ${wave.map { it.key }}" }
                break
            }
            fetched += coroutineScope {
                wave.map { spec ->
                    async {
                        val items = withTimeoutOrNull(SECTION_TIMEOUT_MS) {
                            runCatching { spec.load(1) }
                                .onFailure { log.w { "${spec.key} failed: ${it::class.simpleName} ${it.message}" } }
                                .getOrElse { emptyList() }
                        } ?: run {
                            log.w { "${spec.key} timeout" }
                            emptyList()
                        }
                        log.v { "${spec.key} -> ${items.size}" }
                        if (items.isEmpty()) null else FeedSection(spec.key, spec.title, items, providerId = ID)
                    }
                }.awaitAll().filterNotNull()
            }
        }
        fetched.forEach { sectionCache[it.key] = clock() to it }
        val merged = LinkedHashMap<String, FeedSection>()
        hits.forEach { merged[it.key] = it }
        fetched.forEach { merged[it.key] = it }
        return specs.mapNotNull { merged[it.key] }
    }

    /**
     * 首页分区续页。
     *
     * 契约只有一条：**上游真能往下给，就返回 nextPage；给不出来，就返回 nextPage = null**。
     * 界面只认这一条，不认"第几页"——
     * - 热门 `popular?pn`、推荐 `fresh_idx`、直播 `page`：上游真分页，一页一页接；
     * - 排行榜 `ranking/v2`、入站必刷 `precious`：整榜/全集一次给完，nextPage 恒为 null，
     *   不会走到这里；
     * - 分区投稿流（`newlist` / `dynamic/region`）：实测服务端已忽略 pn（同一批）或直接 -404，
     *   不拿它硬凑分页。
     *
     * 哪天 B 站把分区页码还回来，只需在对应 spec 接成真分页，界面一行都不用动。
     */
    override suspend fun sectionPage(sectionKey: String, page: Int): FeedPage {
        if (page < 2) return FeedPage(emptyList())
        // 兼容两种写法：`popular`（源内）与 `bili/popular`（聚合层加了前缀）。
        return section(FeedKeys.local(sectionKey), page) ?: FeedPage(emptyList())
    }

    override suspend fun search(query: String, page: Int): FeedPage {
        val keyword = query.trim()
        if (keyword.isEmpty()) return FeedPage(emptyList())
        // 失败必须冒出去：以前这里 runCatching 吞成空列表，被风控/断网时界面说
        // 「没有找到这部片子」，用户以为片库里真的没有（真机实测：响应里只有 v_voucher）。
        val result = api.searchPage(keyword, page)
        return FeedPage(
            items = result.videos.map(::toItem),
            // 优先用服务端 numPages 判底：少页排序（如 order=click 只有 1 页）不再多探一次空页。
            nextPage = BiliSearchPaging.nextPage(page, result.numPages, result.videos.size),
        )
    }

    /**
     * 带约束的搜索。时长交给服务端的四档粗筛，排序交给 `order`——
     * 这两件事原本只能本地做，等于白扔了平台的能力。
     */
    override suspend fun search(query: String, page: Int, filter: SearchFilter): FeedPage {
        val keyword = query.trim()
        if (keyword.isEmpty()) return FeedPage(emptyList())
        val result = api.searchPage(keyword, page, filter)
        return FeedPage(
            items = result.videos.map(::toItem),
            nextPage = BiliSearchPaging.nextPage(page, result.numPages, result.videos.size),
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

    /**
     * 直播（`live:<roomId>`）没有视频 cid，弹幕走另一套 wss 协议、当前未接入；
     * 这里按内容形态关闭弹幕能力，播放页就不会放出点了永远空转的弹幕开关。
     * 这是源对「自己的某类内容」的能力声明，公共播放层不认识 `live:` 前缀。
     */
    override fun supports(id: MediaId): Boolean = !id.value.startsWith(LIVE_PREFIX)

    override suspend fun danmaku(id: MediaId): List<DanmakuComment> {
        // bili 的集 id 形如 "BV1xx|cid"；cid 是弹幕的唯一锚点
        val value = id.value
        val bvid = bvidOf(value)
        val cid = cidOf(value)
            ?: value.toLongOrNull()
            // 外部直达（dest=play:BVxxx）不带 cid：用分集列表补一次，
            // 少一个参数就整片没弹幕，这不该由用户承担
            ?: runCatching { api.pages(bvid).firstOrNull()?.cid }.getOrNull()
            ?: run {
                log.w { "danmaku 无法确定 cid: $value" }
                return emptyList()
            }
        val durationSec = runCatching { api.pages(bvid) }
            .getOrNull()
            ?.firstOrNull { it.cid == cid }
            ?.durationSec
            ?: 0
        // 只用分段接口（seg.so，protobuf）。老 XML 接口 `list.so` 现在带
        // `Content-Encoding: deflate`，而 OkHttp 只透明解 gzip——短于 6 分钟的片子
        // 走那条路拿到的是压缩字节，解析必然失败、弹幕空白。
        val list = runCatching { api.danmakuSliced(cid, durationSec.coerceAtLeast(1)) }
            .onFailure { log.w { "danmaku cid=$cid 失败: ${it::class.simpleName} ${it.message}" } }
            .getOrDefault(emptyList())
        log.w { "danmaku bvid=$bvid cid=$cid dur=${durationSec}s -> ${list.size} 条" }
        return list
    }

    override suspend fun comments(id: MediaId, cursor: String?, sort: CommentSort): CommentPage {
        val bvid = bvidOf(id.value)
        val aid = BvId.toAid(bvid)
            ?: throw ProviderError.Unsupported("无法从 $bvid 解析出 av 号，评论区暂不可用")
        return api.comments(aid, cursor, sort).let { raw ->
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
                nextCursor = raw.nextCursor,
            )
        }
    }

    /**
     * 相关推荐。直播不做（直播间的"相关"是另一个分区接口，收益不值这个复杂度）。
     * B站 archive/related 没有分页游标、也不识别 limit（一次返回约 40 条全集）：
     * 诚实单批、nextPage 恒 null，UI 不触底、不造假，也不按页大小截断上游推荐。
     * 网络 / 解析失败直接抛，由详情页首屏容错隐藏；业务 code!=0 由 BiliApi 降级为空。
     */
    override suspend fun relatedPage(id: MediaId, page: Int, limit: Int): RelatedPage {
        if (id.value.startsWith(LIVE_PREFIX)) return RelatedPage(emptyList(), null)
        val bvid = bvidOf(id.value)
        if (bvid.isBlank()) return RelatedPage(emptyList(), null)
        return RelatedPage(api.related(bvid, limit).map(::toItem), nextPage = null)
    }

    override suspend fun collectionPage(collectionId: String, page: Int, limit: Int): FeedPage {
        val pageSize = limit.coerceIn(1, 30)
        // 视频系列（series）与 UGC 合集（season）是两个上游接口，用前缀区分；
        // 旧的 "<mid>_<seasonId>" 纯数字格式保持不变（详情入口、深链、已入库收藏都依赖它）。
        if (collectionId.startsWith(SERIES_ID_PREFIX)) {
            val parts = collectionId.removePrefix(SERIES_ID_PREFIX).split("_")
            val mid = parts.getOrNull(0)?.toLongOrNull()
            val seriesId = parts.getOrNull(1)?.toLongOrNull()
            if (mid == null || seriesId == null) return FeedPage(emptyList(), null)
            return api.seriesArchives(mid, seriesId, page, pageSize).toFeedPage(page, pageSize)
        }

        // id 由 detail 的 CollectionInfo 生成："<mid>_<seasonId>"。
        // 非法 id 属于能力内的坏参数，返回空页（不把解析异常抛到 UI），与「上游成功但无内容」同处理。
        val parts = collectionId.split("_")
        val mid = parts.getOrNull(0)?.toLongOrNull()
        val seasonId = parts.getOrNull(1)?.toLongOrNull()
        if (mid == null || seasonId == null) return FeedPage(emptyList(), null)
        return api.seasonArchives(mid, seasonId, page, pageSize).toFeedPage(page, pageSize)
    }

    /**
     * 作者名下的合集/系列聚合。作者 id 就是 B 站 mid；非法 id 同坏参数返回空页、不发请求。
     * 上游是「先合集后系列」的混合真分页，页长固定小值（见 [BiliApi.seasonsSeriesList]）。
     */
    override suspend fun authorCollections(authorId: String, page: Int, limit: Int): FeedPage {
        val mid = authorId.toLongOrNull()
        if (mid == null || mid <= 0) return FeedPage(emptyList(), null)
        val pageSize = limit.coerceIn(1, AUTHOR_COLLECTION_PAGE_SIZE)
        val result = api.seasonsSeriesList(mid, page, pageSize)
        val items = result.items.map { summary ->
            MediaItem(
                id = MediaId(this.id, summary.routeId),
                title = summary.title,
                posterUrl = summary.cover,
                // 合集/系列没有播放量与时长；集数走 subtitle，卡片元信息行在无结构化字段时回退显示它。
                subtitle = summary.total?.takeIf { it > 0 }?.let { "$it 集" },
                badge = if (summary.kind == "series") "系列" else "合集",
            )
        }
        return FeedPage(items, nextPageOf(items, result.total, page, pageSize))
    }

    /** 合集 / 系列分集页统一的真分页判定：优先上游 total，缺失时用「本页满页」启发式，空页即到底。 */
    private fun BiliApi.BiliSeasonPage.toFeedPage(page: Int, pageSize: Int): FeedPage {
        val items = videos.map(::toItem)
        return FeedPage(items, nextPageOf(items, total, page, pageSize))
    }

    private fun nextPageOf(
        items: List<MediaItem>,
        total: Int?,
        page: Int,
        pageSize: Int,
    ): Int? = when {
        items.isEmpty() -> null
        total != null -> if (page * pageSize < total) page + 1 else null
        items.size >= pageSize -> page + 1
        else -> null
    }

    // ---------------- 我的库 ----------------

    override suspend fun watchLater(page: Int): FeedPage {
        val list = api.toView(page)
        // 稍后再看同样带「看到第几秒」，也要带 cid：点卡片直接续播到正确那 P
        val items = list.mapNotNull { video ->
            runCatching {
                toItem(video).copy(
                    episodeId = video.cid?.takeIf { it > 0 }?.let { "${video.bvid}|$it" },
                )
            }.getOrNull()
        }
        return FeedPage(items = items, nextPage = if (items.isEmpty()) null else page + 1)
    }

    /** 点赞过的视频：顺序照上游（最近点赞在前），点开走详情页，和收藏夹一致。 */
    override suspend fun likes(page: Int): FeedPage {
        val data = api.likedVideos(page)
        val items = data.videos.mapNotNull { runCatching { toItem(it) }.getOrNull() }
        return FeedPage(items = items, nextPage = if (data.hasMore && items.isNotEmpty()) page + 1 else null)
    }

    override suspend fun folders(): List<LibraryFolder> = api.favFolders().map { folder ->
        LibraryFolder(
            id = folder.id.toString(),
            title = folder.title,
            count = folder.count,
            coverUrl = null,
        )
    }

    override suspend fun folderItems(folderId: String, page: Int): FeedPage {
        val list = api.favItems(folderId, page)
        val items = list.mapNotNull { runCatching { toItem(it) }.getOrNull() }
        return FeedPage(items = items, nextPage = if (items.size < 20) null else page + 1)
    }

    /** 历史分页要靠上游 cursor（max + view_at + business），页码只是我们的对外契约。 */
    private var historyCursor: Long? = null
    private var historyViewAt: Long? = null
    private var historyBusiness: String? = null

    override suspend fun history(page: Int): FeedPage {
        if (page <= 1) {
            historyCursor = null
            historyViewAt = null
            historyBusiness = null
        }
        val data = api.history(
            page = page,
            cursorMax = historyCursor,
            cursorViewAt = historyViewAt,
            cursorBusiness = historyBusiness,
        )
        historyCursor = data.cursorMax
        historyViewAt = data.cursorViewAt
        historyBusiness = data.cursorBusiness
        val items = data.videos.mapNotNull { video ->
            runCatching {
                toItem(video).copy(
                    // 历史卡片上的「年份」是观看时间的年份（2026），对用户毫无意义还占一行；
                    // 卡片改成只留「UP 主 · 播放量」，信息密度反而更高。
                    year = null,
                    // 带上具体那一 P 的 cid，点下去才能续播到正确的那一集
                    episodeId = video.cid?.takeIf { it > 0 }?.let { "${video.bvid}|$it" },
                )
            }.getOrNull()
        }
        // 上游给不出下一段 cursor 就是到底了；不拿「这一页不足 20 条」猜
        return FeedPage(items = items, nextPage = if (data.hasMore) page + 1 else null)
    }

    /**
     * 播放进度回写云端：电视上看一半，手机端历史里就能接着看。
     *
     * cid 优先用播放器给的（分 P 视频必须落在正确那 P），退回列表缓存里的；
     * aid 列表里未必有，缺就回查一次 view 并缓存。任何一步拿不到就放弃，
     * 上报本身不是播放的前置条件。
     */
    override suspend fun isLiked(id: MediaId): Boolean? = runCatching {
        val bvid = bvidOf(id.value)
        val aid = api.view(bvid)?.aid ?: return@runCatching null
        api.liked(aid)
    }.getOrNull()

    override suspend fun setLiked(id: MediaId, liked: Boolean): Boolean = try {
        val bvid = bvidOf(id.value)
        // aid 优先用列表页已经拿到的：`/x/web-interface/view` 在风控时段经常 412，
        // 为了点个赞先赌一次详情请求，结果就是"点了没反应、日志里什么都没有"。
        val aid = meta[bvid]?.aid?.takeIf { it > 0 }
            ?: runCatching { api.view(bvid)?.aid }.getOrNull()
            ?: 0L
        if (aid <= 0L) {
            log.w { "like skipped bvid=$bvid aid 未知" }
            false
        } else {
            api.like(aid, liked)
        }
    } catch (t: Throwable) {
        // 吞异常但不吞原因：真机排查时"什么都没有"是最贵的
        log.w { "setLiked 抛异常 bvid=${id.value} ${t::class.simpleName}: ${t.message}" }
        false
    }

    /**
     * 登录态下把「在 Weft 收藏 / 取消收藏」同步到 B 站默认收藏夹。
     * 本地收藏才是全源事实源，这里只是可选的云端副作用：aid 优先用列表/详情已缓存的，
     * 拿不到再回查一次 view；任何失败都返回 false，由详情页给弱提示，绝不回滚本地。
     */
    override suspend fun setCloudFavorite(id: MediaId, added: Boolean): Boolean = try {
        if (!api.hasSession) return false
        val bvid = bvidOf(id.value)
        val aid = meta[bvid]?.aid?.takeIf { it > 0 }
            ?: runCatching { api.view(bvid)?.aid }.getOrNull()
            ?: 0L
        if (aid <= 0L) {
            log.w { "cloudFav skipped bvid=$bvid aid 未知" }
            false
        } else {
            api.favorite(aid, added)
        }
    } catch (t: Throwable) {
        log.w { "setCloudFavorite 异常 bvid=${id.value} ${t::class.simpleName}: ${t.message}" }
        false
    }

    override suspend fun reportProgress(
        mediaId: MediaId,
        episodeId: String?,
        positionSec: Int,
        durationSec: Int,
    ) {
        if (!api.hasSession) return
        val bvid = runCatching { bvidOf(mediaId.value) }.getOrNull() ?: return
        if (bvid.startsWith(LIVE_PREFIX)) return
        val cid = episodeId?.substringAfter('|')?.toLongOrNull()
            ?: meta[bvid]?.cid
            ?: runCatching { api.pages(bvid).firstOrNull()?.cid }.getOrNull()
            ?: return
        val cached = meta[bvid]
        val aid = cached?.aid
            ?: runCatching { api.view(bvid) }.getOrNull()
                ?.also { if (it.title.isNotBlank()) meta[bvid] = it }
                ?.aid
            ?: return
        if (aid <= 0L) return
        api.heartbeat(bvid, aid, cid, positionSec, durationSec)
    }

    override suspend fun detail(id: MediaId): MediaDetail {
        if (id.value.startsWith(LIVE_PREFIX)) {
            return liveDetail(id.value.removePrefix(LIVE_PREFIX).toLongOrNull())
        }
        val bvid = bvidOf(id.value)
        // 列表缓存下来的 meta 是"瘦"的：搜索、相关推荐里拿到的节点常常既没有播放数、
        // 也没有分 P 数，直接拿来渲染就会出现「下面写着选集 69、上面只显示 4:36」这种自相矛盾。
        // 所以详情页一律以 view 为准，view 拿不到才退回列表缓存；pages 与 view 并发，不叠加等待。
        val (pagesResult, viewResult) = coroutineScope {
            val pagesJob = async { runCatching { api.pages(bvid) } }
            val viewJob = async { runCatching { api.view(bvid) } }
            pagesJob.await() to viewJob.await()
        }
        val pages = pagesResult.getOrDefault(emptyList())
        val fresh = viewResult.getOrNull()?.takeIf { it.title.isNotBlank() }
        fresh?.let { meta[bvid] = it }
        val info = fresh ?: meta[bvid]
        val errors = listOfNotNull(pagesResult.exceptionOrNull(), viewResult.exceptionOrNull())

        // 确定性下架（view/pages 明确回 -404/-2）：本次没有拿到任何新鲜数据（view 标题或分 P）时，
        // 即使列表缓存 meta 里还留着旧标题，也不能拿旧数据造「正片」壳——那会让用户点播放才发现失效。
        // 若 pages 成功拿到分 P，说明内容仍在，继续走缓存 / 分 P 降级。
        val notFound = errors.filterIsInstance<ProviderError.NotFound>().firstOrNull()
        if (notFound != null && fresh == null && pages.isEmpty()) {
            throw notFound
        }

        // 没有任何可渲染数据（无新鲜 view、无缓存 meta、无分 P）时才抛错：
        // 登录 / 地区 / 限流 / 网络 / 超时等可操作分类优先，其次任意上游错误；
        // 最后是「code=0 但 data 为空」这类结构异常——无法确定是下架还是接口降级，
        // 不能默认报「已下架」（不可重试），按可重试的上游变化处理。
        // 只要 meta 或分 P 还能渲染，就照常降级，把准确错误留给播放页。
        if (info == null && pages.isEmpty()) {
            val classified = errors.firstOrNull {
                it is ProviderError.AuthRequired || it is ProviderError.RegionBlocked ||
                    it is ProviderError.RateLimited || it is ProviderError.Network ||
                    it is ProviderError.Timeout
            } as? ProviderError
            throw classified
                ?: errors.filterIsInstance<ProviderError>().firstOrNull()
                ?: ProviderError.UpstreamChanged("视频详情返回为空或结构异常，请稍后重试")
        }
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
            // 没写简介就给空：拿 UP 主/播放/分区拼一段"伪简介"会和上面的胶囊、指标行重复两遍
            summary = info?.desc?.trim()?.takeIf { it.isNotBlank() },
            posterUrl = info?.cover,
            backdropUrl = info?.cover,
            year = info?.pubYear,
            rating = null,
            genres = listOfNotNull(info?.category),
            metrics = info?.let { buildMetrics(it, episodes.firstOrNull()?.durationMs) }.orEmpty(),
            author = info?.owner,
            episodes = episodes,
            providerLabel = displayName,
            coverAspect = info?.coverAspect,
            collection = info?.let { video ->
                val mid = video.ownerMid
                val seasonId = video.seasonId
                val title = video.seasonTitle?.takeIf { it.isNotBlank() }
                if (mid != null && mid > 0 && seasonId != null && seasonId > 0 && title != null) {
                    CollectionInfo(
                        // 源内不透明 id：mid / seasonId 都是数字，用 '_' 分隔，collectionPage 原样拆回。
                        id = "${mid}_$seasonId",
                        title = title,
                        total = video.seasonTotal?.takeIf { it > 0 },
                    )
                } else {
                    null
                }
            },
            authorId = info?.ownerMid?.toString(),
        )
    }

    override suspend fun resolve(id: MediaId, quality: Quality): PlaybackSpec {
        if (id.value.startsWith(LIVE_PREFIX)) return resolveLive(id.value.removePrefix(LIVE_PREFIX).toLongOrNull())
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

    /** 直播详情。房间信息来自列表缓存，缓存未命中时只显示房间号，不额外打接口。 */
    private fun liveDetail(roomId: Long?): MediaDetail {
        if (roomId == null || roomId <= 0) throw ProviderError.NotFound("直播间地址无效")
        val room = liveCache[roomId]
        val summary = listOfNotNull(
            room?.anchor?.takeIf { it.isNotBlank() }?.let { "主播 · $it" },
            room?.area?.takeIf { it.isNotBlank() }?.let { "分区 · $it" },
            room?.let { "在线 · ${Counts.short(it.online)}" },
        ).joinToString("    ")
        return MediaDetail(
            id = MediaId(this.id, "$LIVE_PREFIX$roomId"),
            title = room?.title ?: "直播间 $roomId",
            summary = summary.takeIf { it.isNotBlank() },
            posterUrl = room?.cover,
            backdropUrl = room?.cover,
            genres = listOfNotNull(room?.area?.takeIf { it.isNotBlank() }),
            author = room?.anchor?.takeIf { it.isNotBlank() },
            episodes = listOf(Episode(id = "$LIVE_PREFIX$roomId", title = "直播中", index = 1)),
            isLive = true,
            providerLabel = displayName,
        )
    }

    private suspend fun resolveLive(roomId: Long?): PlaybackSpec {
        if (roomId == null || roomId <= 0) throw ProviderError.NotFound("直播间地址无效")
        return when (val result = api.liveStream(roomId)) {
            is BiliLiveResult.OnAir -> PlaybackSpec(
                candidates = listOf(
                    PlaybackCandidate(
                        url = result.stream.url,
                        container = result.stream.container,
                        videoCodec = "avc1",
                        headers = BiliApi.STREAM_HEADERS,
                    ),
                ),
                isLive = true,
                title = liveCache[roomId]?.title,
            )
            BiliLiveResult.Offline -> throw ProviderError.NotFound("主播当前未开播")
        }
    }

    private fun toLiveItem(room: BiliLiveRoom): MediaItem {
        liveCache[room.roomId] = room
        if (liveCache.size > 120) liveCache.remove(liveCache.keys.first())
        return MediaItem(
            id = MediaId(this.id, "$LIVE_PREFIX${room.roomId}"),
            title = room.title,
            subtitle = listOfNotNull(
                room.anchor.takeIf { it.isNotBlank() },
                "在线 ${Counts.short(room.online)}",
            ).joinToString(" · "),
            posterUrl = room.cover.takeIf { it.isNotBlank() },
            backdropUrl = room.cover.takeIf { it.isNotBlank() },
            badge = "直播",
            live = true,
        )
    }

    private fun toItem(video: BiliVideo): MediaItem {
        meta[video.bvid] = video
        if (meta.size > 240) meta.keys.firstOrNull()?.let { meta.remove(it) }
        return MediaItem(
            id = MediaId(this.id, video.bvid),
            title = video.title,
            // 作者 / 播放 / 日期走结构化字段，由卡片统一排版；不再拼进 subtitle 造成重复。
            author = video.owner.takeIf { it.isNotBlank() },
            views = video.views,
            publishedAt = video.pubDate,
            posterUrl = video.cover,
            backdropUrl = video.cover,
            year = video.pubYear,
            badge = "B站",
            durationMs = (video.durationSec * 1000L).takeIf { it > 0 },
            parts = video.parts,
            // 稍后再看带着「看到第几秒」：卡片下方的进度条就是靠这个填的
            progress = video.progressSec
                ?.takeIf { video.durationSec > 0 && it > 0 }
                ?.let { (it.toFloat() / video.durationSec).coerceIn(0f, 1f) },
        )
    }

    /** 详情页信息条：播放 / 弹幕 / 时长 / 发布日，空的一律不占位。 */
    private fun buildMetrics(video: BiliVideo, durationMs: Long?): List<String> {
        val seconds = ((durationMs ?: 0L) / 1000L).takeIf { it > 0 }
            ?: video.durationSec.toLong().takeIf { it > 0 }
        val length = seconds?.let { s ->
            val h = s / 3600
            val m = (s % 3600) / 60
            val sec = s % 60
            if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
        }
        // 多 P 作品的 duration 是所有 P 的总和，写出来就是「21:21:24」这种读不懂的数字，
        // 换成「共 63 集」，这才是用户在这条视频上真正想知道的信息。
        val parts = video.parts?.takeIf { it > 1 }
        return listOfNotNull(
            viewsLabel(video.views)?.let { "播放 $it" },
            video.danmaku?.takeIf { it > 0 }?.let { "弹幕 ${Counts.short(it)}" },
            video.likes?.takeIf { it > 0 }?.let { "点赞 ${Counts.short(it)}" },
            parts?.let { "共 $it 集" } ?: length,
            video.pubDate,
        )
    }

    private fun viewsLabel(views: Long?): String? = views?.let(Counts::short)

    private fun bvidOf(value: String): String = value.substringBefore('|')

    private fun cidOf(value: String): Long? =
        value.substringAfter('|', "").toLongOrNull()

    companion object {
        const val ID = "bili"

        /** 直播的 MediaId 约定：`live:{roomId}`。与视频的 `BVxxxx|cid` 形态互不冲突。 */
        const val LIVE_PREFIX = "live:"

        /** 视频系列（series）合集 id 前缀，与 UGC 合集的纯数字 `<mid>_<seasonId>` 区分。 */
        const val SERIES_ID_PREFIX = "series_"

        /** 作者合集/系列混合列表的页长：上游每项预载 archives，ps=10 实测稳定，过大易 -504/-400。 */
        private const val AUTHOR_COLLECTION_PAGE_SIZE = 10

        /** 首页结果在内存里留 3 分钟：TV 上反复进出首页不该重复冷启动握手。 */
        private const val HOME_TTL_MS = 180_000L
        private const val SECTION_TIMEOUT_MS = 9_000L
        private const val HOT_TTL_MS = 30 * 60 * 1000L
        // 必须小于 ProviderHub.homeTimeoutMs：外层一超时会把**已经抓到的分区一起丢掉**，
        // 之前 16s 对 9s，等于弱网下首页永远是空的。
        private const val HOME_BUDGET_MS = 7_000L

        /** 真分页源每次向服务端要的条数（电视一屏约 4×4）；只用于 pn/游标请求，不是本地切片大小。 */
        const val PAGE_SIZE = 16
        /** 入站必刷接口一次给固定全集（实测约 98 条）；给足上限，一次性取回。 */
        private const val PRECIOUS_DEPTH = 100

        /**
         * 排行榜接口（ranking/v2）没有页码，一次给整张榜，各分区实测约 90–100 条；
         * 这是请求条数上限，取回后一次性展示，不做本地翻页。
         */
        const val RANK_DEPTH = 100

        /** 一张榜在十分钟内基本不变；缓存只为避免重复拉整榜、并让同一次浏览内顺序稳定。 */
        private const val RANK_TTL_MS = 10 * 60 * 1000L

        val RANK_RIDS = mapOf(
            "rank_all" to 0,
            "rank_anime" to 1,
            "rank_game" to 4,
            "rank_knowledge" to 36,
            "rank_music" to 3,
            "rank_film" to 181,
            "rank_life" to 160,
        )
    }
}

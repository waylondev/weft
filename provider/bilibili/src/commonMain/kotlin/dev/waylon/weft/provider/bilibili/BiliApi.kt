package dev.waylon.weft.provider.bilibili

import dev.waylon.weft.core.model.Container
import dev.waylon.weft.core.model.DanmakuComment
import dev.waylon.weft.core.model.PlaybackCandidate
import dev.waylon.weft.core.model.ProviderError
import dev.waylon.weft.core.network.WeftHttp
import dev.waylon.weft.core.provider.CommentSort
import dev.waylon.weft.core.provider.SearchFilter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.concurrent.Volatile
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay

/** 列表页需要的字段，刻意扁平。 */
internal data class BiliVideo(
    val bvid: String,
    /** 稿件号。播放进度上报（heartbeat）必须带它，列表接口里叫 aid（收藏夹里叫 id）。 */
    val aid: Long? = null,
    val title: String,
    val cover: String,
    val owner: String,
    val durationSec: Int,
    val views: Long?,
    val category: String?,
    val pubYear: Int?,
    val cid: Long?,
    /** 简介正文。列表接口没有，只有 view 接口给。 */
    val desc: String = "",
    /** 弹幕数、点赞数：详情页的信息条要用。 */
    val danmaku: Long? = null,
    val likes: Long? = null,
    /** 发布日（yyyy-MM-dd）。电视上比"年份"更有信息量。 */
    val pubDate: String? = null,
    /** 封面宽高比（宽 ÷ 高）。只有 view 接口的 dimension 给，列表接口没有。 */
    val coverAspect: Float? = null,
    /** 看到第几秒。只有「稍后再看」这类带进度的列表返回，其余为 null。 */
    val progressSec: Int? = null,
    /**
     * 分 P 数。合集/多 P 作品才会有意义的值。
     *
     * 收藏夹这类列表把「所有 P 的总时长」放在 duration 里，一个 63 集的教程就变成
     * "21:21:24"，卡片上那串数字既读不懂也用不上；有 P 数时改显示「63P」。
     */
    val parts: Int? = null,
    /** 作者 mid。合集归档接口需要它；只有 view 给，列表节点为 null。 */
    val ownerMid: Long? = null,
    /** 所属 UGC 合集（ugc_season）id / 标题 / 总集数；只有 view 给，列表节点为 null。 */
    val seasonId: Long? = null,
    val seasonTitle: String? = null,
    val seasonTotal: Int? = null,
)

/** 扫码登录：一张二维码（内容 + 轮询 key）。 */
data class BiliQr(val url: String, val key: String)

/** 扫码进度。B 站用 86101/86090/86038 表达，这里翻成四态，未识别的码原样带出。 */
sealed interface BiliQrState {
    data object Waiting : BiliQrState
    data object Scanned : BiliQrState
    data object Expired : BiliQrState
    data class Confirmed(val cookie: String) : BiliQrState

    /**
     * 上游已确认（code=0）但响应里没带可用的 SESSDATA。
     *
     * 这不是「过期」：手机上确实已经点了确认，是凭证没落到我们手里。
     * 单独一态，UI 才能说人话（重扫一次），而不是骗用户说二维码过期了。
     */
    data object ConfirmedWithoutCookie : BiliQrState

    /** 没见过的返回码：原样保留，日志和界面都能定位。 */
    data class Unknown(val code: Int) : BiliQrState
}

/** 已登录账号的最小画像。 */
data class BiliMe(val mid: Long, val name: String, val face: String)

internal data class BiliPage(val cid: Long, val title: String, val durationSec: Int, val index: Int)

/** 一条评论，字段只留界面上真正显示的部分。 */
internal data class BiliComment(
    val id: Long,
    val user: String,
    val avatar: String,
    val content: String,
    val likes: Int,
    val replies: Int,
    val ctimeSec: Long,
)

internal data class BiliCommentPage(
    val items: List<BiliComment>,
    val total: Int,
    val nextCursor: String?,
)

/** 收藏夹目录项。 */
/** 历史一页：条目 + 上游 cursor（没有 cursor 时说明到底了）。 */
internal data class BiliHistoryPage(
    val videos: List<BiliVideo>,
    val cursorMax: Long?,
    val cursorViewAt: Long?,
    val cursorBusiness: String?,
) {
    val hasMore: Boolean get() = cursorMax != null && videos.isNotEmpty()
}

/** 点赞列表一页：条目 + 上游的 has_more（没有总数）。 */
internal data class BiliLikedPage(val videos: List<BiliVideo>, val hasMore: Boolean)

internal data class BiliFolder(val id: Long, val title: String, val count: Int)

internal data class BiliStream(
    val candidates: List<PlaybackCandidate>,
    val durationMs: Long,
)

/**
 * B 站公开网页接口封装。
 *
 * 只用免登录可用的五个端点：热门、分区排行、搜索（WBI 签名）、分集列表、取流。
 * 取流走 `fnval=1` 的 progressive MP4（durl），因为电视端不引入 DASH 合并的复杂度；
 * 无登录态下最高 720P，这是平台侧限制，不造假。
 */
/**
 * 搜索一页结果与服务端总页数。[numPages] 为 null 表示响应未带总页数，
 * 上层回退到「满页才续页」的启发式。
 */
internal data class BiliSearchPage(
    val videos: List<BiliVideo>,
    val numPages: Int?,
)

/**
 * B站搜索分页的纯决策（便于单测）：优先信任服务端 [numPages]；
 * 缺失时只有本页取满 [DEFAULT_PAGE_SIZE] 才试探下一页，短页 / 空页立即到底。
 *
 * 不能用「本页非空就给下一页」：少页排序（如 `order=click` 只召回 9 条、`numPages=1`）
 * 会在末页多发一次请求，而末页返回的 `code=0` 空体又被当成软风控重试，最终在列表尾部
 * 误报「加载失败，点此重试」。
 */
internal object BiliSearchPaging {
    const val DEFAULT_PAGE_SIZE = 20

    fun nextPage(
        current: Int,
        numPages: Int?,
        returned: Int,
        pageSize: Int = DEFAULT_PAGE_SIZE,
    ): Int? {
        if (returned <= 0) return null
        if (numPages != null && numPages > 0) {
            return if (current < numPages) current + 1 else null
        }
        val size = pageSize.takeIf { it > 0 } ?: DEFAULT_PAGE_SIZE
        return if (returned >= size) current + 1 else null
    }
}

internal class BiliApi(private val http: WeftHttp) {

    private val log = co.touchlab.kermit.Logger.withTag("WeftAuth")

    private var mixinKey: String? = null
    private var mixinKeyAt: Long = 0

    /** 指纹 cookie：不带 buvid3/buvid4 时，家用 IP 上部分 ranking 分区会被风控打 -352。 */
    private var cookie: String? = null
    private var cookieAt: Long = 0

    /** 登录态 cookie（SESSDATA / bili_jct / DedeUserID）。为空即免登录模式，不伪造能力。 */
    @Volatile
    private var session: String? = null

    /** 二维码生命周期内冻结的指纹 cookie，保证 generate 与 poll 是同一个会话。 */
    private var qrFingerprint: String? = null

    /**
     * session 被内部补全（比如从 nav 的 Set-Cookie 里补到新的 bili_jct）时回调上层落盘。
     *
     * 不落盘的话，冷启动又会用回登录时那串可能早就失效的 csrf，点赞就一直 -111。
     */
    var onSessionRefreshed: ((String) -> Unit)? = null

    fun setSession(value: String?) {
        session = value?.takeIf { it.isNotBlank() }
    }

    val hasSession: Boolean get() = session != null

    /**
     * 二维码：generate 拿 url + key，poll 用 key 轮询。
     *
     * 关键点：一张二维码是**和生成时的指纹 cookie 绑定**的。generate 与 poll 之间
     * 如果 buvid3 变了（或 poll 干脆不带），扫码确认后上游会当成另一个会话，
     * 直接回 `86038 已失效`——表现就是「明明登录了，电视上却显示二维码过期」。
     * 所以生成时把指纹冻结下来，整个生命周期内 poll 都复用它。
     */
    suspend fun qrTicket(): BiliQr {
        val headers = passportHeaders()
        qrFingerprint = cookie
        val body = http.getText("$PASSPORT/x/passport-login/web/qrcode/generate", headers)
        val data = root(body)["data"] as? JsonObject ?: throw ProviderError.UpstreamChanged("二维码接口缺少 data")
        val url = data.string("url").orEmpty()
        val key = data.string("qrcode_key").orEmpty()
        if (url.isBlank() || key.isBlank()) throw ProviderError.UpstreamChanged("二维码接口返回空值")
        return BiliQr(url = url, key = key)
    }

    suspend fun qrPoll(key: String): BiliQrState {
        val response = http.getTextWithHeaders(
            "$PASSPORT/x/passport-login/web/qrcode/poll?qrcode_key=$key",
            passportHeaders(frozen = true),
        )
        val node = root(response.body)
        val data = node["data"] as? JsonObject ?: return BiliQrState.Unknown(node.int("code") ?: -1)
        return when (val code = data.int("code") ?: -1) {
            0 -> {
                val url = data.string("url").orEmpty()
                val setCookie = response.header("set-cookie").orEmpty()
                val refreshToken = data.string("refresh_token").orEmpty()
                val cookie = BiliLoginCookie.fromCrossDomain(url)
                    ?: BiliLoginCookie.fromSetCookie(setCookie)
                    ?: refreshTokenCookie(refreshToken)
                // 一条原样日志就能定位「凭证去哪了」：url 有没有、Set-Cookie 有没有、refresh_token 有没有
                log.w {
                    "poll 确认 code=0 urlLen=${url.length} setCookieLen=${setCookie.length} " +
                        "refreshTokenLen=${refreshToken.length} 取到凭证=${cookie != null}"
                }
                cookie?.let { BiliQrState.Confirmed(it) } ?: BiliQrState.ConfirmedWithoutCookie
            }
            // 86101 未扫码；个别版本用 86091 表示「已扫码待确认」
            86101 -> BiliQrState.Waiting
            86090, 86091 -> BiliQrState.Scanned
            // 86038 已失效；86167 部分版本也会返回同样的语义
            86038, 86167 -> BiliQrState.Expired
            else -> BiliQrState.Unknown(code)
        }
    }

    /**
     * passport 域名的请求头。
     *
     * 和内容接口不同：登录相关接口认的是站点根 Referer（`https://www.bilibili.com/`），
     * 传 `…/v/popular/all` 这类深链在部分时段会被当成跨站请求，返回的码不可信。
     */
    private suspend fun passportHeaders(frozen: Boolean = false): Map<String, String> {
        val base = if (frozen) withCookies(qrFingerprint ?: cookie, null) else headers()
        return base + ("Referer" to "https://www.bilibili.com/")
    }

    /** 用当前 cookie 换账号信息；未登录返回 null，不抛异常。 */
    suspend fun me(): BiliMe? = runCatching {
        val root = root(http.getText("$API/x/web-interface/nav", headers()))
        if ((root.int("code") ?: -1) != 0) return@runCatching null
        val data = root["data"] as? JsonObject ?: return@runCatching null
        val mid = data.long("mid") ?: 0L
        if (mid == 0L) return@runCatching null
        BiliMe(
            mid = mid,
            name = data.string("uname").orEmpty().ifBlank { "已登录" },
            face = data.string("face").normalizeImageUrl(),
        )
    }.getOrNull()

    suspend fun popular(ps: Int = 18, pn: Int = 1): List<BiliVideo> {
        val body = getTextNoRisk("$API/x/web-interface/popular?ps=$ps&pn=$pn", headers())
        return parseVideoList(body, "data.list")
    }

    /**
     * 首页推荐流。
     *
     * 这是 B 站网页首页那一条「推荐」，不是热门榜——它带个性化与新鲜度，重开一次就不一样。
     * `fresh_idx` 是"第几批"：0 起每加一给一批新内容，所以首页续页直接拿它当页码。
     * 只收 `goto == "av"`：同一个流里还有直播、番剧、课程，那些点开是另一个播放器。
     */
    suspend fun recommend(freshIdx: Int, ps: Int = 16): List<BiliVideo> {
        val query = Wbi.sign(
            params = mapOf(
                "ps" to ps.toString(),
                "fresh_type" to "3",
                "fresh_idx" to freshIdx.toString(),
                // 少这个字段时实测会偶发 -999（风控/参数校验），带上同值就稳定。
                "fresh_idx_1h" to freshIdx.toString(),
                "feed_version" to "V8",
                "homepage_ver" to "1",
                "platform" to "web",
            ),
            mixinKey = key(),
            timestampSec = nowSec(),
        )
        val body = getTextNoRisk("$API/x/web-interface/wbi/index/top/feed/rcmd?$query", headers())
        return parseVideoList(body, "data.item") { node ->
            val goto = node.string("goto")
            goto == null || goto == "av"
        }
    }

    /**
     * 入站必刷。
     *
     * 实测这个接口忽略 `page_size`/`page`，一次给固定全集（98 条左右）；
     * 上层一次性全量展示，不做本地分页。
     */
    suspend fun precious(ps: Int = 100): List<BiliVideo> {
        val body = getTextNoRisk("$API/x/web-interface/popular/precious?page_size=$ps&page=1", headers())
        return parseVideoList(body, "data.list").take(ps)
    }

    /** 分区排行榜：无页码，一次返回整张榜（各分区约 90–100 条），ps 只作安全上限。 */
    suspend fun ranking(rid: Int, ps: Int = 100): List<BiliVideo> {
        val body = getTextNoRisk("$API/x/web-interface/ranking/v2?rid=$rid&type=all", headers())
        return parseVideoList(body, "data.list").take(ps)
    }

    /**
     * 老版分区榜 `ranking/region`：`ranking/v2` 只认一级分区（知识 36、科技 188 等），
     * 二级分区（校园学习 208 等）在 v2 上直接 -400；这条老接口认，而且是真正的分区榜，
     * 不是拿关键词去搜索冒充分区。`data` 本身就是数组，没有页码。
     */
    suspend fun regionRanking(rid: Int, day: Int = 3, ps: Int = 100): List<BiliVideo> {
        val body = getTextNoRisk("$API/x/web-interface/ranking/region?rid=$rid&day=$day", headers())
        val root = root(body)
        val code = root.int("code") ?: -1
        if (code != 0) throw codeError(code, root.string("message").orEmpty())
        val list = root["data"] as? JsonArray ?: return emptyList()
        return list.mapNotNull { (it as? JsonObject)?.let(::videoFrom) }.take(ps)
    }

    suspend fun search(keyword: String, page: Int, filter: SearchFilter = SearchFilter.Default): List<BiliVideo> =
        searchPage(keyword, page, filter).videos

    /**
     * 搜索一页，额外透出服务端总页数 [BiliSearchPage.numPages]，供上层决定是否还有下一页。
     * 重试 / 风控语义与 [search] 完全一致，只是把分页元信息一并带回。
     */
    suspend fun searchPage(
        keyword: String,
        page: Int,
        filter: SearchFilter = SearchFilter.Default,
    ): BiliSearchPage {
        val extra = BiliSearchParams.extraParams(filter)
        // B 站搜索对连续切排序/翻页很敏感，登录态也会间歇回 -412（HTTP 200 里的业务码）。
        // 这类"频率风控"等一小会儿、换新 wts 再试一次往往就过；只重试限流，不放大其它错误。
        var lastRisk: ProviderError.RateLimited? = null
        repeat(SEARCH_MAX_ATTEMPTS) { attempt ->
            try {
                val query = searchQuery(keyword, page, extra)
                // 搜索是片单的主链路，一条被 412 挡住就等于一整行消失；
                // 和 popular/ranking 一样先走一次"脱 Referer 重试"的兜底。
                val body = getTextNoRisk("$API/x/web-interface/wbi/search/type?$query", headers())
                log.w {
                    "search k=$keyword p=$page attempt=${attempt + 1} len=${body.length} " +
                        "soft=${softBlockedBody(body)} hasResult=${body.contains("\"result\"")} body=${body.take(180)}"
                }
                return parseSearchResponse(body, page)
            } catch (e: ProviderError.RateLimited) {
                lastRisk = e
                if (attempt < SEARCH_MAX_ATTEMPTS - 1) {
                    val waitMs = SEARCH_RETRY_DELAY_MS * (attempt + 1)
                    log.w { "search 被风控，${waitMs}ms 后重试: ${e.message}" }
                    delay(waitMs)
                }
            }
        }
        throw lastRisk ?: ProviderError.RateLimited(message = "搜索失败，请稍后再试")
    }

    /** 拼搜索 query：优先 wbi 签名（每次重试都用新时间戳），拿不到密钥退回老接口。 */
    private suspend fun searchQuery(keyword: String, page: Int, extra: Map<String, String>): String =
        runCatching {
            Wbi.sign(
                params = mapOf(
                    "search_type" to "video",
                    "keyword" to keyword,
                    "page" to page.toString(),
                ) + extra,
                mixinKey = key(),
                timestampSec = nowSec(),
            )
        }.getOrElse {
            // 拿不到密钥时退回老接口，失败也不影响其它分区
            val tail = extra.entries.joinToString("") { "&${it.key}=${Wbi.encode(it.value)}" }
            "search_type=video&keyword=${Wbi.encode(keyword)}&page=$page$tail"
        }

    /**
     * 搜索热词（网页搜索框下面那排「大家都在搜」）。
     *
     * 这个接口在 `/wbi/` 下面，必须签名；签名失败时直接返回空，
     * 由上层决定是否显示热搜区——热搜拿不到不是错误，只是少一个入口。
     */
    suspend fun hotKeywords(): List<String> {
        val query = runCatching {
            Wbi.sign(
                params = mapOf("limit" to "20"),
                mixinKey = key(),
                timestampSec = nowSec(),
            )
        }.getOrNull() ?: return emptyList()
        val body = runCatching {
            http.getText("$API/x/web-interface/wbi/search/square?$query", headers())
        }.getOrNull() ?: return emptyList()
        return parseBiliHotKeywords(body)
    }

    // ---------------- 我的库：稍后再看 / 收藏夹 ----------------

    /**
     * 稍后再看。
     *
     * `data.list` 的字段和搜索列表同构（bvid/pic/owner/duration/stat），
     * 所以直接复用 [parseVideoList]。未登录给 `-101`，这里转成
     * [ProviderError.AuthRequired]，让 UI 走扫码引导而不是红色报错。
     */
    suspend fun toView(page: Int = 1, ps: Int = 20): List<BiliVideo> {
        requireSession("稍后再看")
        val body = http.getText("$API/x/v2/history/toview?pn=$page&ps=$ps", headers())
        return parseVideoList(body, "data.list")
    }

    /**
     * 观看历史。
     *
     * 走网页端现在真正在用的 cursor 端点：`/x/web-interface/history/cursor`，
     * 分页靠 `max + view_at + business` 三元组而不是页码。旧端点 `/x/v2/history`
     * 仍可用，作为兜底——两个端点字段名还不完全一样（`author_name` vs `owner.name`、
     * 封面有时只给 `covers` 数组），所以解析全部按「能拿到就用」处理，坏一条不影响整页。
     *
     * 上游没有稳定的总数，返回空页即到底。
     */
    suspend fun history(
        page: Int = 1,
        ps: Int = 20,
        cursorMax: Long? = null,
        cursorViewAt: Long? = null,
        cursorBusiness: String? = null,
    ): BiliHistoryPage {
        requireSession("观看历史")
        return historyPage(page, ps, cursorMax, cursorViewAt, cursorBusiness)
    }

    private suspend fun historyPage(
        page: Int,
        ps: Int,
        cursorMax: Long?,
        cursorViewAt: Long?,
        cursorBusiness: String?,
    ): BiliHistoryPage {
        // 实测：网页登录态下 cursor 端点会回 code=0 但列表为空（它服务另一种登录态），
        // 旧的 /x/v2/history 反而稳定给数据。所以 v2 当主路，cursor 当兜底。
        val legacy = legacyHistoryPage(ps, page)
        if (legacy.videos.isNotEmpty()) return legacy
        val query = buildString {
            append("?search_type=archive&ps=").append(ps)
            append("&max=").append(cursorMax ?: 0L)
            if (cursorViewAt != null) append("&view_at=").append(cursorViewAt)
            if (cursorBusiness != null) append("&business=").append(cursorBusiness)
        }
        val body = http.getText("$API/x/web-interface/history/cursor$query", headers())
        val root = root(body)
        val code = root.int("code") ?: -1
        if (code == -101) throw ProviderError.AuthRequired("登录已过期，请重新扫码")
        val items = if (code == 0) parseHistoryItems(root) else emptyList()
        val cursor = (root["data"] as? JsonObject)?.get("cursor") as? JsonObject
        log.w { "history cursor 兜底 page=$page code=$code items=${items.size}" }
        return BiliHistoryPage(
            videos = items,
            cursorMax = cursor?.long("max"),
            cursorViewAt = cursor?.long("view_at"),
            cursorBusiness = cursor?.string("business"),
        )
    }

    /** 旧端点：页码分页，没有 cursor。 */
    private suspend fun legacyHistoryPage(ps: Int, page: Int): BiliHistoryPage {
        val body = runCatching { http.getText("$API/x/v2/history?pn=$page&ps=$ps", headers()) }.getOrNull()
            ?: return BiliHistoryPage(emptyList(), null, null, null)
        val root = runCatching { root(body) }.getOrNull()
            ?: return BiliHistoryPage(emptyList(), null, null, null)
        val code = root.int("code") ?: -1
        if (code == -101) throw ProviderError.AuthRequired("登录已过期，请重新扫码")
        val items = parseHistoryItems(root)
        log.w { "history v2 page=$page code=$code items=${items.size}" }
        // 封面字段各版本不一致：缺封面时把首条原样打出来（含 key 与候选字段），按真实字段修
        if (items.any { it.cover.isBlank() }) {
            val data = root["data"]
            val raw = when (data) {
                is JsonArray -> data.firstOrNull()
                is JsonObject -> (data["list"] as? JsonArray)?.firstOrNull()
                else -> null
            }
            val first = raw as? JsonObject
            log.w {
                "history v2 首条 keys=${first?.keys} cover=${first?.string("cover")} " +
                    "pic=${first?.string("pic")} raw=${first?.toString()?.take(320)}"
            }
        }
        // v2 用页码分页：满 ps 条就还有下一页（把下一页页码借 cursorMax 传出去）
        return BiliHistoryPage(items, if (items.size >= ps) page + 1L else null, null, null)
    }

    private fun parseHistoryItems(root: JsonObject): List<BiliVideo> {
        val data = root["data"] ?: return emptyList()
        val list = when (data) {
            is JsonArray -> data
            is JsonObject -> data["list"] as? JsonArray ?: return emptyList()
            else -> return emptyList()
        }
        return list.mapNotNull { element ->
            val node = element as? JsonObject ?: return@mapNotNull null
            val bvid = node.string("bvid")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val title = node.string("title").orEmpty().ifBlank { node.string("long_title").orEmpty() }
            if (title.isBlank()) return@mapNotNull null
            // 实测 v2/history 的封面字段叫 `pic`（不是 cover），UP 主在 `owner.name` 里
            val cover = node.string("cover")?.takeIf { it.isNotBlank() }
                ?: node.string("pic")?.takeIf { it.isNotBlank() }
                ?: (node["covers"] as? JsonArray)?.firstOrNull()?.jsonPrimitive?.content
            val history = node["history"] as? JsonObject
            val owner = node.string("author_name")?.takeIf { it.isNotBlank() }
                ?: (node["owner"] as? JsonObject)?.string("name")
            BiliVideo(
                bvid = bvid,
                aid = node.long("aid"),
                title = title,
                cover = cover.normalizeImageUrl(),
                owner = owner.orEmpty(),
                durationSec = node.int("duration") ?: 0,
                views = null,
                category = null,
                pubYear = node.long("view_at")?.let { epochToYear(it) },
                cid = history?.long("cid"),
                progressSec = node.int("progress"),
                parts = node.int("videos")?.takeIf { it > 1 },
            )
        }
    }

    /**
     * 观看进度上报（heartbeat）。
     *
     * 不上报的话，「在电视上看了一半」这件事只有本机知道：手机端的历史是空的，
     * 换台电视也续不上。这里把进度写回账号云端，和网页端看片是一个行为。
     *
     * csrf 必须带（服务端校验 Origin+csrf），否则会被当成匿名请求丢掉。
     * 任何失败都只是少一条历史，绝不该影响播放，所以整段 runCatching 静默。
     */
    suspend fun heartbeat(
        bvid: String,
        aid: Long,
        cid: Long,
        progressSec: Int,
        durationSec: Int,
    ): Boolean {
        if (!hasSession) return false
        val csrf = cookieValue("bili_jct") ?: return false
        val sec = progressSec.coerceAtLeast(0).toLong()
        val now = nowSec()
        val uid = cookieValue("DedeUserID")
        // 最小心跳：文档里能跑通的最小集合就是这四个参数。
        val minimal = "aid=$aid&bvid=$bvid&played_time=$sec&csrf=$csrf"
        // 完整心跳：网页播放器实际发的字段，补了 cid / mid / realtime / play_type。
        val full = buildString {
            append(minimal)
            append("&cid=").append(cid)
            if (uid != null) append("&mid=").append(uid)
            append("&real_played_time=").append(sec)
            append("&realtime=").append(sec)
            append("&start_ts=").append(now - sec)
            append("&type=3&dt=2&play_type=0")
        }
        return runCatching {
            log.w {
                "heartbeat 诊断 cookieKeys=" +
                    session.orEmpty().split(";").map { it.trim().substringBefore('=') }.joinToString(",") +
                    " csrfLen=${csrf.length} aid=$aid"
            }
            for ((label, body) in listOf("minimal" to minimal, "full" to full)) {
                val text = http.postForm("$API/x/click-interface/web/heartbeat", body, heartbeatHeaders(bvid))
                val res = root(text)
                val code = res.int("code") ?: -1
                log.w {
                    "heartbeat $label aid=$aid cid=$cid ${sec}s/${durationSec}s code=$code " +
                        "msg=${res.string("message")}"
                }
                if (code == 0) return@runCatching true
            }
            false
        }.getOrElse { failure ->
            log.w { "heartbeat 异常 bvid=$bvid ${failure.message}" }
            false
        }
    }

    /**
     * 心跳必须带 Origin：服务端拿 Referer + Origin + csrf 三者一起校验，
     * 少一个就回 -400（请求错误），看着像参数问题、其实是跨站校验没过。
     */
    private suspend fun heartbeatHeaders(bvid: String): Map<String, String> = headers() + mapOf(
        "Origin" to "https://www.bilibili.com",
        // Referer 落到具体视频页：服务端拿它和 csrf 一起校验来源
        "Referer" to "https://www.bilibili.com/video/$bvid",
    )

    /** 从 Cookie 里取一个字段（SESSDATA / bili_jct / DedeUserID 都是这么读的）。 */
    private fun cookieValue(name: String): String? = session
        ?.split(";")
        ?.map { it.trim() }
        ?.firstOrNull { it.startsWith("$name=") }
        ?.substringAfter('=')
        ?.takeIf { it.isNotBlank() && it != "0" }

    /** 从 Cookie 里取 bili_jct，它就是网页端的 csrf。 */
    /**
     * 写接口需要的 csrf（就是 cookie 里的 bili_jct）。
     *
     * 新扫码接口返回的 crossDomain 通常只有 SESSDATA + DedeUserID，**没有 bili_jct**；
     * 网页端是在访问 bilibili.com 时由 Set-Cookie 下发的。这里照做一次并补进内存会话，
     * 否则点赞/收藏会静默返回 false——用户看到的就是"点了没反应"。
     */
    suspend fun ensureCsrf(force: Boolean = false): String? {
        if (!force) csrfToken()?.let { return it }
        val current = session
        if (current == null || !current.contains("SESSDATA=")) {
            log.w { "csrf 缺失且没有登录态 session=${if (current == null) "null" else "无SESSDATA"}" }
            return null
        }
        // 补 csrf 不能只盯 nav：真机上 nav 常年回 setCookieLen=0，bili_jct 只在
        // 站点域/登录域下发。按"从近到远"依次问三个入口，谁给就收谁的。
        var jct: String? = null
        var tried = ""
        for (url in listOf(
            "$API/x/web-interface/nav",
            "https://www.bilibili.com/",
            "$PASSPORT/x/passport-login/web/cookie/info",
        )) {
            val setCookie = runCatching {
                http.getTextWithHeaders(url, headers(), timeoutMs = 6_000).header("set-cookie")
            }.getOrNull()
            tried += "${url.substringAfterLast('/')}:${setCookie?.length ?: 0} "
            jct = BiliLoginCookie.valueOf(setCookie, "bili_jct")
            if (!jct.isNullOrBlank()) break
        }
        log.w { "csrf 补齐 $tried 取到=${jct != null}" }
        if (jct.isNullOrBlank()) return null
        val merged = if (current.contains("bili_jct=")) {
            current.replace(Regex("bili_jct=[^;]*"), "bili_jct=$jct")
        } else {
            "$current; bili_jct=$jct"
        }
        session = merged
        runCatching { onSessionRefreshed?.invoke(merged) }
        return jct
    }

    private fun csrfToken(): String? = session
        ?.split(";")
        ?.map { it.trim() }
        ?.firstOrNull { it.startsWith("bili_jct=") }
        ?.substringAfter('=')
        ?.takeIf { it.isNotBlank() }

    /**
     * 点赞 / 取消点赞。
     *
     * `like=1` 点赞、`like=2` 取消。写接口必须有 csrf（bili_jct），
     * 并且要把 Origin/Referer 指到视频页，否则 Web 端接口一律 -400。
     */
    suspend fun like(aid: Long, liked: Boolean): Boolean {
        var code = -1
        repeat(2) { attempt ->
            val csrf = ensureCsrf(force = attempt > 0) ?: run {
                log.w { "like 中止：没有 csrf（登录态可能已失效）" }
                return false
            }
            // 网页端点赞接口是 /x/web-interface/archive/like；旧的 /x/v2/view/like 是 APP 端签名接口，
            // 直接 GET/POST 会 404，真机上表现就是"点了完全没反应"。
            val body = http.postForm(
                "$API/x/web-interface/archive/like",
                body = "aid=$aid&like=" + (if (liked) "1" else "2") + "&csrf=$csrf",
                headers = headers() + mapOf(
                    "Origin" to "https://www.bilibili.com",
                    "Referer" to "https://www.bilibili.com/video/av$aid",
                ),
                timeoutMs = 10_000,
            )
            code = root(body).int("code") ?: -1
            log.w { "like aid=$aid liked=$liked attempt=$attempt code=$code" }
            if (code == 0) return true
            // -111 是 csrf 校验失败：扫码拿到的那串 bili_jct 常和新的 SESSDATA 不配套。
            // 拿当前 SESSDATA 再走一次 nav，服务端会下发配套的 csrf，然后重试一次。
            if (code != -111 && code != -352) return false
        }
        return false
    }

    /** 当前用户是否已点赞这条视频；未登录直接 null。 */
    suspend fun liked(aid: Long): Boolean? {
        // has/like 是轻接口，不吃风控；/x/v2/view?aid= 在未登录和高峰时段常 412。
        runCatching {
            val quick = root(http.getText("$API/x/web-interface/archive/has/like?aid=$aid", headers()))
            val flag = (quick["data"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull()
            if (quick.int("code") == 0 && flag != null) return flag == 1
        }
        me()?.mid ?: return null
        val body = http.getText("$API/x/v2/view?aid=$aid", headers())
        val root = root(body)
        val data = root["data"] as? JsonObject ?: return null
        val relation = data["relation"] as? JsonObject ?: return null
        // relation.like 是 0/1；字段缺失说明登录态不被认
        return when (val value = relation.int("like")) {
            null -> null
            else -> value == 1
        }
    }

    /**
     * 我点赞过的视频（自己的「点赞」列表）。
     *
     * 端点是 `/x/space/like/video`，字段和搜索/热门同构（`pic` / `owner.name` / `stat.view`
     * / `duration`），所以直接复用同一套解析，不另写一遍。
     * 只问自己的 mid：入口在「我的库」，别人的点赞不是这里的事。
     */
    suspend fun likedVideos(page: Int = 1, ps: Int = 20): BiliLikedPage {
        requireSession("点赞列表")
        val mid = me()?.mid ?: throw ProviderError.AuthRequired("登录已过期，请重新扫码")
        val body = http.getText("$API/x/space/like/video?vmid=$mid&pn=$page&ps=$ps", headers())
        val root = root(body)
        when (val code = root.int("code")) {
            0 -> Unit
            -101 -> throw ProviderError.AuthRequired("登录已过期，请重新扫码")
            // 用户空间接口风控更严，把它讲成人话，别把 JSON 错误码抛到界面上
            -352, -412, -799 -> throw ProviderError.RateLimited(message = "B 站限制了点赞列表的访问，稍后再试")
            else -> throw ProviderError.UpstreamChanged("点赞列表返回 $code")
        }
        val data = root["data"] as? JsonObject ?: return BiliLikedPage(emptyList(), false)
        val list = data["list"] as? JsonArray ?: return BiliLikedPage(emptyList(), false)
        val videos = list.mapNotNull { element ->
            val node = element as? JsonObject ?: return@mapNotNull null
            val bvid = node.string("bvid")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            // 已失效/私有的稿件 title 为空，带出去点开是黑屏
            val title = node.string("title").orEmpty()
            if (title.isBlank()) return@mapNotNull null
            BiliVideo(
                bvid = bvid,
                aid = node.long("aid"),
                title = title,
                cover = node.string("pic").normalizeImageUrl(),
                owner = (node["owner"] as? JsonObject)?.string("name").orEmpty(),
                durationSec = parseDuration(node.string("duration")),
                views = (node["stat"] as? JsonObject)?.long("view"),
                category = node.string("tname"),
                pubYear = node.long("pubdate")?.let { epochToYear(it) },
                pubDate = node.long("pubdate")?.let { isoDate(it) },
                cid = node.long("cid"),
            )
        }
        // has_more 缺失时不猜「到底了」：这一页给满了就认为还有下一页
        val hasMore = data.boolean("has_more") ?: (videos.size >= ps)
        log.w { "likes page=$page mid=$mid items=${videos.size} hasMore=$hasMore" }
        return BiliLikedPage(videos, hasMore)
    }

    /**
     * 收藏夹目录。`list-all` 一次给全，不用分页。
     *
     * 走 v3：每个账号都有一个自动创建的「默认收藏夹」，v3 的 list-all 一定把它带回来；
     * 旧的 v2 端点在真机上对一个真实账号返回了空 list（界面上就变成"一个收藏夹都没有"），
     * 那是假的。v3 拿不到再退回 v2，两条都空才算真的没有。
     */
    suspend fun favFolders(): List<BiliFolder> {
        requireSession("收藏夹")
        val mid = me()?.mid ?: throw ProviderError.AuthRequired("登录已过期，请重新扫码")
        val v3 = fetchFolders("$API/x/v3/fav/folder/created/list-all?up_mid=$mid&type=0&rid=0")
        if (v3 != null) return v3
        val v2 = fetchFolders("$API/x/v2/fav/folder/created/list-all?up_mid=$mid")
        return v2.orEmpty()
    }

    /** 拉一次收藏夹目录：`null` 表示这个端点没给成（换下一个端点试），空列表表示端点成功但真的没有。 */
    private suspend fun fetchFolders(url: String): List<BiliFolder>? {
        val body = runCatching { http.getText(url, headers()) }.getOrNull() ?: return null
        val root = runCatching { root(body) }.getOrNull() ?: return null
        when (val code = root.int("code")) {
            0 -> Unit
            -101 -> throw ProviderError.AuthRequired("登录已过期，请重新扫码")
            else -> {
                log.w { "folders $url -> code=$code" }
                return null
            }
        }
        val data = root["data"] as? JsonObject ?: return null
        val list = data["list"] as? JsonArray ?: return emptyList()
        val folders = list.mapNotNull { element ->
            val node = element as? JsonObject ?: return@mapNotNull null
            val id = node.long("id") ?: return@mapNotNull null
            BiliFolder(
                id = id,
                title = node.string("title").orEmpty().ifBlank { "收藏夹 $id" },
                count = node.int("media_count") ?: 0,
            )
        }
        log.w { "folders count=${folders.size} ${folders.map { it.title }}" }
        return folders
    }

    /** 默认收藏夹 id：v3 list-all 第一个通常就是，再按标题兜一次；拿到后缓存，收藏是低频写操作。 */
    @Volatile
    private var defaultFolderId: Long? = null

    /**
     * 收藏 / 取消收藏到「默认收藏夹」（`x/v3/fav/resource/deal`，2026-12-30 真机 Cookie 实测
     * add/del 均 code=0、`favoured` 状态正确翻转）。
     *
     * 与点赞同一套写接口纪律：csrf=bili_jct、Origin/Referer 指到视频页、
     * -111/-352 补 csrf 后重试一次。只写默认夹：我们只往这里加，取消也只从这里移，
     * 绝不碰用户在其他收藏夹里的收藏。false 表示没写成（未登录 / csrf / 上游错误），
     * 本地收藏不受影响。
     */
    suspend fun favorite(aid: Long, added: Boolean): Boolean {
        if (!hasSession) return false
        val folderId = defaultFolderId ?: resolveDefaultFolderId() ?: return false
        var code = -1
        repeat(2) { attempt ->
            val csrf = ensureCsrf(force = attempt > 0) ?: run {
                log.w { "fav 中止：没有 csrf（登录态可能已失效）" }
                return false
            }
            val form = buildString {
                append("rid=$aid&type=2&csrf=$csrf")
                if (added) {
                    append("&add_media_ids=$folderId&del_media_ids=")
                } else {
                    append("&add_media_ids=&del_media_ids=$folderId")
                }
            }
            val body = http.postForm(
                "$API/x/v3/fav/resource/deal",
                body = form,
                headers = headers() + mapOf(
                    "Origin" to "https://www.bilibili.com",
                    "Referer" to "https://www.bilibili.com/video/av$aid",
                ),
                timeoutMs = 10_000,
            )
            code = root(body).int("code") ?: -1
            log.w { "fav aid=$aid folder=$folderId added=$added attempt=$attempt code=$code" }
            if (code == 0) return true
            // -111 csrf 失效、-352 风控：补配套 csrf / 换指纹后重试一次，其余错误不硬试。
            if (code != -111 && code != -352) return false
        }
        return false
    }

    private suspend fun resolveDefaultFolderId(): Long? {
        val folders = runCatching { favFolders() }.getOrDefault(emptyList())
        val id = folders.firstOrNull { it.title == "默认收藏夹" }?.id
            ?: folders.firstOrNull()?.id
        if (id != null) defaultFolderId = id
        return id
    }

    /**
     * 收藏夹内容。
     *
     * 和搜索/热门不是同一套字段：封面叫 `cover` 不叫 `pic`，UP 主在 `upper.name`，
     * 播放量在 `cnt_info.play`，时长是秒数。硬套 [parseVideoList] 会全空，所以单解析。
     */
    suspend fun favItems(mediaId: String, page: Int = 1, ps: Int = 20): List<BiliVideo> {
        requireSession("收藏夹")
        val body = http.getText(
            "$API/x/v3/fav/resource/list?media_id=$mediaId&pn=$page&ps=$ps&platform=web&mtype=0",
            headers(),
        )
        val root = root(body)
        when (root.int("code")) {
            0 -> Unit
            -101 -> throw ProviderError.AuthRequired("登录已过期，请重新扫码")
            else -> throw ProviderError.UpstreamChanged("收藏夹内容返回 ${root.int("code")}")
        }
        val data = root["data"] as? JsonObject ?: return emptyList()
        val medias = data["medias"] as? JsonArray ?: return emptyList()
        return medias.mapNotNull { element ->
            val node = element as? JsonObject ?: return@mapNotNull null
            val bvid = node.string("bvid")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val title = node.string("title").orEmpty()
            // 失效稿件（已删除/私有）title 为空，带出去点开也是黑屏
            if (title.isBlank()) return@mapNotNull null
            BiliVideo(
                bvid = bvid,
                aid = node.long("id"),
                title = title,
                cover = node.string("cover").normalizeImageUrl(),
                owner = (node["upper"] as? JsonObject)?.string("name").orEmpty(),
                durationSec = node.int("duration") ?: 0,
                views = (node["cnt_info"] as? JsonObject)?.long("play"),
                category = null,
                pubYear = node.long("pubtime")?.let { epochToYear(it) },
                pubDate = node.long("pubtime")?.let { isoDate(it) },
                cid = null,
                parts = (node.int("page") ?: node.int("videos"))?.takeIf { it > 1 },
            )
        }
    }

    /** 未登录就别发请求：B 站对匿名访问这两个端点会打 `-101`，白花一次往返。 */
    private fun requireSession(what: String) {
        if (!hasSession) throw ProviderError.AuthRequired("$what 需要登录 B 站账号")
    }

    /**
     * 分段弹幕：每段 6 分钟，是唯一在用的弹幕通道。
     *
     * 老的整段 XML 接口 `list.so` 已经不带 `Content-Encoding: gzip`，而是 **deflate**；
     * OkHttp 只对 gzip 透明解压，所以短于 6 分钟的片子走那条路拿到的永远是压缩字节、
     * 解析必然失败——表现就是"弹幕一片空白"。分段接口是 protobuf、不压缩，稳定得多。
     *
     * 每段独立失败：上游偶发 5xx 时宁可少一段弹幕，也不能让整个播放页拿不到弹幕。
     * 分段数按视频时长算，上限 [MAX_SEGMENTS]——两小时以上的片子再往后拉收益极低，
     * 而并发请求过多会直接吃 412。
     */
    suspend fun danmakuSliced(cid: Long, durationSec: Int): List<DanmakuComment> {
        val segments = ((durationSec.coerceAtLeast(1) + SEGMENT_SECONDS - 1) / SEGMENT_SECONDS)
            .coerceIn(1, MAX_SEGMENTS)
        val merged = coroutineScope {
            (1..segments).chunked(SEGMENT_CONCURRENCY).flatMap { batch ->
                batch.map { index ->
                    async {
                        runCatching { segment(cid, index) }
                            .onFailure { log.w { "dm seg $index 失败: ${it::class.simpleName} ${it.message}" } }
                            .getOrDefault(emptyList())
                    }
                }.awaitAll()
            }
        }.flatten()
        return merged.distinctBy { it.progressMs to it.text }.sortedBy { it.progressMs }
    }

    private suspend fun segment(cid: Long, index: Int): List<DanmakuComment> {
        val bytes = http.getBytes(
            "$API/x/v2/dm/web/seg.so?type=1&oid=$cid&segment_index=$index",
            headers = headers() + mapOf("Referer" to "https://www.bilibili.com"),
            timeoutMs = 12_000,
        )
        return DmSegParser.parse(bytes)
    }

    /**
     * 评论。`mode=3` 热度、`mode=2` 最新（实测同一个 aid 上 mode=3 回点赞最高的一批、
     * mode=2 回 `ctime` 倒序的刚发的几条，参数有效）。
     *
     * 老端点 `/x/v2/reply` 现在恒定只回 3 条（其余字段还在、内容没了），统一走
     * `/x/v2/reply/main`：首页 `next=0`，之后把上一次 `cursor.next` 原样回传。
     * 游标不透明：热门多为 2、3、4 的小整数，最新是递减的大整数，不能自增或转 Int。
     * 注意 `is_end` 在游客/风控会话里不可信（可能 `is_end=true` 却仍给有效 next），
     * 是否收口由 [BiliCommentParser] 按 next 是否为正、ViewModel 按是否整页重复共同决定。
     * 缺 `buvid3` cookie 时这个端点在云端 IP 上会 `-352`，登录态/本地 IP 正常。
     */
    suspend fun comments(aid: Long, cursor: String?, sort: CommentSort): BiliCommentPage {
        val mode = if (sort == CommentSort.Newest) 2 else 3
        val next = cursor?.takeIf { it.isNotBlank() } ?: "0"
        val body = http.getText(
            "$API/x/v2/reply/main?type=1&oid=$aid&mode=$mode&ps=20&next=$next",
            headers = headers() + mapOf("Referer" to "https://www.bilibili.com/video/av$aid"),
            timeoutMs = 10_000,
        )
        return BiliCommentParser.parse(body)
    }

    /**
     * 直播首页分区。
     *
     * 只走 `index/getList`：它是免 cookie 可用的少数直播端点之一，返回的就是已经在直播的房间。
     * `second/getList`（同名但更细）与 `getInfoByRoom` 对家用 IP 极其敏感，动辄 -352，
     * 因此房间标题/主播名/封面全部取自这里并按 roomId 缓存，进详情页不再二次请求。
     */
    /**
     * 直播列表。第 1 页与后续页走不同接口：
     * 首页 `index/getList` 是策划好的推荐位（结构好、有分区感，但不分页）；
     * `second/getList` 才是能真正翻页的全量列表。所以第一页用推荐位保住"首页好看"，
     * 往下翻用分页接口保证"越翻越多"，两边都不将就。
     */
    suspend fun liveRooms(limit: Int = 12, page: Int = 1): List<BiliLiveRoom> {
        val p = page.coerceAtLeast(1)
        if (p == 1) {
            val body = runCatching {
                http.getText(
                    "$LIVE_API/xlive/web-interface/v1/index/getList?platform=web",
                    liveHeaders(),
                    timeoutMs = 10_000,
                )
            }.getOrNull()
            val featured = body?.let { BiliLiveParser.parseRooms(it) }.orEmpty()
            if (featured.isNotEmpty()) return featured.take(limit)
        }
        // 第 2 页起走推荐位翻页接口：无签名可用，真机能拿到新房间。
        val body = http.getText(
            "$LIVE_API/room/v1/room/get_user_recommend?page=$p&page_size=$limit",
            liveHeaders(),
            timeoutMs = 10_000,
        )
        return BiliLiveParser.parseRecommendRooms(body).first.take(limit)
    }

    /**
     * 直播取流。未开播返回 [BiliLiveResult.Offline]，而不是抛错。
     */
    suspend fun liveStream(roomId: Long): BiliLiveResult {
        val body = http.getText(
            "$LIVE_API/xlive/web-room/v2/index/getRoomPlayInfo?room_id=$roomId" +
                "&protocol=0,1&format=0,1,2&codec=0,1&qn=10000&platform=web&ptype=8",
            liveHeaders(),
            timeoutMs = 10_000,
        )
        val stream = BiliLiveParser.parseStream(body) ?: return BiliLiveResult.Offline
        return BiliLiveResult.OnAir(stream)
    }

    private suspend fun liveHeaders(): Map<String, String> =
        headers() + mapOf("Referer" to "https://live.bilibili.com/")

    /**
     * 相关推荐。
     *
     * 免登录可用（`code 0`，实测一次给 40 条），是电视端"一直看下去"最重要的一个入口——
     * 云视听把相关推荐藏在侧边，按遥控器要找半天，这里直接铺在详情页下面。
     * 注意响应是**数组**而不是 `data.list`，别用列表解析器套。
     */
    suspend fun related(bvid: String, limit: Int = 12): List<BiliVideo> {
        val body = http.getText(
            "$API/x/web-interface/archive/related?bvid=$bvid",
            headers(),
            timeoutMs = 10_000,
        )
        val root = root(body)
        val code = root.int("code") ?: -1
        // 相关推荐失败不值得报错：上层按"没有推荐"处理即可
        if (code != 0) return emptyList()
        val array = root["data"] as? JsonArray ?: return emptyList()
        return array.mapNotNull { element ->
            val node = element as? JsonObject ?: return@mapNotNull null
            val itemBvid = node.string("bvid")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            BiliVideo(
                bvid = itemBvid,
                title = node.string("title").orEmpty(),
                cover = node.string("pic").normalizeImageUrl(),
                owner = (node["owner"] as? JsonObject)?.string("name").orEmpty(),
                durationSec = node.int("duration") ?: 0,
                views = (node["stat"] as? JsonObject)?.long("view"),
                category = node.string("tname"),
                pubYear = node.long("pubdate")?.let { epochToYear(it) },
                pubDate = node.long("pubdate")?.let { isoDate(it) },
                cid = node.long("cid"),
                progressSec = node.int("progress"),
                parts = node.int("videos")?.takeIf { it > 1 },
            )
        }.filter { it.bvid != bvid }.take(limit)
    }

    /**
     * 字幕轨列表。AI 字幕要登录才有内容，未登录时 B 站返回空数组——这是正常结果，不是错误。
     * `subtitle_url` 是 `//` 开头的协议相对地址，必须补 https。
     */
    suspend fun subtitles(bvid: String, cid: Long): List<dev.waylon.weft.core.model.SubtitleDocument> {
        val body = http.getText(
            "$API/x/player/v2?bvid=$bvid&cid=$cid",
            headers = headers() + mapOf("Referer" to "https://www.bilibili.com"),
            timeoutMs = 10_000,
        )
        val data = root(body)["data"] as? JsonObject ?: return emptyList()
        val subtitle = data["subtitle"] as? JsonObject ?: return emptyList()
        val tracks = subtitle["subtitles"] as? JsonArray ?: return emptyList()
        val documents = mutableListOf<dev.waylon.weft.core.model.SubtitleDocument>()
        for (element in tracks) {
            val node = element as? JsonObject ?: continue
            val url = node["subtitle_url"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: continue
            val language = node["lan"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: "und"
            val label = node["lan_doc"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: language
            val raw = runCatching {
                http.getText(
                    if (url.startsWith("//")) "https:$url" else url,
                    timeoutMs = 10_000,
                )
            }.getOrNull() ?: continue
            val cues = BiliSubtitleParser.parse(raw)
            if (cues.isEmpty()) continue
            documents += dev.waylon.weft.core.model.SubtitleDocument(language, label, cues)
        }
        return documents.take(5)
    }

    /**
     * 单条视频的完整信息。
     *
     * 首页/搜索/相关推荐都会顺手把结果塞进 `meta` 缓存，但"从外部直达""历史跳转"
     * 这类入口没有前置列表，缓存必然落空——那时封面、UP 主、播放量全空，
     * 详情页只剩一个标题。这里补一次 view 请求把信息层填满。
     */
    suspend fun view(bvid: String): BiliVideo? {
        val body = getTextNoRisk("$API/x/web-interface/view?bvid=$bvid", headers())
        val root = root(body)
        val code = root.int("code") ?: -1
        // 明确的「不存在 / 已下架」抛语义错误，不能和「暂时没数据」一起吞成 null：
        // 否则详情层只能渲染一个只有 bvid 的空壳，用户点播放才知道失效。
        if (code == -404 || code == -2) throw ProviderError.NotFound("视频不存在或已下架")
        // 其它非 0（-412 风控 / -101 未登录 / -403 地区或权限等）必须抛语义错误，
        // 不能吞成 null：否则详情层会把限流、登录、地区问题统一误报成「已下架」。
        if (code != 0) throw codeError(code, root.string("message").orEmpty())
        val data = root["data"] as? JsonObject ?: return null
        val stat = data["stat"] as? JsonObject
        val ownerNode = data["owner"] as? JsonObject
        val ugcSeason = data["ugc_season"] as? JsonObject
        val pubdate = data.long("pubdate")
        return BiliVideo(
            bvid = bvid,
            aid = data.long("aid"),
            title = data.string("title").orEmpty(),
            cover = data.string("pic").normalizeImageUrl(),
            owner = ownerNode?.string("name").orEmpty(),
            durationSec = data.long("duration")?.toInt() ?: 0,
            views = stat?.long("view"),
            category = data.string("tname"),
            pubYear = pubdate?.let { epochToYear(it) },
            cid = data.long("cid"),
            desc = data.string("desc").orEmpty(),
            danmaku = stat?.long("danmaku"),
            likes = stat?.long("like"),
            pubDate = pubdate?.let { isoDate(it) },
            parts = data.int("videos")?.takeIf { it > 1 },
            ownerMid = ownerNode?.long("mid"),
            seasonId = ugcSeason?.long("id"),
            seasonTitle = ugcSeason?.string("title")?.takeIf { it.isNotBlank() },
            seasonTotal = ugcSeason?.int("ep_count"),
            coverAspect = (data["dimension"] as? JsonObject)?.let { dim ->
                val rotate = dim.int("rotate") ?: 0
                val w = dim.int(if (rotate == 1) "height" else "width") ?: 0
                val h = dim.int(if (rotate == 1) "width" else "height") ?: 0
                if (w > 0 && h > 0) w.toFloat() / h else null
            },
        )
    }

    /** 合集归档一页：[videos] 为当前页视频，[total] 是 `data.page.total` 总数（缺失为 null）。 */
    internal data class BiliSeasonPage(
        val videos: List<BiliVideo>,
        val total: Int?,
    )

    /**
     * UGC 合集归档分页：`x/polymer/web-space/seasons_archives_list`。
     *
     * 2027-01-02 家用宽带匿名实测 `code=0`、按 `page_num` 真分页（`page_size=5` 时
     * 第 1/2 页 bvid 零重叠，`data.page.total=14`）。数组在 `data.archives`，节点与普通
     * 视频同构，复用 [videoFrom]；业务码非 0 走 [codeError]（-412 风控 / -101 未登录等），
     * 不吞成空页冒充到底。
     */
    suspend fun seasonArchives(
        mid: Long,
        seasonId: Long,
        page: Int,
        pageSize: Int = 20,
    ): BiliSeasonPage {
        val url = "$API/x/polymer/web-space/seasons_archives_list?" +
            "mid=$mid&season_id=$seasonId&page_num=$page&page_size=$pageSize&sort_reverse=false"
        val body = getTextNoRisk(url, headers())
        val root = root(body)
        val code = root.int("code") ?: -1
        if (code != 0) throw codeError(code, root.string("message").orEmpty())
        val data = root["data"] as? JsonObject ?: return BiliSeasonPage(emptyList(), null)
        val archives = data["archives"] as? JsonArray
        val videos = archives
            ?.mapNotNull { element -> (element as? JsonObject)?.let { videoFrom(it) } }
            .orEmpty()
        val total = (data["page"] as? JsonObject)?.int("total")
        return BiliSeasonPage(videos, total)
    }

    /**
     * 作者合集/系列聚合的一条摘要。
     *
     * [kind] 为 `season`（UGC 合集）或 `series`（视频系列）；[routeId] 是可直接回传
     * [seasonArchives] / [seriesArchives] 的源内 id（season 为 `<mid>_<seasonId>`，
     * series 为 `series_<mid>_<seriesId>`）。
     */
    internal data class BiliAuthorCollection(
        val kind: String,
        val routeId: String,
        val title: String,
        val cover: String?,
        val total: Int?,
    )

    internal data class BiliAuthorCollectionPage(
        val items: List<BiliAuthorCollection>,
        val total: Int?,
    )

    /**
     * 某 UP 主的合集 + 系列混合分页：`x/polymer/web-space/seasons_series_list`（wbi 签名）。
     *
     * 2027-01-02 家用宽带匿名实测 `code=0`：服务端把「先全部合集、后全部系列」放进同一个
     * `items_lists.page` 真分页（样本 mid=335692980 total=13，ps=10 时第 1 页 10 个合集、
     * 第 2 页 3 个系列）。`ps=50` 回 -400、`ps=20` 偶发 -504（每项预载 archives，payload 大），
     * 故调用方固定小页长 10。合集干净标题在 `meta.title`（`meta.name` 带「合集·」前缀），
     * 系列只有 `meta.name`（无前缀）。
     */
    suspend fun seasonsSeriesList(
        mid: Long,
        page: Int,
        pageSize: Int = 10,
    ): BiliAuthorCollectionPage {
        val query = Wbi.sign(
            params = mapOf(
                "mid" to mid.toString(),
                "page_num" to page.toString(),
                "page_size" to pageSize.toString(),
            ),
            mixinKey = key(),
            timestampSec = nowSec(),
        )
        val body = getTextNoRisk("$API/x/polymer/web-space/seasons_series_list?$query", headers())
        val root = root(body)
        val code = root.int("code") ?: -1
        if (code != 0) throw codeError(code, root.string("message").orEmpty())
        val data = root["data"] as? JsonObject ?: return BiliAuthorCollectionPage(emptyList(), null)
        val lists = data["items_lists"] as? JsonObject
            ?: return BiliAuthorCollectionPage(emptyList(), null)
        val total = (lists["page"] as? JsonObject)?.int("total")

        fun parseList(key: String, kind: String): List<BiliAuthorCollection> {
            val array = lists[key] as? JsonArray ?: return emptyList()
            return array.mapNotNull { element ->
                val meta = (element as? JsonObject)?.get("meta") as? JsonObject ?: return@mapNotNull null
                val id = when (kind) {
                    "season" -> meta.long("season_id")
                    else -> meta.long("series_id")
                } ?: return@mapNotNull null
                val title = when (kind) {
                    "season" -> meta.string("title")?.takeIf { it.isNotBlank() }
                        ?: meta.string("name")?.removePrefix("合集·")?.takeIf { it.isNotBlank() }
                    else -> meta.string("name")?.takeIf { it.isNotBlank() }
                } ?: return@mapNotNull null
                val routeId = if (kind == "season") "${mid}_$id" else "series_${mid}_$id"
                BiliAuthorCollection(
                    kind = kind,
                    routeId = routeId,
                    title = title,
                    cover = meta.string("cover")?.normalizeImageUrl(),
                    total = meta.int("total"),
                )
            }
        }

        // 顺序照上游：合集在前、系列在后；同页内不重排。
        return BiliAuthorCollectionPage(
            items = parseList("seasons_list", "season") + parseList("series_list", "series"),
            total = total,
        )
    }

    /**
     * 视频系列分集分页：`x/series/archives`（裸 GET，免签名）。
     *
     * 2027-01-02 匿名实测 `code=0`，`pn/ps` 真分页，`data.page={num,size,total}`。
     * 与 UGC 合集不同，这里的 archives 是**精简结构**：有 bvid/title/pic/整数秒 duration/
     * stat.view/upMid，但没有 owner.name、弹幕、点赞；[videoFrom] 对缺字段一律给默认值，
     * 集内卡片不显示作者，可直接复用。
     */
    suspend fun seriesArchives(
        mid: Long,
        seriesId: Long,
        page: Int,
        pageSize: Int = 20,
    ): BiliSeasonPage {
        val url = "$API/x/series/archives?mid=$mid&series_id=$seriesId&pn=$page&ps=$pageSize"
        val body = getTextNoRisk(url, headers())
        val root = root(body)
        val code = root.int("code") ?: -1
        if (code != 0) throw codeError(code, root.string("message").orEmpty())
        val data = root["data"] as? JsonObject ?: return BiliSeasonPage(emptyList(), null)
        val archives = data["archives"] as? JsonArray
        val videos = archives
            ?.mapNotNull { element -> (element as? JsonObject)?.let { videoFrom(it) } }
            .orEmpty()
        val total = (data["page"] as? JsonObject)?.int("total")
        return BiliSeasonPage(videos, total)
    }

    suspend fun pages(bvid: String): List<BiliPage> {
        val body = http.getText("$API/x/player/pagelist?bvid=$bvid", headers())
        val root = root(body)
        val code = root.int("code") ?: -1
        if (code == -404 || code == -2) throw ProviderError.NotFound("视频不存在或已下架")
        if (code != 0) throw codeError(code, root.string("message").orEmpty())
        // code=0 但 data 不是数组：当作「没有分 P」降级为单集，不臆测成下架（下架由 -404/-2 明确表达）。
        val array = root["data"] as? JsonArray ?: return emptyList()
        return array.mapIndexedNotNull { index, element ->
            val node = element as? JsonObject ?: return@mapIndexedNotNull null
            val cid = node.long("cid") ?: return@mapIndexedNotNull null
            BiliPage(
                cid = cid,
                title = node.string("part").orEmpty().ifBlank { "P${index + 1}" },
                durationSec = node.int("duration") ?: 0,
                index = index + 1,
            )
        }
    }

    /** 取流：按"能播就行"的阶梯试，别因为一次空 durl 就让用户看到"内容不存在"。 */
    suspend fun stream(bvid: String, cid: Long): BiliStream {
        // 同一个 cid，接口可能这次给 durl、下次只给 dash；qn 80/32 与 html5 通道是四张能出流的牌。
        // 以前只打 qn=80、失败再打一次 qn=32，两把都不给 durl 就抛 NotFound——那是把"换条路就能播"
        // 说成了"这个视频没了"。
        val ladder = listOf(
            StreamTry(qn = 80),
            StreamTry(qn = 32),
            StreamTry(qn = 80, extra = HTML5_CHANNEL),
            StreamTry(qn = 32, extra = HTML5_CHANNEL),
        )
        val found = mutableListOf<Pair<Int, PlaybackCandidate>>()
        var durationMs = 0L
        var firstError: Throwable? = null

        for (attempt in ladder) {
            val data = try {
                playurl(bvid, cid, attempt.qn, attempt.extra)
            } catch (e: Throwable) {
                if (firstError == null) firstError = e
                continue
            }
            durationMs = maxOf(durationMs, data.long("timelength") ?: 0L)
            val durl = data["durl"] as? JsonArray ?: continue
            if (durl.isEmpty()) continue
            val quality = data.int("quality") ?: 0
            val candidate = runCatching { toCandidate(durl, quality) }.getOrNull() ?: continue
            found += quality to candidate
            // 拿到 1080P 就够；否则最多留两档（高档 + 一条降级），别把阶梯全塞进播放器。
            if (quality >= 80 || found.size >= 2) break
        }

        if (found.isEmpty()) {
            // 阶梯全空：优先报上游的真实原因（-404 / -2 / 付费），说不清才退成"没有可播放地址"。
            throw firstError ?: ProviderError.NotFound("该视频没有可播放地址")
        }
        return BiliStream(candidates = found.map { it.second }, durationMs = durationMs)
    }

    private data class StreamTry(val qn: Int, val extra: String = "")

    private suspend fun playurl(bvid: String, cid: Long, qn: Int, extra: String = ""): JsonObject {
        val url = "$API/x/player/playurl?bvid=$bvid&cid=$cid&qn=$qn&fnval=1&fourk=1$extra"
        val body = http.getText(url, headers())
        val root = root(body)
        val code = root.int("code") ?: -1
        if (code != 0) {
            val message = root.string("message").orEmpty()
            throw when (code) {
                -403 -> ProviderError.RegionBlocked("该视频仅限特定地区播放")
                -404, -2 -> ProviderError.NotFound("视频不存在或已下架")
                -10403 -> ProviderError.RegionBlocked("该视频在当前地区不可用")
                // 付费/大会员/番剧版权：这三种不是"坏了"，是"没权限"，得分开说。
                87007, 87008, 6001, 71000 -> ProviderError.AuthRequired("该视频需要大会员或付费后才能播放")
                -412, -509 -> ProviderError.RateLimited(message = "请求太频繁")
                else -> ProviderError.UpstreamChanged("playurl 返回 $code $message")
            }
        }
        return root["data"] as? JsonObject ?: throw ProviderError.UpstreamChanged("playurl 缺少 data")
    }

    private fun toCandidate(durl: JsonArray, quality: Int): PlaybackCandidate {
        val parts = durl.mapNotNull { element ->
            (element as? JsonObject)?.string("url")?.takeIf { it.isNotBlank() }
        }
        if (parts.isEmpty()) throw ProviderError.NotFound("取流地址为空")
        val height = when (quality) {
            120, 116, 112 -> 2160
            80 -> 1080
            74 -> 720
            64 -> 720
            32 -> 480
            16 -> 360
            else -> 0
        }
        return PlaybackCandidate(
            url = parts.first(),
            container = Container.PROGRESSIVE,
            videoCodec = "avc1",
            height = height.takeIf { it > 0 },
            headers = STREAM_HEADERS,
            segments = if (parts.size > 1) parts else emptyList(),
        )
    }

    /** 懒加载指纹 cookie；拿不到就退回无 cookie 请求，不阻塞首页。登录态叠加在最外层。 */
    private suspend fun headers(): Map<String, String> {
        val extra = session
        val cached = cookie
        if (cached != null && nowMs() - cookieAt < COOKIE_TTL_MS) return withCookies(cached, extra)
        val value = runCatching {
            val body = http.getText("$API/x/frontend/finger/spi", HEADERS)
            val data = root(body)["data"] as? JsonObject ?: return@runCatching null
            val b3 = data.string("b_3")
            val b4 = data.string("b_4")
            if (b3.isNullOrBlank()) null else "buvid3=$b3" + (if (b4.isNullOrBlank()) "" else "; buvid4=$b4")
        }.getOrNull()
        if (value == null) return withCookies(null, extra)
        cookie = value
        cookieAt = nowMs()
        return withCookies(value, extra)
    }

    /**
     * 风控兜底：命中 `-352` 时脱掉 Referer 重试一次。
     *
     * `-352` 是"请求被判为未签名网页"的通用码，跟指纹 cookie 无关，跟 Referer 强相关。
     * 正常走 [HEADERS] 的 Referer 已经能过；这里保留一次重试，是为了在 B 站改策略时
     * 不至于整页空掉——多一次请求，换来四个分区不会同时消失。
     */
    private suspend fun getTextNoRisk(
        url: String,
        headers: Map<String, String>,
        timeoutMs: Long = 9_000,
    ): String {
        val first = http.getText(url, headers, timeoutMs)
        val risky = RISK_BLOCKED.containsMatchIn(first) || softBlockedBody(first)
        if (!risky) return first
        return http.getText(url, headers - "Referer", timeoutMs)
    }

    private fun withCookies(fingerprint: String?, session: String?): Map<String, String> {
        val merged = listOfNotNull(
            fingerprint?.takeIf { it.isNotBlank() },
            session?.takeIf { it.isNotBlank() },
        ).joinToString("; ")
        return if (merged.isBlank()) {
            HEADERS + BOOK_COOKIE_FALLBACK
        } else {
            HEADERS + BOOK_COOKIE_FALLBACK + ("Cookie" to merged)
        }
    }

    private suspend fun key(): String {
        val cached = mixinKey
        if (cached != null && nowMs() - mixinKeyAt < KEY_TTL_MS) return cached
        val body = http.getText("$API/x/web-interface/nav", headers())
        val wbi = root(body)["data"]?.jsonObject?.get("wbi_img") as? JsonObject
            ?: throw ProviderError.UpstreamChanged("nav 缺少 wbi_img")
        val img = wbi.string("img_url").orEmpty()
        val sub = wbi.string("sub_url").orEmpty()
        val mixin = Wbi.mixinKey(Wbi.rawKey(img, sub))
        mixinKey = mixin
        mixinKeyAt = nowMs()
        return mixin
    }

    /**
     * `refresh_token` → cookie。
     *
     * 新接口在成功时只给 refresh_token 的场景，用官方 oauth2 refresh 换回 cookie_info.cookies。
     * 走的是 B 站自己的授权端点，不解密、不伪造。
     */
    private suspend fun refreshTokenCookie(refreshToken: String): String? {
        if (refreshToken.isBlank()) return null
        return runCatching {
            val body = http.postForm(
                "$PASSPORT/api/v2/oauth2/refresh_token",
                body = "client_id=$WEB_CLIENT_ID&grant_type=refresh_token&refresh_token=" +
                    Wbi.encode(refreshToken),
                headers = passportHeaders(frozen = true),
            )
            val root = root(body)
            if ((root.int("code") ?: -1) != 0) {
                log.w { "refresh_token 换取失败 code=${root.int("code")} ${root.string("message")}" }
                return@runCatching null
            }
            val cookies = (root["data"] as? JsonObject)
                ?.get("cookie_info")?.jsonObject
                ?.get("cookies") as? JsonArray
                ?: return@runCatching null
            val pairs = cookies.mapNotNull { element ->
                val node = element as? JsonObject ?: return@mapNotNull null
                val name = node.string("name") ?: return@mapNotNull null
                val value = node.string("value") ?: return@mapNotNull null
                name to value
            }
            log.w { "refresh_token 换到 cookie 条数=${pairs.size}" }
            BiliLoginCookie.fromCookieList(pairs)
        }.getOrNull()
    }

    private fun root(body: String): JsonObject = runCatching {
        Json.parseToJsonElement(body).jsonObject
    }.getOrElse {
        // 风控拦下来时不是 JSON，而是一张 412 的 HTML 页面。
        // 当成"上游变了"会把原因说错：用户看到的是"这个功能坏了"，
        // 实际是"过几分钟再试就好"。
        if (RISK_PAGE.containsMatchIn(body)) {
            throw ProviderError.RateLimited(message = "B 站风控拦了这次请求（412）")
        }
        throw ProviderError.UpstreamChanged("响应不是 JSON: ${body.take(120)}")
    }


    /**
     * @param keep 逐条准入判断。首页推荐流里混着直播/番剧/课程，它们不能当普通视频播，
     *   所以由调用方按 `goto` 过滤，而不是把"不是 av"的条目一路带到播放器再失败。
     */
    /**
     * 业务码 → 异常。B 站每个 JSON 都带 `{code, message}`，映射只写这一处，
     * 免得新端点各自判一次 -412 / -101。
     */
    private fun codeError(code: Int, message: String): ProviderError = when (code) {
        -412 -> ProviderError.RateLimited(message = "风控拦截 $message")
        -101 -> ProviderError.AuthRequired("需要登录")
        // 与取流 playurl 的 -403 口径一致：地区版权 / 权限受限，不是「视频不存在」。
        -403 -> ProviderError.RegionBlocked("访问受限（地区或权限）$message")
        // -400 / -5xx 等模糊业务码不再细分「下架 / 风控 / 不存在」（边缘 case，分类不可靠）：
        // 统一按「暂时访问不到」上 UI，并把 B 站原始短报错与错误码放进显式 userMessage 便于排查。
        // 这里只拼业务 code/message（不含 URL / token）；日志 message 仍单独保留，不会被当成 URL 透传。
        else -> ProviderError.UpstreamChanged(
            "接口返回 $code $message",
            userMessage = "暂时访问不到：$message（错误码 $code）",
        )
    }

    private fun parseVideoList(
        body: String,
        path: String,
        /**
         * 搜索路径专用：上游 code=0 却整体缺少 data / result 数组时，是否按「软风控 / 接口降级」
         * 抛可重试的 [ProviderError.RateLimited]。
         *
         * 其它列表端点（收藏夹 / 历史等）本来就可能在空态返回缺字段的 data，必须保持「空列表」语义，
         * 因此默认 false；只有搜索的「无结果」契约是 `data.result = []`，缺字段不等于真空。
         *
         * 放在 [keep] 之前：[keep] 是带默认值的尾随 lambda 参数，位置必须留在最后，
         * 否则 `parseVideoList(body, path) { node -> ... }` 会把 lambda 错绑到本参数。
         */
        strictMissing: Boolean = false,
        keep: (JsonObject) -> Boolean = { true },
    ): List<BiliVideo> {
        val root = root(body)
        val code = root.int("code") ?: -1
        if (code != 0) throw codeError(code, root.string("message").orEmpty())
        val data = root["data"] as? JsonObject
        if (data == null) {
            if (strictMissing) {
                throw ProviderError.RateLimited(message = "搜索响应缺少 data（疑似软风控或接口降级）")
            }
            return emptyList()
        }
        val list = when {
            path.endsWith("list") -> data["list"] as? JsonArray
            path.endsWith("item") -> data["item"] as? JsonArray
            else -> data["result"] as? JsonArray
        }
        if (list == null) {
            // 软风控：code 是 0，但 data 里只有一张 v_voucher 校验凭证、没有结果。
            // 以前这里当成"这组词真的没搜到"，用户看到的是"这几个词太偏了"——
            // 其实是被拦了，过几分钟再来就有。两种说法差很多，所以在这里分开。
            if (data.string("v_voucher") != null) {
                throw ProviderError.RateLimited(message = "B 站只回了校验凭证、没给搜索结果")
            }
            if (strictMissing) {
                // 搜索路径：连 result 数组都没有（且无 v_voucher）也多为软风控 / 接口降级，
                // 不能当成「这组词真的没结果」，交给 search() 退避重试，最终给可重试错误态。
                throw ProviderError.RateLimited(message = "搜索响应缺少 result 数组（疑似软风控或接口降级）")
            }
            return emptyList()
        }
        return list.mapNotNull { element -> (element as? JsonObject)?.let { videoFrom(it, keep) } }
    }

    /**
     * 搜索响应解析：除视频列表外读出 `data.numPages`（服务端总页数）。
     *
     * 「末页空体」和「软风控」必须分开：
     * - 首页（[page] = 1）`code=0` 却缺 `data` / `result`、且无 `v_voucher`：多为软风控或接口降级，
     *   抛 [ProviderError.RateLimited] 走退避重试，不能说成「这组词没结果」；
     * - 续页（[page] > 1）同样缺字段：墙上已有数据，更可能是翻到末页后服务端回的空降级体，
     *   按空末页收尾（不重试、不在列表尾部显示「加载失败」）。真正的风控 `-412`（code!=0）与
     *   `v_voucher` 凭证在任何页都照常抛出，由上层保留已加载内容并给尾部重试。
     */
    private fun parseSearchResponse(body: String, page: Int): BiliSearchPage {
        val root = root(body)
        val code = root.int("code") ?: -1
        if (code != 0) throw codeError(code, root.string("message").orEmpty())
        val data = root["data"] as? JsonObject
        val numPages = data?.int("numPages")?.takeIf { it > 0 }
        val result = data?.get("result") as? JsonArray
        if (result == null) {
            if (data?.string("v_voucher") != null) {
                throw ProviderError.RateLimited(message = "B 站只回了校验凭证、没给搜索结果")
            }
            if (page <= 1) {
                val missing = if (data == null) "data" else "result 数组"
                throw ProviderError.RateLimited(message = "搜索响应缺少 $missing（疑似软风控或接口降级）")
            }
            log.w { "search p$page 续页缺少 result，按末页处理: ${body.take(160)}" }
            return BiliSearchPage(emptyList(), numPages)
        }
        val videos = result.mapNotNull { element ->
            (element as? JsonObject)?.let { videoFrom(it) }
        }
        return BiliSearchPage(videos, numPages)
    }

    /**
     * 把一条 B 站视频节点转成 [BiliVideo]。
     *
     * 各端点的数组路径不同（`data.list` / `data.result` / `data` 本身），但字段一致，
     * 所以只在这里读一次；新增端点只要把数组取出来交给它。
     */
    private fun videoFrom(node: JsonObject, keep: (JsonObject) -> Boolean = { true }): BiliVideo? {
        if (!keep(node)) return null
        val bvid = node.string("bvid")?.takeIf { it.isNotBlank() } ?: return null
        return BiliVideo(
            bvid = bvid,
            // 推荐流用 `id` 放 avid，列表/搜索用 `aid`——两个字段同义，谁有取谁。
            aid = node.long("aid") ?: node.long("id"),
            title = node.string("title").orEmpty().replace("<em class=\"keyword\">", "").replace("</em>", ""),
            cover = node.string("pic").normalizeImageUrl(),
            // UP 主字段随端点不同：热门 / 排行 / 历史在 owner.name，
            // 搜索 data.result 直接给顶层 author（字符串）。两个都认，否则搜索卡片只剩日期。
            owner = (node["owner"] as? JsonObject)?.string("name")
                ?.takeIf { it.isNotBlank() }
                ?: node.string("author").orEmpty(),
            durationSec = parseDuration(node.string("duration")),
            // 播放量同理：热门在 stat.view，搜索在顶层 play（数字或数字字符串）。
            views = (node["stat"] as? JsonObject)?.long("view") ?: node.long("play"),
            category = node.string("tname"),
            pubYear = node.long("pubdate")?.let { epochToYear(it) },
            pubDate = node.long("pubdate")?.let { isoDate(it) },
            cid = node.long("cid"),
            progressSec = node.int("progress"),
            parts = node.int("videos")?.takeIf { it > 1 },
            // 普通节点在 owner.mid；视频系列分集的精简 archives 把 UP mid 放在顶层 upMid。
            ownerMid = (node["owner"] as? JsonObject)?.long("mid") ?: node.long("upMid"),
        )
    }

    private fun parseDuration(raw: String?): Int {
        if (raw.isNullOrBlank()) return 0
        if (raw.contains(":")) {
            return raw.split(':').fold(0) { acc, part -> acc * 60 + (part.toIntOrNull() ?: 0) }
        }
        return raw.toIntOrNull() ?: 0
    }

    private fun isoDate(epochSec: Long): String? {
        if (epochSec <= 0) return null
        var days = epochSec / 86_400
        var year = 1970
        while (true) {
            val leap = (year % 4 == 0 && year % 100 != 0) || year % 400 == 0
            val len = if (leap) 366 else 365
            if (days < len) break
            days -= len
            year++
        }
        val leap = (year % 4 == 0 && year % 100 != 0) || year % 400 == 0
        val months = intArrayOf(31, if (leap) 29 else 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)
        var month = 1
        for (m in months) {
            if (days < m) break
            days -= m
            month++
        }
        return "%04d-%02d-%02d".format(year, month, days + 1)
    }

    private fun epochToYear(epochSec: Long): Int {
        // 1970–2100 之间用 365.2425 天近似即可，误差不会跨年
        val days = epochSec / 86_400
        return (1970 + (days / 365.2425).toInt())
    }

    private fun nowMs(): Long = nowSec() * 1000

    @OptIn(kotlin.time.ExperimentalTime::class)
    private fun nowSec(): Long = kotlin.time.Clock.System.now().epochSeconds

    private fun JsonObject.string(key: String): String? =
        this[key]?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }

    private fun JsonObject.long(key: String): Long? = string(key)?.toLongOrNull()

    private fun JsonObject.int(key: String): Int? = string(key)?.toIntOrNull()

    private fun JsonObject.boolean(key: String): Boolean? = string(key)?.toBooleanStrictOrNull()

    companion object {
        private const val TAG = "BiliApi"
        private const val API = "https://api.bilibili.com"
        private const val PASSPORT = "https://passport.bilibili.com"
        private const val LIVE_API = "https://api.live.bilibili.com"
        private const val KEY_TTL_MS = 6 * 60 * 60 * 1000L

        /**
         * 播放进度上报的两个候选端点，按序尝试，第一个 code=0 就停。
         * 网页端走 click-interface 的那条（带 csrf 的正式心跳），
         * /x/v2/history/report 是客户端历史接口，作兜底——两条都不会写弹幕或评论。
         */
        private val HEARTBEAT_PATHS = listOf(
            "/x/click-interface/web/heartbeat",
            "/x/v2/history/report",
        )

        /** 网页端 appkey，只用于 oauth2 refresh_token 换 cookie，不做签名用途。 */
        private const val WEB_CLIENT_ID = "783bbb7264451d82"

        /** 弹幕分段：每段 6 分钟，最多拉 20 段（两小时）。 */
        private const val SEGMENT_SECONDS = 360
        private const val MAX_SEGMENTS = 20
        private const val SEGMENT_CONCURRENCY = 4
        private const val COOKIE_TTL_MS = 12 * 60 * 60 * 1000L

        /** `-352`：请求被判成"未签名的网页请求"。只认 code 字段，别误伤正文里的数字。 */
        private val RISK_BLOCKED = Regex("\"code\"\\s*:\\s*-352")

        /** 搜索遇 -412/软风控时的总尝试次数（含首次）；退避 900ms、1800ms，克制不放大风控。 */
        private const val SEARCH_MAX_ATTEMPTS = 2
        private const val SEARCH_RETRY_DELAY_MS = 900L
        /** 412 拦截页的特征串；只用来分辨"被拦"和"真的坏了"。 */
        val RISK_PAGE = Regex("错误号: 412|security control policy", RegexOption.IGNORE_CASE)

        /** 与指纹无关、只为让请求看起来像正常网页的最小 cookie 集。 */
        private val BOOK_COOKIE_FALLBACK = mapOf("Origin" to "https://www.bilibili.com")

        /**
         * 接口请求头。
         *
         * `Referer` 不能是站点根 `https://www.bilibili.com/`：实测根 Referer + 指纹 cookie
         * 会被 `ranking/v2` 判成"网页未签名请求"，稳定返回 `-352`（四张榜单全空）。
         * 换成任何一个具体页面就正常，根路径是唯一踩雷的取值。见 [RANK_SAFE_REFERER]。
         */
        val HEADERS = mapOf(
            "User-Agent" to UA_BROWSER,
            "Referer" to RANK_SAFE_REFERER,
            "Accept" to "application/json, text/plain, */*",
        )

        private const val UA_BROWSER =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        /** 具体页面路径，不用根路径——根路径会触发 `-352` 风控。 */
        const val RANK_SAFE_REFERER = "https://www.bilibili.com/v/popular/all"

        /** 取流地址必须带 Referer，否则 CDN 直接 403。 */
        /** html5 通道：很多权限受限的稿件只在这条道上给 durl。 */
        const val HTML5_CHANNEL = "&platform=html5&high_quality=1"

        val STREAM_HEADERS = mapOf(
            "Referer" to "https://www.bilibili.com/",
            // 取流和接口必须是同一个 UA，否则站点会把播放请求当成另一个客户端
            "User-Agent" to UA_BROWSER,
            "Origin" to "https://www.bilibili.com",
        )
    }
}

/**
 * code=0、只回一张 `v_voucher` 校验凭证、不给 `result`——B 站的软拦法。
 *
 * 用来决定"要不要脱 Referer 再试一次"，也用来把这种空结果和"真的没这片子"分开。
 * 正常的搜索响应里 data 没有这个字段，误判风险很低。
 */
internal fun softBlockedBody(body: String): Boolean =
    body.contains("v_voucher") && !body.contains("\"result\"")

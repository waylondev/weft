package dev.waylon.weft.provider.acfun

import dev.waylon.weft.core.model.DanmakuComment
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * A 站（AcFun）列表卡片。字段刻意扁平，只保留卡片要用的东西。
 *
 * 上游没有开放平台，所有东西都来自网页与 pc-direct 接口，**没有版本承诺**；
 * 因此这里的解析全部是「缺字段就降级」，而不是「缺字段就抛错」——
 * 一个源临时少个封面不该让整行消失。
 */
internal data class AcFunCard(
    /** 稿件号（dougaId / contentId）。它同时是 ac 号，直接当 MediaId 的值。 */
    val id: String,
    val title: String,
    val cover: String? = null,
    val author: String? = null,
    val durationMs: Long? = null,
    val views: Long? = null,
    val danmaku: Long? = null,
    val channel: String? = null,
)

/** 一条 m3u8 候选。A 站给的是 HLS，且地址里带 pkey，过期后必须重新取页面。 */
internal data class AcFunPlay(
    val url: String,
    val width: Int? = null,
    val height: Int? = null,
    /** 单位 kbps（上游 avgBitrate 就是 kbps）。 */
    val bitrateKbps: Int? = null,
    val label: String? = null,
)

/** 详情页能拿到的全部信息。 */
internal data class AcFunVideo(
    val id: String,
    val title: String,
    val description: String? = null,
    val cover: String? = null,
    val author: String? = null,
    val durationMs: Long? = null,
    val views: Long? = null,
    val danmaku: Long? = null,
    val likes: Long? = null,
    val channel: String? = null,
    val tags: List<String> = emptyList(),
    /** 上游只给「20小时前」这种相对时间，原样展示比伪造成日期诚实。 */
    val publishedLabel: String? = null,
    val plays: List<AcFunPlay> = emptyList(),
    /**
     * 弹幕接口用的 resourceId，等于 currentVideoInfo.id（分 P 时每 P 各不同）。
     *
     * 它和稿件号（ac 号）不是一回事：一个 ac 号下三个 P 就有三个 resourceId。
     */
    val resourceId: String? = null,
    /**
     * 分 P 列表。单 P 视频这里是空的——上游只有多 P 才给 videoList。
     * [AcFunPart.index] 从 0 开始，`0` 对应「不带后缀」的那一页。
     */
    val parts: List<AcFunPart> = emptyList(),
    /**
     * true 表示 [plays] 是「整个稿件」的播放地址（SEO 版页面只给第 1 个 P 的），
     * 播第 2 个 P 时不能拿它顶替，否则会出现标题与画面不一致的静默错片。
     */
    val playsWholeItem: Boolean = false,
)

/** 一个分 P。上游只给标题与时长，播放地址要按分 P 的页面另取。 */
internal data class AcFunPart(
    val title: String,
    val durationMs: Long? = null,
    /** 这一 P 自己的 `resourceId`（弹幕接口要用它），不是稿件号。 */
    val resourceId: String? = null,
)

/** 一页弹幕 + 下一页游标。游标 `no_more` 时没有更多。 */
internal data class AcFunDanmakuPage(
    val comments: List<DanmakuComment>,
    val nextCursor: String?,
    val total: Long? = null,
)

/** 一页搜索结果 + 服务端总页数；[totalPages] 为 0 表示上游没给，调用方按本页是否满页推断。 */
internal data class AcFunSearchPage(
    val cards: List<AcFunCard>,
    val totalPages: Int = 0,
    val totalNum: Int = 0,
)

/** 一页频道视频流 + 上游总量（部分大类总量封顶 10000，仅作参考，分页以"是否满页"为准）。 */
internal data class AcFunChannelPage(
    val cards: List<AcFunCard>,
    val total: Int = 0,
)

/**
 * A 站解析。全部是纯函数，不碰网络，测试只喂字符串。
 *
 * 取舍：不用 @Serializable 数据类，因为上游字段名与层级经常增删（contentTitle/title 并存、
 * 数字与字符串混用），手写取值能在少字段时降级，序列化会在少字段时直接抛异常。
 */
internal object AcFunParser {

    /** 搜索每页条数（上游固定 30）。 */
    const val SEARCH_PAGE_SIZE = 30

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** 排行：`/rest/pc-direct/rank/channel`。失败返回空列表，由调用方决定是否当成「这一行没有内容」。 */
    fun parseRank(body: String): List<AcFunCard> {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return emptyList()
        val list = root["rankList"]?.jsonArray ?: return emptyList()
        return list.mapNotNull { element ->
            val item = runCatching { element.jsonObject }.getOrNull() ?: return@mapNotNull null
            val id = item.str("contentId") ?: item.str("dougaId") ?: return@mapNotNull null
            AcFunCard(
                id = id,
                title = item.str("contentTitle") ?: item.str("title") ?: return@mapNotNull null,
                cover = item.str("coverUrl") ?: item.str("videoCover"),
                author = item.str("userName"),
                durationMs = item.long("durationMillis") ?: item.long("duration")?.times(1000),
                views = item.long("viewCount"),
                danmaku = item.long("danmakuCount"),
                channel = item.str("channelName"),
            )
        }
    }

    /**
     * 搜索：`/rest/pc-direct/search/video`。
     *
     * 分页参数是 `pCursor`（从 1 开始，每页 30）。响应里的 `pageNum` 实测是**总页数**
     * （≈ totalNum / pageSize 向上取整），不是当前页。这里把总数/总页数一并解析，
     * 由 provider 决定下一页；缺字段时退回「本页满 30 条」推断。
     */
    fun parseSearch(body: String): AcFunSearchPage {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: return AcFunSearchPage(emptyList())
        val list = root["videoList"]?.jsonArray ?: return AcFunSearchPage(emptyList())
        val cards = list.mapNotNull { element ->
            val item = runCatching { element.jsonObject }.getOrNull() ?: return@mapNotNull null
            val id = item.str("contentId") ?: item.str("videoId") ?: return@mapNotNull null
            AcFunCard(
                id = id,
                // 搜索结果标题带 <em> 高亮，不能直接上屏
                title = stripTags(item.str("title") ?: item.str("emTitle") ?: return@mapNotNull null),
                cover = item.str("coverUrl"),
                author = item.str("userName"),
                durationMs = parseDurationLabel(item.str("playDuration")),
                views = item.long("viewCount"),
                danmaku = item.long("danmuCount"),
            )
        }
        val totalNum = root.int("totalNum") ?: 0
        val pageSize = root.int("pageSize")?.takeIf { it > 0 } ?: SEARCH_PAGE_SIZE
        val totalPages = when {
            totalNum > 0 -> (totalNum + pageSize - 1) / pageSize
            else -> root.int("pageNum") ?: 0
        }
        return AcFunSearchPage(cards, totalPages, totalNum)
    }

    /**
     * 频道视频流：`POST /rest/pc-direct/channel/resource/query/match`。
     *
     * 顶层 `feed[]`，每页 30；越界页码上游返回 `result=21` 且没有 `feed`，这里统一解析成空页，
     * 由调用方按"空页即到底"处理。作者在嵌套 `user.name`，子分区名在 `channel.name`，
     * 时长是毫秒（`durationMillis`）。
     */
    fun parseChannelFeed(body: String): AcFunChannelPage {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: return AcFunChannelPage(emptyList())
        val total = root.int("total") ?: 0
        val list = root["feed"]?.jsonArray ?: return AcFunChannelPage(emptyList(), total)
        val cards = list.mapNotNull { element ->
            val item = runCatching { element.jsonObject }.getOrNull() ?: return@mapNotNull null
            val id = item.str("dougaId") ?: item.str("contentId") ?: item.str("videoId")
                ?: return@mapNotNull null
            val title = item.str("title")?.let { stripTags(it) } ?: return@mapNotNull null
            val author = item["user"]?.let { u -> runCatching { u.jsonObject.str("name") }.getOrNull() }
                ?: item.str("userName")
            val subChannel = item["channel"]
                ?.let { c -> runCatching { c.jsonObject.str("name") }.getOrNull() }
            AcFunCard(
                id = id,
                title = title,
                cover = item.str("coverUrl"),
                author = author,
                durationMs = item.long("durationMillis"),
                views = item.long("viewCount"),
                danmaku = item.long("danmakuCount"),
                channel = subChannel,
            )
        }
        return AcFunChannelPage(cards, total)
    }

    /**
     * 视频页：从 HTML 里挖出 `window.videoInfo = {...}`。
     *
     * 这个对象里同时有列表信息与播放地址（`currentVideoInfo.ksPlayJson`），
     * 所以 detail 与 resolve 共用一次解析。
     */
    /**
     * 详情页解析。**A 站同一个页面有两种形态，必须都认**：
     *
     * 1. 桌面 UA：`window.videoInfo` 里带 `currentVideoInfo.ksPlayJson`，
     *    每个分 P 各自一份播放地址（`/v/ac{N}_{p}` 取到的就是该 P 的地址）。
     * 2. 移动/TV UA（SEO 版，实测 2026-12 起出现）：`window.videoInfo` 只有稿件级信息
     *    （`id`/`vid`/`des`/`playNum`/`videos[]`），播放地址挪到页面里的
     *    `var playInfo = {"streams":[...]}`——**这个 streams 永远是第 1 个 P 的**，
     *    与 URL 上的 `_p` 后缀无关。所以形态 2 只用来取元信息与分 P 目录，
     *    播放地址标记成 [AcFunVideo.playsWholeItem]，由 provider 决定怎么用。
     *
     * 实测踩过的坑：形态 2 下 `/v/ac49120384_2`、`_3` 的 playInfo 与第 1 个 P 完全一致，
     * 直接拿去播就是「标题是 P2、画面是 P1」的静默错片。
     */
    fun parseVideoInfo(html: String): AcFunVideo? {
        val raw = extractAssignedObject(html, "window.videoInfo") ?: return null
        val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return null
        val id = root.str("currentVideoId")?.takeIf { it != "0" }
            ?: root.str("contentId")
            // 少数页面（实测 ac26756023）只有 {"id","title","cover","videoCover","type","vid"}，
            // 没有 currentVideoId。这时用 `id` 兜住：详情还能开，播放交给 resolve 如实报错。
            ?: root.str("id")?.takeIf { it != "0" }
            ?: return null
        val current = root["currentVideoInfo"]?.let { runCatching { it.jsonObject }.getOrNull() }
        val parts = parseParts(root)

        val ksPlays = current?.str("ksPlayJson")?.let { parsePlays(it) }.orEmpty()
        // 形态 2 的播放地址：`var playInfo = {"streams":[{qualityType,width,height,playUrls:[...]}]}`
        val pagePlays = if (ksPlays.isEmpty()) parseStreams(html) else emptyList()
        val plays = ksPlays.ifEmpty { pagePlays }

        return AcFunVideo(
            id = id,
            title = root.str("title") ?: current?.str("title") ?: "未命名",
            description = stripTags(root.str("description") ?: root.str("des")).takeIf {
                it.isNotBlank() &&
                    !it.equals("null", ignoreCase = true) &&
                    !it.equals("undefined", ignoreCase = true)
            },
            cover = root.str("coverUrl") ?: root.str("cover"),
            author = root["user"]?.let { u -> runCatching { u.jsonObject.str("name") }.getOrNull() },
            // 分 P 时 root.durationMillis 是整个稿件的总时长，当前 P 的时长只在
            // currentVideoInfo 里（形态 2 则完全没有）——取错进度条会按总时长画，播放位置直接错位。
            durationMs = current?.long("durationMillis") ?: parts.firstOrNull()?.durationMs,
            views = root.long("viewCount") ?: root.long("playNum"),
            danmaku = root.long("danmakuCount") ?: root.long("danmuNum"),
            likes = root.long("likeCount"),
            channel = root["channel"]?.let { c -> runCatching { c.jsonObject.str("parentName") ?: c.jsonObject.str("name") }.getOrNull() },
            tags = root["tagList"]?.let { list ->
                runCatching { list.jsonArray.mapNotNull { it.jsonObject.str("name") } }.getOrDefault(emptyList())
            }.orEmpty(),
            publishedLabel = root.str("createTime") ?: root.str("time"),
            plays = plays,
            resourceId = current?.str("id") ?: root.str("vid"),
            parts = parts,
            playsWholeItem = ksPlays.isEmpty() && pagePlays.isNotEmpty(),
        )
    }

    /**
     * 分 P 列表。两种形态字段名不同：桌面版 `videoList[]`，SEO 版 `videos[]`，
     * 但都带 `id`——那个 `id` 就是这一 P 的弹幕 `resourceId`。
     * 只有一个 P 时上游也会给（长度 1），这里只在多 P 时返回。
     */
    private fun parseParts(root: JsonObject): List<AcFunPart> {
        val array = listOf("videoList", "videos").firstNotNullOfOrNull { key ->
            root[key]?.let { runCatching { it.jsonArray }.getOrNull() }
        } ?: return emptyList()
        if (array.size <= 1) return emptyList()
        return array.mapIndexed { index, element ->
            val item = runCatching { element.jsonObject }.getOrNull()
            AcFunPart(
                title = item?.str("title") ?: "P${index + 1}",
                durationMs = item?.long("durationMillis"),
                resourceId = item?.str("id"),
            )
        }
    }

    /** 形态 2 的 `var playInfo = ...`：`streams[].playUrls[]` 多 CDN，取第一个即可。 */
    private fun parseStreams(html: String): List<AcFunPlay> {
        val raw = extractAssignedObject(html, "var playInfo") ?: return emptyList()
        val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return emptyList()
        val streams = root["streams"]?.let { runCatching { it.jsonArray }.getOrNull() } ?: return emptyList()
        return streams.mapNotNull { element ->
            val stream = runCatching { element.jsonObject }.getOrNull() ?: return@mapNotNull null
            val url = stream["playUrls"]?.let { list ->
                runCatching { list.jsonArray.firstOrNull()?.jsonPrimitive?.content }.getOrNull()
            } ?: return@mapNotNull null
            AcFunPlay(
                url = url,
                width = stream.int("width"),
                height = stream.int("height"),
                bitrateKbps = null,
                label = stream.str("qualityType") ?: stream.str("qualityLabel"),
            )
        }
    }

    /**
     * 弹幕：`/rest/pc-direct/new-danmaku/list`。
     *
     * 一条弹幕上游给的是扁平字段：`body` 文本、`position` 视频内位置（毫秒）、
     * `color` RGB、`mode` 1 滚动 / 4 底部 / 5 顶部、`size` 字号。
     * 高级弹幕（`danmakuType != 0`、`danmakuStyle` 非默认）保持原样丢弃——
     * 那是代码弹幕与花式弹幕，电视上渲染不了，硬塞进去只会挡住画面。
     */
    fun parseDanmaku(body: String): AcFunDanmakuPage {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: return AcFunDanmakuPage(emptyList(), null)
        val list = root["danmakus"]?.let { runCatching { it.jsonArray }.getOrNull() }.orEmpty()
        val comments = list.mapNotNull { element ->
            val item = runCatching { element.jsonObject }.getOrNull() ?: return@mapNotNull null
            val text = item.str("body") ?: return@mapNotNull null
            if (item.int("danmakuType")?.let { it != 0 } == true) return@mapNotNull null
            val position = item.long("position") ?: return@mapNotNull null
            DanmakuComment(
                progressMs = position,
                text = text,
                mode = item.int("mode")?.takeIf { it == 1 || it == 4 || it == 5 } ?: 1,
                colorArgb = (0xFF shl 24) or ((item.int("color") ?: 0xFFFFFF) and 0xFFFFFF),
                fontSizeSp = item.int("size")?.coerceIn(12, 48) ?: 25,
            )
        }
        val cursor = root.str("pcursor")?.takeIf { it != "no_more" && it != "0" }
        return AcFunDanmakuPage(comments, cursor, root.long("totalCount"))
    }

    /** `ksPlayJson` 里的 adaptationSet → representation，每条就是一个清晰度。 */
    fun parsePlays(ksPlayJson: String): List<AcFunPlay> {
        val root = runCatching { json.parseToJsonElement(ksPlayJson).jsonObject }.getOrNull() ?: return emptyList()
        val sets = root["adaptationSet"]?.jsonArray ?: return emptyList()
        return sets.flatMap { set ->
            val reps = runCatching { set.jsonObject["representation"]?.jsonArray }.getOrNull().orEmpty()
            reps.mapNotNull { rep ->
                val item = runCatching { rep.jsonObject }.getOrNull() ?: return@mapNotNull null
                val url = item.str("url") ?: return@mapNotNull null
                AcFunPlay(
                    url = url,
                    width = item.int("width"),
                    height = item.int("height"),
                    bitrateKbps = item.int("avgBitrate"),
                    label = item.str("qualityType") ?: item.str("qualityLabel"),
                )
            }
        }.filter { it.url.isNotBlank() }
    }

    /**
     * 从脚本里取 `marker = { ... }` 的完整对象字面量。
     *
     * 不能正则 `.non-greedy`：页面里同一个 marker 会出现多次（前面常有一个 `= {}` 的占位，
     * 或注入脚本里再赋一遍空对象），且 JSON 字符串里还有花括号。这里做括号配平并跳过
     * 字符串内部，把**所有**能解析的对象都收集起来，取字段最多的那个——
     * 真身一定是最大的那个，占位对象是空的。
     */
    fun extractAssignedObject(script: String, marker: String): String? {
        var best: String? = null
        var from = 0
        while (true) {
            val at = script.indexOf(marker, from)
            if (at < 0) break
            val start = script.indexOf('{', at)
            if (start < 0) break
            var depth = 0
            var inString = false
            var escaped = false
            var i = start
            var closed = false
            while (i < script.length) {
                val ch = script[i]
                if (inString) {
                    when {
                        escaped -> escaped = false
                        ch == '\\' -> escaped = true
                        ch == '"' -> inString = false
                    }
                } else {
                    when (ch) {
                        '"' -> inString = true
                        '{' -> depth++
                        '}' -> {
                            depth--
                            if (depth == 0) {
                                val candidate = script.substring(start, i + 1)
                                if (runCatching { json.parseToJsonElement(candidate).jsonObject }.isSuccess) {
                                    if (candidate.length > (best?.length ?: 0)) best = candidate
                                }
                                closed = true
                                break
                            }
                        }
                    }
                }
                i++
            }
            from = if (closed) i + 1 else start + 1
        }
        return best
    }

    /** "02:08" / "1:02:08" → 毫秒。解析不了就 null，卡片上不显示时长而不是显示 0。 */
    fun parseDurationLabel(label: String?): Long? {
        val text = label?.trim().orEmpty()
        if (text.isEmpty()) return null
        val parts = text.split(':').map { it.trim().toLongOrNull() ?: return null }
        return when (parts.size) {
            2 -> (parts[0] * 60 + parts[1]) * 1000
            3 -> (parts[0] * 3600 + parts[1] * 60 + parts[2]) * 1000
            else -> null
        }
    }

    /** 去标签 + 反转义。简介里常见 `<br/>`、搜索结果标题里带 `<em>`。 */
    fun stripTags(input: String?): String {
        if (input.isNullOrEmpty()) return ""
        return input
            .replace(Regex("(?i)<br\\s*/?>"), "\n")
            .replace(Regex("<[^>]+>"), "")
            .replace("&nbsp;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&amp;", "&")
            .trim()
    }

    // ---- JsonObject 取值小工具：数字/字符串混用时都能读 ----

    private fun JsonObject.str(key: String): String? =
        runCatching { this[key]?.jsonPrimitive?.content }.getOrNull()?.takeIf { it.isNotBlank() }

    private fun JsonObject.long(key: String): Long? =
        runCatching { this[key]?.jsonPrimitive?.content }.getOrNull()?.let { text ->
            text.toLongOrNull() ?: text.toDoubleOrNull()?.toLong()
        }

    private fun JsonObject.int(key: String): Int? = long(key)?.toInt()
}

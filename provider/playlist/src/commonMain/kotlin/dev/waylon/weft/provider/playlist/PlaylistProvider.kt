package dev.waylon.weft.provider.playlist

import dev.waylon.weft.core.model.Capability
import dev.waylon.weft.core.model.Container
import dev.waylon.weft.core.model.Episode
import dev.waylon.weft.core.model.FeedPage
import dev.waylon.weft.core.model.FeedSection
import dev.waylon.weft.core.model.MediaDetail
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.model.PlaybackCandidate
import dev.waylon.weft.core.model.PlaybackSpec
import dev.waylon.weft.core.model.ProviderError
import dev.waylon.weft.core.model.Quality
import dev.waylon.weft.core.network.WeftHttp
import dev.waylon.weft.core.provider.VideoProvider

/** 播单引用。刻意不复用 core:store 里的持久化模型，避免 provider 反向依赖存储层。 */
data class PlaylistRef(
    val id: String,
    val name: String,
    val url: String,
    val enabled: Boolean = true,
)

/**
 * 通用播单源：用户自己贴 M3U 地址，程序只做解析与播放。
 *
 * 边界声明：本 provider 不内置、不分发任何播单，内容与授权由用户自行负责。
 * 因为播单可能上百个频道，列表按需拉取并做 10 分钟内存缓存。
 */
class PlaylistProvider(
    private val playlists: suspend () -> List<PlaylistRef>,
    private val http: WeftHttp = WeftHttp(),
    private val clock: () -> Long,
) : VideoProvider {

    private data class CacheEntry(val channels: List<PlaylistChannel>, val fetchedAt: Long)

    private val cache = mutableMapOf<String, CacheEntry>()

    override val id: String = ID

    override val displayName: String = "我的播单"

    override val capabilities: Set<Capability> =
        setOf(Capability.FEED, Capability.SEARCH, Capability.LIVE)

    override suspend fun home(): List<FeedSection> {
        val configs = playlists().filter { it.enabled }
        if (configs.isEmpty()) return emptyList()
        val cards = configs.map { config ->
            MediaItem(
                id = MediaId(this.id, playlistValue(config.id)),
                title = friendlyName(config.name, config.url),
                subtitle = "播单 · 点击查看频道",
                badge = "M3U",
            )
        }
        return listOf(FeedSection(key = "playlists", title = "我的播单", items = cards))
    }

    override suspend fun search(query: String, page: Int): FeedPage {
        val keyword = query.trim()
        if (keyword.length < 2) return FeedPage(emptyList())
        val hits = mutableListOf<MediaItem>()
        playlists().filter { it.enabled }.forEach { config ->
            // 只查已经缓存的频道：搜索不能为了拉一个播单的 M3U 去等十几秒。
            // 真机上「我的播单」是开着的，一个连不上的播单地址就把整次搜索拖到
            // 聚合超时，B 站一秒回来的结果跟着一起变成"没有找到"。
            // 缓存由首页/直播页负责填，缺了就这轮不参与。
            val channels = cachedChannels(config.id)
            channels.filter { it.name.contains(keyword, ignoreCase = true) }.take(20).forEach { channel ->
                hits += MediaItem(
                    id = MediaId(this.id, channelValue(config.id, channel.index)),
                    title = channel.name,
                    subtitle = config.name,
                    live = true,
                    badge = "直播",
                )
            }
        }
        return FeedPage(hits.take(40))
    }

    override suspend fun detail(id: MediaId): MediaDetail {
        val (playlistId, channelIndex) = split(id.value)
        val config = playlists().firstOrNull { it.id == playlistId }
            ?: throw ProviderError.NotFound("播单已删除")
        if (channelIndex != null) {
            val channel = channels(playlistId).getOrNull(channelIndex)
                ?: throw ProviderError.NotFound("频道不存在")
            return MediaDetail(
                id = MediaId(this.id, channelValue(playlistId, channelIndex)),
                title = channel.name,
                summary = "来自播单「${friendlyName(config.name, config.url)}」" +
                    (groupLabel(channel.group)?.let { " · $it" } ?: ""),
                genres = listOfNotNull(groupLabel(channel.group)),
                isLive = true,
                providerLabel = displayName,
            )
        }
        val list = channels(playlistId)
        return MediaDetail(
            id = MediaId(this.id, playlistValue(playlistId)),
            title = friendlyName(config.name, config.url),
            summary = "共 ${list.size} 个频道",
            // 「直播」由 isLive 徽章统一表达；genres 只放内容分类，避免标签重复。
            genres = emptyList(),
            isLive = true,
            providerLabel = displayName,
            episodes = list.map { channel ->
                Episode(
                    id = channelValue(playlistId, channel.index),
                    title = channel.name,
                    index = channel.index + 1,
                    subtitle = groupLabel(channel.group),
                )
            },
        )
    }

    override suspend fun resolve(id: MediaId, quality: Quality): PlaybackSpec {
        val (playlistId, channelIndex) = split(id.value)
        if (channelIndex == null) throw ProviderError.Unsupported("播单本身不可播放，请选择频道")
        val channel = channels(playlistId).getOrNull(channelIndex)
            ?: throw ProviderError.NotFound("频道不存在")
        val container = if (channel.url.contains(".mpd", ignoreCase = true)) {
            Container.DASH
        } else {
            Container.HLS
        }
        return PlaybackSpec(
            candidates = listOf(PlaybackCandidate(url = channel.url, container = container)),
            isLive = true,
            title = channel.name,
        )
    }

    /** 只读缓存，不发起网络请求。 */
    private fun cachedChannels(playlistId: String): List<PlaylistChannel> {
        val cached = cache[playlistId] ?: return emptyList()
        return if (clock() - cached.fetchedAt < CACHE_TTL_MS) cached.channels else emptyList()
    }

    private suspend fun channels(playlistId: String): List<PlaylistChannel> {
        val config = playlists().firstOrNull { it.id == playlistId }
            ?: throw ProviderError.NotFound("播单已删除")
        val cached = cache[playlistId]
        val now = clock()
        if (cached != null && now - cached.fetchedAt < CACHE_TTL_MS) return cached.channels
        val content = http.getText(config.url, timeoutMs = 15_000)
        val parsed = M3uParser.parse(content)
        cache[playlistId] = CacheEntry(parsed, now)
        return parsed
    }

    private fun playlistValue(playlistId: String) = "$playlistId"

    private fun channelValue(playlistId: String, index: Int) = "$playlistId#$index"

    private fun split(value: String): Pair<String, Int?> {
        val hash = value.indexOf('#')
        return if (hash < 0) {
            value to null
        } else {
            value.substring(0, hash) to value.substring(hash + 1).toIntOrNull()
        }
    }

    /** 播单名可能是直接粘贴的 URL：展示时取主机名，避免详情标题糊成一长串链接。 */
    private fun friendlyName(name: String, url: String): String {
        val raw = name.trim()
        val looksLikeUrl = raw.contains("://") || raw.startsWith("www.") ||
            (raw.contains('.') && raw.contains('/'))
        if (!looksLikeUrl) return raw.ifBlank { hostOf(url) ?: "播单" }
        return hostOf(raw) ?: hostOf(url) ?: raw
    }

    private fun hostOf(value: String): String? {
        val host = value.substringAfter("://", value).substringBefore('/')
            .substringBefore('?').removePrefix("www.").trim()
        return host.takeIf { it.isNotBlank() && '.' in it }
    }

    /**
     * M3U group-title 规范化：iptv-org 用 `Undefined` 表示未分类、用分号给多分类
     * （如 `Animation;Kids`）。这里归并成一个中文主分类；未知分类保留原文，不硬翻。
     * 返回 null 表示未分组，UI 归到「未分类」。
     */
    private fun groupLabel(raw: String?): String? {
        val group = raw?.trim().orEmpty()
        if (group.isEmpty() || group.equals("Undefined", true) || group.equals("Unknown", true)) {
            return null
        }
        val primary = group.split(';').firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        if (primary.isEmpty()) return null
        return GROUP_ZH[primary] ?: primary
    }

    companion object {
        const val ID = "playlist"
        private const val CACHE_TTL_MS = 10 * 60 * 1000L

        /** iptv-org 等社区播单常见英文分组的中文展示名；未命中的原样显示。 */
        private val GROUP_ZH: Map<String, String> = mapOf(
            "General" to "综合",
            "News" to "新闻",
            "Movies" to "电影",
            "Lifestyle" to "生活",
            "Sports" to "体育",
            "Education" to "教育",
            "Kids" to "少儿",
            "Business" to "财经",
            "Entertainment" to "娱乐",
            "Religious" to "宗教",
            "Culture" to "文化",
            "Documentary" to "纪录片",
            "Music" to "音乐",
            "Animation" to "动画",
            "Series" to "剧集",
            "Travel" to "旅行",
            "Comedy" to "喜剧",
            "Family" to "家庭",
            "Science" to "科技",
            "Shopping" to "购物",
            "Weather" to "天气",
            "Legislative" to "政务",
            "Outdoor" to "户外",
            "Health" to "健康",
            "Cooking" to "美食",
            "Auto" to "汽车",
            "Adventure" to "冒险",
            "Classic" to "经典",
            "Drama" to "剧情",
            "Fantasy" to "奇幻",
            "Horror" to "恐怖",
            "Mystery" to "悬疑",
            "Romance" to "爱情",
            "Thriller" to "惊悚",
            "War" to "战争",
            "Western" to "西部",
            "Politics" to "时政",
        )
    }
}

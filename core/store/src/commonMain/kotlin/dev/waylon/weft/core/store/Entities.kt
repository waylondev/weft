package dev.waylon.weft.core.store

import dev.waylon.weft.core.model.Quality
import kotlinx.serialization.Serializable

@Serializable
data class HistoryEntry(
    val providerId: String,
    val mediaId: String,
    val title: String,
    val posterUrl: String? = null,
    val episodeId: String? = null,
    val episodeTitle: String? = null,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val updatedAt: Long = 0,
    val isLive: Boolean = false,
) {
    val key: String get() = "$providerId:$mediaId"

    /**
     * 能不能显示在「继续观看」里。
     *
     * 老版本把调试直达（`play:` 路由没有标题）的空白标题写进了历史，
     * 首页那一行就会出现一张名叫「调试直达」的卡。启动时直接滤掉，
     * 脏数据不需要用户自己去清。
     */
    val isDisplayable: Boolean
        get() = mediaId.isNotBlank() && title.isNotBlank() && title !in LEGACY_PLACEHOLDERS

    val progress: Float
        get() = if (durationMs <= 0) 0f else (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)

    /**
     * 该从哪里续播。
     *
     * 离片尾不足 5 秒视为"已看完"，从头开始——否则从首页点进来会停在片尾，
     * 播放器一开就结束，这条内容等于打不开了。历史里的脏数据也靠这条兜底。
     */
    fun resumePosition(): Long {
        if (durationMs <= 0 || positionMs <= 0) return 0
        return if (positionMs >= durationMs - 5_000) 0 else positionMs
    }

    companion object {
        /** 老版本调试入口留下的占位标题。 */
        private val LEGACY_PLACEHOLDERS = setOf("调试直达")
    }
}

@Serializable
data class FavoriteEntry(
    val providerId: String,
    val mediaId: String,
    val title: String,
    val posterUrl: String? = null,
    val year: Int? = null,
    val addedAt: Long = 0,
    /**
     * 收藏时的展示快照：收藏是纯本地标记，不能指望源一直在线或接口字段不变，
     * 详情页拿到的作者/日期/播放量/时长要一并落库，「我的」卡片离线也能完整显示。
     * 新增字段都有默认值，旧 favorites.json 反序列化时自动补 null，不丢已有收藏。
     */
    val author: String? = null,
    val publishedAt: String? = null,
    val views: Long? = null,
    val durationMs: Long? = null,
) {
    val key: String get() = "$providerId:$mediaId"
}

@Serializable
data class PlaylistConfig(
    val id: String,
    val name: String,
    val url: String,
    val enabled: Boolean = true,
)

/**
 * 一条订阅源：用户自己填的采集接口地址，或 TVBox / LibreTV 那种 JSON 订阅配置。
 *
 * 和播单一样，Weft 只提供"能读这种格式"的能力，不内置任何地址、不分发内容。
 */
@Serializable
data class SubscriptionConfig(
    val id: String,
    val name: String,
    val url: String,
    /** `CMS` = 直接是可播放采集接口；`TVBOX` = JSON 订阅，里面 `sites[].api` 才是接口。 */
    val kind: String = "CMS",
    val enabled: Boolean = true,
)

/**
 * AI 助手的配置。默认全空且关闭——应用不内置任何密钥，也不替用户做选择。
 *
 * 三项内容都填了才算可用：少一项只会得到 401，界面上不如根本不出现入口。
 */
@Serializable
data class AiSettings(
    val enabled: Boolean = false,
    val baseUrl: String = "",
    val model: String = "",
    val apiKey: String = "",
) {
    val configured: Boolean
        get() = baseUrl.isNotBlank() && model.isNotBlank() && apiKey.isNotBlank()

    val usable: Boolean get() = enabled && configured
}

@Serializable
data class AppSettings(
    val maxQuality: Quality = Quality.AUTO,
    val autoplayNext: Boolean = true,
    val providerEnabled: Map<String, Boolean> = emptyMap(),
    val playlists: List<PlaylistConfig> = emptyList(),
    /** 用户自填的订阅源（CMS 采集接口 / TVBox 配置）。默认空，开箱没有任何内置地址。 */
    val subscriptions: List<SubscriptionConfig> = emptyList(),
    val showDemoSource: Boolean = true,
    /** 第三方源的登录态（如 bili 的 SESSDATA cookie）。按 providerId 存，Provider 自己不认识存储。 */
    val providerSessions: Map<String, String> = emptyMap(),
    /** 弹幕开关。默认开：B 站内容没弹幕就像少了半条命，但用户随时能关。 */
    val danmakuEnabled: Boolean = true,
    /** 弹幕字号倍率（0.8 / 1.0 / 1.3）。沙发距离比桌面远，默认给足。 */
    val danmakuFontScale: Float = 1f,
    /** 弹幕不透明度（0.4 / 0.7 / 1.0）。亮场景下满不透明会糊住画面。 */
    val danmakuOpacity: Float = 1f,
    /** 弹幕占据的画面高度比例（0.32 靠上 / 0.45 标准 / 0.62 大 / 1.0 全屏）。 */
    val danmakuAreaRatio: Float = 0.45f,
    /** 上次在播放面板选定的倍速（SPEED_OPTIONS 之一），下次进播放页自动恢复。 */
    val playbackSpeed: Float = 1f,
    /** 最近搜索词，最新在前，最多 [RECENT_SEARCH_LIMIT] 个。电视端打字贵，这个列表是主入口。 */
    val recentSearches: List<String> = emptyList(),
    /** 搜索范围：null=全部已启用且可搜索的源；否则为单个 providerId。跨会话记住，避免每次重选。 */
    val searchScopeProvider: String? = null,
    /** AI 入口。关闭时所有相关 UI 都不出现，搜索照旧按关键词工作。 */
    val ai: AiSettings = AiSettings(),
    /** 一次性迁移标记：0.50 之前 demo 源是默认开着的，升级时要主动关掉一次。 */
    val demoSourcePurged: Boolean = false,
    /** 一次性迁移标记：0.63.49 之前弹幕区默认占到 62% 屏高，会压住字幕和正文，老用户也要往上挪一次。 */
    val danmakuAreaTuned: Boolean = false,
) {
    /**
     * 启用判定只有这一处：主内容源装完即可播，扩展源按需默认关闭，
     * 用户在「源管理」里可以逐源打开/关掉。
     * 任何页面都不得再写一套自己的默认值，否则首屏和源管理会互相打脸。
     */
    fun isProviderEnabled(providerId: String): Boolean =
        providerEnabled[providerId] ?: (providerId in DEFAULT_ENABLED_PROVIDERS)

    val enabledProviderIds: Set<String>
        get() = providerEnabled.filterValues { it }.keys + DEFAULT_ENABLED_PROVIDERS.filter { isProviderEnabled(it) }

    companion object {
        const val RECENT_SEARCH_LIMIT = 8

        /**
         * 首装默认开「免登录、国内网络实测可用」的内置源，装完首屏即有内容：
         *
         * - `bili` / `acfun`：两个主内容源，画质、分区、分页、搜索都实测可用；
         * - `peertube`：联邦开源视频，默认实例 tilvids.com 国内可达（2026-12 实测分类、
         *   分页与全局搜索均 200），科技/教育/纪录片为主，作为英文内容补充；首页是热门 +
         *   实测非空的真实内容分类（categoryOneOf）并真分页，相关推荐取同分类，搜索走
         *   sepiasearch 联邦索引；
         * - `archive`：Internet Archive，国内网络持续超时（云端实测 503 / 连接超时），
         *   默认关；不是砍掉，源管理可开，超时走统一错误态与重试；
         * - `playlist` / `subscription`：用户自建容器（M3U 播单 / CMS·TVBox 订阅），
         *   不内置任何地址，默认关，避免首页出现点进去是空的入口；在源管理添加地址时
         *   会由 SourcesViewModel 自动打开开关，添加完即可在首页切换；
         * - `demo`：Big Buck Bunny 那套离线样片，不是内容源，默认关。
         *
         * 显式开关优先于本集合：用户手动开过/关过的源，升级后以其选择为准。
         */
        val DEFAULT_ENABLED_PROVIDERS: Set<String> = setOf("bili", "acfun", "peertube")
    }
}

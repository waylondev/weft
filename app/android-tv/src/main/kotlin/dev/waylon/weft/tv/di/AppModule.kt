package dev.waylon.weft.tv.di

import dev.waylon.weft.ai.openai.AiConfig
import dev.waylon.weft.ai.openai.OpenAiCurator
import dev.waylon.weft.ai.openai.OpenAiIntentParser
import dev.waylon.weft.core.ai.Curator
import dev.waylon.weft.core.ai.IntentParser
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.model.composeTitle
import dev.waylon.weft.core.model.isGenericEpisodeTitle
import dev.waylon.weft.core.network.WeftHttp
import dev.waylon.weft.core.provider.ProviderHub
import dev.waylon.weft.core.provider.VideoProvider
import dev.waylon.weft.core.store.WeftStore
import dev.waylon.weft.provider.acfun.AcFunProvider
import dev.waylon.weft.provider.archive.ArchiveProvider
import dev.waylon.weft.provider.peertube.PeerTubeProvider
import dev.waylon.weft.provider.bilibili.BiliProvider
import dev.waylon.weft.provider.playlist.PlaylistProvider
import dev.waylon.weft.provider.subscription.SubscriptionProvider
import dev.waylon.weft.provider.subscription.SubscriptionKind
import dev.waylon.weft.provider.subscription.SubscriptionRef
import dev.waylon.weft.provider.playlist.PlaylistRef
import dev.waylon.weft.tv.security.AndroidSettingsCipher
import okio.Path.Companion.toPath
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

val appModule = module {

    single { WeftHttp() }

    single {
        WeftStore(
            root = androidContext().filesDir.resolve("weft-store").absolutePath.toPath(),
            nowMs = { System.currentTimeMillis() },
            cipher = AndroidSettingsCipher(),
        )
    }

    /**
     * AI 入口。配置全部来自本地设置，应用不内置密钥、不代理请求。
     * 未配置时 [IntentParser.available] 为 false，界面直接不出现入口。
     */
    single<IntentParser> {
        val store: WeftStore = get()
        OpenAiIntentParser(get()) {
            val ai = store.settings.value.ai
            AiConfig(
                baseUrl = ai.baseUrl,
                model = ai.model,
                apiKey = ai.apiKey,
                enabled = ai.enabled,
            )
        }
    }

    /**
     * 片单策展。同样只从本地设置读配置、不内置密钥。
     * 它产出的是**检索词序列**，内容一律由真实搜索产出（见 ScenePlanner）。
     */
    single<Curator> {
        val store: WeftStore = get()
        OpenAiCurator(get()) {
            val ai = store.settings.value.ai
            AiConfig(
                baseUrl = ai.baseUrl,
                model = ai.model,
                apiKey = ai.apiKey,
                enabled = ai.enabled,
            )
        }
    }

    single { BiliProvider(http = get()) }

    single { AcFunProvider(http = get()) }

    single {
        val store: WeftStore = get()
        PlaylistProvider(
            playlists = {
                store.settings.value.playlists.map { PlaylistRef(it.id, it.name, it.url, it.enabled) }
            },
            http = get(),
            clock = { System.currentTimeMillis() },
        )
    }

    single {
        val store: WeftStore = get()
        SubscriptionProvider(
            subscriptions = {
                store.settings.value.subscriptions.map {
                    SubscriptionRef(
                        id = it.id,
                        name = it.name,
                        url = it.url,
                        kind = if (it.kind == "TVBOX") SubscriptionKind.TVBOX_JSON else SubscriptionKind.CMS,
                        enabled = it.enabled,
                    )
                }
            },
            http = get(),
            clock = { System.currentTimeMillis() },
            onKindCorrected = { id, kind ->
                // 运行时嗅探确认无后缀地址实为 TVBox 配置后，把持久化类型从 CMS 校正为 TVBOX，
                // 使冷启动直接走聚合分支；只改类型，不动地址与启用状态。
                store.updateSubscriptionKind(id, if (kind == SubscriptionKind.TVBOX_JSON) "TVBOX" else "CMS")
            },
        )
    }

    single { PeerTubeProvider(http = get()) }

    single { ArchiveProvider(http = get()) }

    single {
        val store: WeftStore = get()
        ProviderHub(
            providers = listOf<VideoProvider>(
                // 顺序即首页源行 / 源管理 / 搜索源的统一顺序：高频、免配置的内置源在前，
                // 需用户自行添加地址、使用成本高的「播单 / 订阅」容器后置（2027-01-01 用户拍板）。
                // 默认开 B 站 / A 站 / PeerTube（免登录且国内实测可达，见 Entities.DEFAULT_ENABLED_PROVIDERS）。
                // 播单 / 订阅是用户自建容器，添加地址时由 SourcesViewModel 自动开启；
                // Internet Archive 国内持续超时，保留注册但默认关，在「源管理」打开后才接通。
                get<BiliProvider>(),
                get<AcFunProvider>(),
                get<PeerTubeProvider>(),
                get<ArchiveProvider>(),
                get<PlaylistProvider>(),
                get<SubscriptionProvider>(),
            ),
            enabledIds = { store.settings.value.enabledProviderIds },
        )
    }
}

/** 剧集的最小身份，够播放页算"下一集"就行。 */
data class PlayerEpisode(val id: String, val title: String)

/** 首页跳转需要的轻量上下文，避免把整个 MediaDetail 塞进导航状态。 */
data class PlayerRequest(
    val mediaId: MediaId,
    val episodeId: String?,
    /** 展示用标题（可能带分集名），播放页顶栏与落库都不用这个原始值。 */
    val title: String,
    val positionMs: Long = 0,
    /** 同一个媒体下的剧集顺序。为空表示这条内容没有"下一集"概念（如单集视频）。 */
    val episodes: List<PlayerEpisode> = emptyList(),
    /**
     * 落库用的片名：分集名不混进来。历史里存成「标题 · 正片」，
     * 首页「继续观看」卡片就会跟着脏。
     */
    val mediaTitle: String = title,
    /** 落库用的分集名；通用名（正片/播放…）视为"没有分集"。 */
    val episodeTitle: String? = null,
    /** 落库用的封面：没有它，「继续观看」卡片只能退回程序化海报。 */
    val coverUrl: String? = null,
    /**
     * 进入播放页时控制条是否默认展开。首次从详情播放为 true（展示按键说明与控件）；
     * 播放中按上下键「换台」会整体重建播放页，此时必须保持收起——否则重建后控制条误亮，
     * 再按上键会被状态机当成「进入控制条选择」而不是「切回上一个视频」，左右也变成移动按钮。
     */
    val startControlsVisible: Boolean = true,
    /** 是否在进入时弹一次按键说明 HUD；换台重建时不弹，避免盖掉「上一个/下一个」标题提示。 */
    val showKeyHint: Boolean = true,
    /**
     * 上下键换台的会话队列（含当前视频）与当前下标。
     *
     * 跨视频换台会整体重建播放页与 ViewModel，队列必须随请求带回来，否则新页面只用当前
     * 视频的相关推荐重置队列，按「上一个」永远越界、切不回刚看的视频。空列表表示首次进入，
     * 由 PlayerViewModel 拉相关推荐初始化。仅在内存总线流转，不进导航参数、无需序列化。
     */
    val queue: List<MediaItem> = emptyList(),
    val queueIndex: Int = 0,
    /**
     * 会话队列是当前详情 [episodes] 的投影（直播播单的频道表）：上下换台只在同一播放路由内
     * 换 episode，不导航到频道详情、不替换详情返回栈。否则换台会把播单两栏详情 pop 掉，
     * 播放页返回后落到单频道空详情，分组 / 滚动位置也一起丢失。跨作品相关推荐与连播保持
     * false，仍走 switchPlayer 重建「新详情 + 新播放」。
     */
    val inPlaceEpisodes: Boolean = false,
) {
    fun next(): PlayerRequest? {
        if (episodes.size < 2) return null
        val index = episodes.indexOfFirst { it.id == episodeId }
        if (index < 0) return null
        val next = episodes.getOrNull(index + 1) ?: return null
        val nextEpisode = next.title.trim()
        return copy(
            episodeId = next.id,
            // 自动连播也要保留片名，不能只剩「第 2 集」
            title = composeTitle(mediaTitle, nextEpisode),
            episodeTitle = nextEpisode.takeIf { !isGenericEpisodeTitle(it) },
            positionMs = 0,
        )
    }
}

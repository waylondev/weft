package dev.waylon.weft.tv.di

import dev.waylon.weft.ai.openai.AiConfig
import dev.waylon.weft.ai.openai.OpenAiCurator
import dev.waylon.weft.ai.openai.OpenAiIntentParser
import dev.waylon.weft.core.ai.Curator
import dev.waylon.weft.core.ai.IntentParser
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.composeTitle
import dev.waylon.weft.core.model.isGenericEpisodeTitle
import dev.waylon.weft.core.network.WeftHttp
import dev.waylon.weft.core.provider.ProviderHub
import dev.waylon.weft.core.provider.VideoProvider
import dev.waylon.weft.core.store.WeftStore
import dev.waylon.weft.core.provider.AccountProvider
import dev.waylon.weft.provider.acfun.AcFunProvider
import dev.waylon.weft.provider.bilibili.BiliProvider
import dev.waylon.weft.provider.playlist.PlaylistProvider
import dev.waylon.weft.provider.playlist.PlaylistRef
import okio.Path.Companion.toPath
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

val appModule = module {

    single { WeftHttp() }

    single {
        WeftStore(
            root = androidContext().filesDir.resolve("weft-store").absolutePath.toPath(),
            nowMs = { System.currentTimeMillis() },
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

    /**
     * 登录能力的注入点：宿主只认 [AccountProvider]，不认具体源。
     * 以后再加一个有账号的源，宿主这四个文件一行都不用改。
     */
    single<AccountProvider> {
        get<ProviderHub>().accounts().firstOrNull()?.second
            ?: error("没有支持登录的源——登录入口需要至少一个 AccountProvider")
    }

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
        ProviderHub(
            providers = listOf<VideoProvider>(
                // 真源只有三个：B 站（内容全、画质/弹幕/评论可用）、A 站（第二内容源，
                // 排行+搜索实测可用，弹幕接口未通所以不声明 DANMAKU）、用户自建播单。
                // 演示源、PeerTube 实例、Internet Archive 实测都不合格：
                // 前两者不稳定，archive 单次检索常要十几秒并把首屏一起拖慢，画质多为 480p。
                // 模块都还在，需要时一行装配即可加回。
                get<BiliProvider>(),
                get<AcFunProvider>(),
                get<PlaylistProvider>(),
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
     * 顶栏第二行的事实数字（播放量/弹幕数/在线人数），来自详情页。
     *
     * 上游没有"此刻多少人在看"这种实时数据：点播只有累计播放量，只有直播间才有在线人数。
     * 这里老老实实显示能拿到的那个，不编一个假的"正在观看"。
     */
    val stats: List<String> = emptyList(),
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

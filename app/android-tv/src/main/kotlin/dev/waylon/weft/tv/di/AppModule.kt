package dev.waylon.weft.tv.di

import dev.waylon.weft.ai.openai.AiConfig
import dev.waylon.weft.ai.openai.OpenAiIntentParser
import dev.waylon.weft.core.ai.IntentParser
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.network.WeftHttp
import dev.waylon.weft.core.provider.ProviderHub
import dev.waylon.weft.core.provider.VideoProvider
import dev.waylon.weft.core.store.WeftStore
import dev.waylon.weft.provider.archive.ArchiveProvider
import dev.waylon.weft.provider.bilibili.BiliProvider
import dev.waylon.weft.provider.demo.DemoProvider
import dev.waylon.weft.provider.peertube.PeerTubeProvider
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

    single { DemoProvider() }

    single { ArchiveProvider(http = get()) }

    single { PeerTubeProvider(http = get()) }

    single { BiliProvider(http = get()) }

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
                get<DemoProvider>(),
                get<BiliProvider>(),
                get<ArchiveProvider>(),
                get<PeerTubeProvider>(),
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
    val title: String,
    val positionMs: Long = 0,
    /** 同一个媒体下的剧集顺序。为空表示这条内容没有"下一集"概念（如单集视频）。 */
    val episodes: List<PlayerEpisode> = emptyList(),
) {
    fun next(): PlayerRequest? {
        if (episodes.size < 2) return null
        val index = episodes.indexOfFirst { it.id == episodeId }
        if (index < 0) return null
        val next = episodes.getOrNull(index + 1) ?: return null
        return copy(episodeId = next.id, title = next.title, positionMs = 0)
    }
}

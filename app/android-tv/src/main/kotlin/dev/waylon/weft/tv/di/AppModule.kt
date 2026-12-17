package dev.waylon.weft.tv.di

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

/** 首页跳转需要的轻量上下文，避免把整个 MediaDetail 塞进导航状态。 */
data class PlayerRequest(
    val mediaId: MediaId,
    val episodeId: String?,
    val title: String,
    val positionMs: Long = 0,
)

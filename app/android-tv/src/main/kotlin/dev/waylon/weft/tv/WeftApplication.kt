package dev.waylon.weft.tv

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import okio.Path.Companion.toOkioPath
import org.koin.android.ext.koin.androidContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin
import org.koin.dsl.module
import dev.waylon.weft.core.analytics.WeftAnalytics
import dev.waylon.weft.core.network.WeftHttp
import dev.waylon.weft.core.provider.ProviderHub
import dev.waylon.weft.core.store.WeftStore
import dev.waylon.weft.tv.analytics.AnalyticsBridge
import dev.waylon.weft.tv.di.appModule
import dev.waylon.weft.tv.diag.CrashCatcher
import dev.waylon.weft.tv.diag.DeviceProbe
import dev.waylon.weft.tv.diag.Diag
import dev.waylon.weft.tv.diag.DiagGate
import dev.waylon.weft.tv.diag.DiagServer
import dev.waylon.weft.tv.diag.LogTee
import dev.waylon.weft.tv.download.OfflineDownloads

class WeftApplication : Application(), SingletonImageLoader.Factory {

    override fun onCreate() {
        super.onCreate()

        // 诊断先于一切：后面任何一次请求、任何一次崩溃都要能被记录并回传。
        LogTee.install()
        CrashCatcher.install(this)
        Diag.log("boot", "进程启动 v${BuildConfig.VERSION_NAME}(${BuildConfig.VERSION_CODE})")
        // 接口与播放器共用的 UA 版本跟随实际打包版本（common 层无法读 BuildConfig）。
        WeftHttp.USER_AGENT = "Weft/${BuildConfig.VERSION_NAME} (Android TV)"
        DeviceProbe.collect(this)
        // 正式包默认不起 8388：那是无鉴权的局域网只读诊断页，属于攻击面而不是功能。
        // debug 包默认开（BuildConfig.DEBUG），正式包要在「设置 · 诊断」里主动打开。
        if (DiagGate.enabled(this)) DiagServer.start()

        startKoin {
            androidContext(this@WeftApplication)
            modules(appModule)
        }

        // 离线缓存的索引就在本地，跟登录态一起在首屏之前就绪：进详情页就能看到"已缓存"
        runCatching {
            OfflineDownloads.init(
                context = this,
                hub = GlobalContext.get().get<ProviderHub>(),
                store = GlobalContext.get().get<WeftStore>(),
            )
        }.onFailure { Diag.log("download", "离线缓存初始化失败: ${it.message}") }

        // 本机使用记录 / 画像：独立模块，只读订阅本地统一层，默认仅存本机、无网络上报；
        // 初始化失败只记诊断，绝不影响播放与主流程。
        runCatching {
            WeftAnalytics.init(this)
            AnalyticsBridge.start(GlobalContext.get().get<WeftStore>())
        }.onFailure { Diag.log("analytics", "使用记录初始化失败: ${it.message}") }

        // 登录态要在首屏详情页之前就生效，否则用户会先看到一次 720P 再"变好"
        CoroutineScope(Dispatchers.IO).launch {
            runCatching {
                val store = GlobalContext.get().get<WeftStore>()
                val hub = GlobalContext.get().get<ProviderHub>()
                store.load()
                // 只问"有哪些源能登录"，不问"哪个源叫 bili"：加源不用改这里。
                hub.accounts().forEach { (id, account) ->
                    store.settings.value.providerSessions[id]?.takeIf { it.isNotBlank() }?.let { saved ->
                        account.restoreSession(saved)
                        Diag.log("auth", "启动时恢复登录态 source=$id")
                    }
                    // csrf 之类被源内部补全后必须落盘，否则下次冷启动又用回旧的一次
                    account.onSessionRefreshed { fresh ->
                        CoroutineScope(Dispatchers.IO).launch {
                            runCatching { store.setProviderSession(id, fresh) }
                            Diag.log("auth", "凭证已刷新并落盘 source=$id")
                        }
                    }
                }
            }
        }
    }

    /** 统一图片加载：磁盘缓存 64MB，封面在弱网下也能秒开上一次看过的内容。 */
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory()) }
            .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.25).build() }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache").toOkioPath())
                    .maxSizeBytes(64L * 1024 * 1024)
                    .build()
            }
            .crossfade(true)
            .build()
}

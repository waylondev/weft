package dev.waylon.weft.tv.player

import dev.waylon.weft.core.network.WeftHttp
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

/**
 * 全应用共用的流媒体 HTTP 客户端。
 *
 * 每个视频都 new 一个 OkHttpClient 等于每次换集都丢掉连接池、重建线程池和 TLS 会话——
 * 连续追剧时这部分开销会直接体现在"下一集多等一秒"。这里做成单例，
 * 超时按流媒体场景放宽（起播请求可能要等服务端切片），但不设无限等待。
 * User-Agent 与接口请求共用 [WeftHttp.USER_AGENT]：两个 UA 会让站点把播放请求当成另一个客户端。
 */
internal object StreamingClient {
    val INSTANCE: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()
}

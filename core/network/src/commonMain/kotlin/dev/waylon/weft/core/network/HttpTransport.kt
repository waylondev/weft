package dev.waylon.weft.core.network

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.content.ByteArrayContent
import io.ktor.client.statement.readRawBytes
import kotlinx.coroutines.CancellationException

/**
 * 一次出网请求的最小描述。provider 只能经由 [HttpTransport] 出网。
 *
 * [method] 与 [body] 只为极少数需要 POST 的能力存在（AI 助手的对话接口）。
 * 视频源一律 GET：B 站/PeerTube/archive 的公开接口没有必须 POST 的。
 */
data class TransportRequest(
    val url: String,
    val headers: Map<String, String>,
    val timeoutMs: Long,
    val method: String = "GET",
    val body: ByteArray? = null,
)

/** 一次出网响应的最小描述：只要状态码、响应头和原始字节。 */
data class TransportResponse(
    val status: Int,
    val bytes: ByteArray,
    val headers: Map<String, String> = emptyMap(),
) {
    /** 文本响应。非 UTF-8 的老页面会得到替换字符，但真正需要原样字节的调用方走 [bytes]。 */
    val body: String get() = bytes.decodeToString()
}

/**
 * 出网传输层。
 *
 * 把"怎么发请求"和"怎么解释响应"拆开，是为了让状态码 → [dev.waylon.weft.core.model.ProviderError]
 * 的翻译能被测试覆盖：这层翻译错了，用户看到的就是一句没有信息量的「加载失败」，
 * 而它本身不需要真实网络也能验证。
 */
interface HttpTransport {
    suspend fun execute(request: TransportRequest): TransportResponse

    fun close() {}
}

/** 生产环境实现：ktor + OkHttp。整个应用共用一份 [HttpClient]。 */
class KtorTransport(
    private val client: HttpClient = defaultClient(),
) : HttpTransport {

    override suspend fun execute(request: TransportRequest): TransportResponse {
        val response = client.request(request.url) {
            method = HttpMethod.parse(request.method)
            timeout { requestTimeoutMillis = request.timeoutMs }
            // 默认 UA 只在请求没自带时兜底。provider 显式给的 UA 必须真正生效：
            // Ktor 的 header() 是追加，若这里无条件先设、再 append 请求里的同名 UA，
            // 会发出两个 User-Agent；上游（实测 A 站）取第一个 TV UA，把桌面版页面降级成
            // 只含第 1 个分 P 地址的 SEO 版，多 P 视频的 P2/P3 全部无法播放。
            val hasUserAgent = request.headers.keys
                .any { it.equals("User-Agent", ignoreCase = true) }
            if (!hasUserAgent) header("User-Agent", WeftHttp.USER_AGENT)
            // Content-Type 必须由 body 自己带，不能靠这里写死：
            // 写死的后果是表单请求也被当成 JSON 发出去，B 站那边读不到 csrf 字段，
            // 于是点赞/收藏一律返回「-111 CSRF 校验失败」——用户看到的却是"我明明登录着"。
            val contentType = request.headers.entries
                .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
                ?.value
                ?.let { runCatching { ContentType.parse(it) }.getOrNull() }
                ?: ContentType.Application.Json
            request.headers.forEach { (key, value) ->
                if (!key.equals("Content-Type", ignoreCase = true)) header(key, value)
            }
            request.body?.let { bytes ->
                setBody(ByteArrayContent(bytes, contentType))
            }
        }
        val headers = response.headers.entries().associate { it.key to it.value.joinToString(",") }
        return TransportResponse(
            status = response.status.value,
            bytes = response.readRawBytes(),
            headers = headers,
        )
    }

    override fun close() = client.close()

    companion object {
        private fun defaultClient(): HttpClient = HttpClient(OkHttp) {
            expectSuccess = false
            followRedirects = true
            install(HttpTimeout) {
                requestTimeoutMillis = 10_000
                connectTimeoutMillis = 6_000
                socketTimeoutMillis = 10_000
            }
        }
    }
}

/** 供调用方判断"这次失败是不是重试就能好"时复用，避免各处自己捕获 CancellationException 时的疏漏。 */
internal fun Throwable.isCancellation(): Boolean = this is CancellationException

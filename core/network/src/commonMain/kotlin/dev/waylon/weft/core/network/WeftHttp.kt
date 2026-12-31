package dev.waylon.weft.core.network

import co.touchlab.kermit.Logger
import dev.waylon.weft.core.model.ProviderError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlin.concurrent.Volatile
import kotlinx.serialization.json.Json

/** 文本响应 + 响应头。[header] 大小写不敏感，因为各引擎对头名的规范化并不统一。 */
data class TextResponse(val body: String, val headers: Map<String, String> = emptyMap()) {
    fun header(name: String): String? = headers[name]
        ?: headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
}

/**
 * 唯一出网点。provider 不允许自己 new HttpClient。
 *
 * 设计取舍：
 * - 出网动作交给 [HttpTransport]，这里只负责"解释响应"：状态码翻译、重试、解析失败归一。
 *   这样状态码 → [ProviderError] 的映射不用真实网络就能测（见 `WeftHttpTest`）。
 * - 手动 decode，不用 ContentNegotiation 的自动 body<T>，因为要在解析前读到原始文本，
 *   上游变更时能打日志而不是抛一个无上下文的序列化异常。
 * - 重试只针对 5xx 与 IO 异常，且只重试一次，避免被限流放大。
 */
class WeftHttp(
    private val transport: HttpTransport = KtorTransport(),
    val json: Json = WeftJson.instance,
) {

    suspend fun getText(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Long = 8_000,
        retries: Int = 1,
    ): String = fetch(url, headers, timeoutMs, retries).decodeToString()

    /**
     * 需要响应头的 GET（扫码登录：登录凭证既可能出现在 body 的 url 里，也可能在 Set-Cookie 里）。
     * body 与 headers 一起返回，状态码翻译与重试规则与 [getText] 完全一致。
     */
    suspend fun getTextWithHeaders(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Long = 8_000,
        retries: Int = 1,
    ): TextResponse {
        val response = execute(url, headers, timeoutMs, retries)
        return TextResponse(body = response.bytes.decodeToString(), headers = response.headers)
    }

    /**
     * 二进制响应（弹幕分段这类 protobuf 接口）。
     * 与 [getText] 共用同一套状态码翻译与重试，只是不做解码。
     */
    suspend fun getBytes(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Long = 8_000,
        retries: Int = 1,
    ): ByteArray = fetch(url, headers, timeoutMs, retries)

    /**
     * POST 一段 JSON 并读回文本（AI 助手的对话接口）。
     *
     * 不走 [fetch] 的重试：这类请求重试的代价是"重复计费 + 更长的等待"，
     * 而调用方（AI 入口）本来就只给 1.5 秒，超时后必须立刻降级到关键词搜索。
     */
    suspend fun postJson(
        url: String,
        body: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Long = 8_000,
    ): String {
        val response = transport.execute(
            TransportRequest(
                url = url,
                headers = headers + ("Content-Type" to "application/json"),
                timeoutMs = timeoutMs,
                method = "POST",
                body = body.encodeToByteArray(),
            ),
        )
        val status = response.status
        if (status !in 200..204) {
            val hint = when (status) {
                401, 403 -> "密钥无效或无权限"
                404 -> "接口地址不存在"
                429 -> "请求过于频繁"
                else -> "HTTP $status"
            }
            throw ProviderError.UpstreamChanged("$hint（$url）")
        }
        return response.bytes.decodeToString()
    }

    /** 表单 POST（`application/x-www-form-urlencoded`）：换登录凭证这类 OAuth 端点只吃这一种。 */
    suspend fun postForm(
        url: String,
        body: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Long = 8_000,
    ): String {
        val response = transport.execute(
            TransportRequest(
                url = url,
                headers = headers + ("Content-Type" to "application/x-www-form-urlencoded"),
                timeoutMs = timeoutMs,
                method = "POST",
                body = body.encodeToByteArray(),
            ),
        )
        if (response.status !in 200..204) {
            throw ProviderError.Network("HTTP ${response.status} $url")
        }
        return response.body
    }

    private suspend fun fetch(
        url: String,
        headers: Map<String, String>,
        timeoutMs: Long,
        retries: Int,
    ): ByteArray = execute(url, headers, timeoutMs, retries).bytes

    private suspend fun execute(
        url: String,
        headers: Map<String, String>,
        timeoutMs: Long,
        retries: Int,
    ): TransportResponse {
        var attempt = 0
        var lastError: Throwable? = null
        while (attempt <= retries) {
            try {
                val response = transport.execute(TransportRequest(url, headers, timeoutMs))
                val status = response.status
                when {
                    status in 200..204 -> return response
                    status == 401 || status == 403 ->
                        throw ProviderError.AuthRequired("HTTP $status $url")
                    status == 404 -> throw ProviderError.NotFound("HTTP 404 $url")
                    status == 429 -> throw ProviderError.RateLimited(
                        retryAfterMs = response.headers["Retry-After"]?.toLongOrNull()?.times(1000),
                        message = "HTTP 429 $url",
                    )
                    status >= 500 -> {
                        if (attempt < retries) {
                            lastError = ProviderError.Network("HTTP $status $url")
                            attempt++
                            delay(300L * attempt)
                        } else {
                            throw ProviderError.Network("HTTP $status $url")
                        }
                    }
                    else -> throw ProviderError.UpstreamChanged("HTTP $status $url")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ProviderError) {
                throw e
            } catch (e: Throwable) {
                lastError = e
                if (attempt >= retries) {
                    throw ProviderError.Network("请求失败 $url", e)
                }
                attempt++
                delay(300L * attempt)
            }
        }
        throw ProviderError.Network("请求失败 $url", lastError)
    }

    suspend inline fun <reified T> getJson(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Long = 8_000,
    ): T {
        val text = getText(url, headers, timeoutMs)
        return try {
            json.decodeFromString<T>(text)
        } catch (e: Throwable) {
            Logger.withTag("WeftHttp").e(e) {
                "解析失败 ${Sanitize.url(url)}: ${Sanitize.text(text.take(400))}"
            }
            throw ProviderError.UpstreamChanged("响应结构变化 $url")
        }
    }

    fun close() = transport.close()

    companion object {
        /**
         * 统一的 User-Agent。播放器与接口请求必须一致，否则 B 站这类站点会当作两个客户端。
         *
         * common 层拿不到 BuildConfig，这里的字面量只作单测/JVM 兜底；Android 宿主在
         * WeftApplication.onCreate 用真实 versionName 覆盖，避免 UA 版本与打包版本长期脱节。
         */
        @Volatile
        var USER_AGENT: String = "Weft/0.14 (Android TV)"
    }
}

object WeftJson {
    val instance: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
        encodeDefaults = true
    }
}

package dev.waylon.weft.core.network

import co.touchlab.kermit.Logger
import dev.waylon.weft.core.model.ProviderError
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json

/**
 * 唯一出网点。provider 不允许自己 new HttpClient。
 *
 * 设计取舍：
 * - 手动 decode，不用 ContentNegotiation 的自动 body<T>，因为要在解析前读到原始文本，
 *   上游变更时能打日志而不是抛一个无上下文的序列化异常。
 * - 重试只针对 5xx 与 IO 异常，且只重试一次，避免被限流放大。
 */
class WeftHttp(
    private val client: HttpClient = defaultClient(),
    val json: Json = WeftJson.instance,
) {

    suspend fun getText(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Long = 8_000,
        retries: Int = 1,
    ): String {
        var attempt = 0
        var lastError: Throwable? = null
        while (attempt <= retries) {
            try {
                val response = client.get(url) {
                    timeout { requestTimeoutMillis = timeoutMs }
                    header("User-Agent", USER_AGENT)
                    headers.forEach { (k, v) -> header(k, v) }
                }
                when (val status = response.status) {
                    in HttpStatusCode.OK..HttpStatusCode.NoContent -> return response.bodyAsText()
                    HttpStatusCode.Unauthorized, HttpStatusCode.Forbidden ->
                        throw ProviderError.AuthRequired("HTTP ${status.value} $url")
                    HttpStatusCode.NotFound -> throw ProviderError.NotFound("HTTP 404 $url")
                    HttpStatusCode.TooManyRequests ->
                        throw ProviderError.RateLimited(
                            retryAfterMs = response.headers["Retry-After"]?.toLongOrNull()?.times(1000),
                            message = "HTTP 429 $url",
                        )
                    else -> {
                        if (status.value >= 500 && attempt < retries) {
                            lastError = ProviderError.Network("HTTP ${status.value} $url")
                            attempt++
                            delay(300L * attempt)
                            continue
                        }
                        throw ProviderError.UpstreamChanged("HTTP ${status.value} $url")
                    }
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
            Logger.withTag("WeftHttp").e(e) { "解析失败 $url: ${text.take(400)}" }
            throw ProviderError.UpstreamChanged("响应结构变化 $url")
        }
    }

    fun close() = client.close()

    companion object {
        const val USER_AGENT = "Weft/0.1 (Android TV)"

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

object WeftJson {
    val instance: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
        encodeDefaults = true
    }
}

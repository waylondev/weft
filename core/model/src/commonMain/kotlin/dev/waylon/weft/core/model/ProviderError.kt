package dev.waylon.weft.core.model

/**
 * 错误是封闭集合：UI 只按类型给出提示与动作，不解析 message。
 * message 仅用于日志，可直接透传上游原文。
 */
sealed class ProviderError(message: String, cause: Throwable? = null) : Exception(message, cause) {

    class AuthRequired(message: String = "需要登录") : ProviderError(message)

    class RegionBlocked(message: String = "区域受限") : ProviderError(message)

    class RateLimited(val retryAfterMs: Long? = null, message: String = "请求过于频繁") :
        ProviderError(message)

    class NotFound(message: String = "内容不存在") : ProviderError(message)

    class UpstreamChanged(message: String = "上游接口已变更") : ProviderError(message)

    class Network(message: String = "网络异常", cause: Throwable? = null) : ProviderError(message, cause)

    class Timeout(message: String = "请求超时") : ProviderError(message)

    class Unsupported(message: String = "不支持的请求") : ProviderError(message)
}

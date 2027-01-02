package dev.waylon.weft.core.model

/**
 * 错误是封闭集合：UI 只按类型给出提示与动作，不解析 message。
 * message 仅用于日志，可直接透传上游原文。
 */
sealed class ProviderError(
    message: String,
    cause: Throwable? = null,
    /**
     * 可直接展示给用户的中文引导（例如「这条订阅里没有可播放的站点，已跳过 N 个爬虫站点」）。
     *
     * 它与仅用于日志、可能含上游原文 / URL / 内部 id 的 [message] 严格分离：默认 null，
     * UI 一律回退 [ContentMessages] 的统一文案；只有 provider 明确构造、确认不含技术细节的
     * 引导才填写，避免把异常原文透给用户（见 ContentStateTest 的不泄漏约定）。
     */
    val userMessage: String? = null,
) : Exception(message, cause) {

    class AuthRequired(message: String = "需要登录") : ProviderError(message)

    class RegionBlocked(message: String = "区域受限") : ProviderError(message)

    class RateLimited(val retryAfterMs: Long? = null, message: String = "请求过于频繁") :
        ProviderError(message)

    class NotFound(message: String = "内容不存在") : ProviderError(message)

    class UpstreamChanged(
        message: String = "上游接口已变更",
        userMessage: String? = null,
    ) : ProviderError(message, userMessage = userMessage)

    class Network(
        message: String = "网络异常",
        cause: Throwable? = null,
        userMessage: String? = null,
    ) : ProviderError(message, cause, userMessage)

    class Timeout(message: String = "请求超时", userMessage: String? = null) :
        ProviderError(message, userMessage = userMessage)

    class Unsupported(message: String = "不支持的请求", userMessage: String? = null) :
        ProviderError(message, userMessage = userMessage)
}

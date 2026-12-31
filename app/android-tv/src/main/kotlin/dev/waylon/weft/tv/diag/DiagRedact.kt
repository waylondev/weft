package dev.waylon.weft.tv.diag

/**
 * 诊断事件 / 文件导出 / 8388 诊断端口的统一脱敏。
 *
 * 诊断包会被导出并交给开发者排查，日志里可能混入带凭证的 URL（B 站登录、订阅源 token、
 * 自建接口 key）与 Authorization / Cookie 头。在事件入环前集中打码，可同时覆盖三个出口：
 * 屏幕报告 [Diag.report]、文件导出 [Diag.export]、诊断 HTTP 端口（都读同一份事件环）。
 *
 * 只剥凭证，不破坏排查所需的业务标识：视频 id（`bili:BV...`）、`bvid/cid/page` 等普通
 * query 参数与中文日志原样保留。
 */
internal object DiagRedact {

    // https://user:pass@host —— 剥掉 URL userinfo。
    private val userInfo = Regex("""(?i)(https?://)[^/@\s]+@""")

    // URL query 里的敏感参数：必须带 `?` 或 `&` 前缀，避免误伤焦点日志的 “key=bili:…”。
    private val sensitiveQuery = Regex(
        """(?i)([?&](?:access_token|refresh_token|id_token|token|sessdata|bili_jct|sid|""" +
            """cookie|authorization|auth|secret|password|passwd|pwd|sign|signature|ticket|jwt|""" +
            """api_key|apikey|appkey|key)=)[^&\s"']*""",
    )

    // Authorization 头：`Authorization: Bearer <jwt>` 或 `Authorization: <token>`，
    // 显式吃掉可选的 Bearer 前缀与后续 token（token 自身可能含空格分隔的 scheme）。
    private val authHeader = Regex(
        """(?i)\bauthorization\s*[:=]\s*(?:Bearer\s+)?[^\s,;]+""",
    )

    // Cookie 头值通常是分号分隔的一整串，日志里一般单独成段，到行尾整体打码。
    private val cookieHeader = Regex("""(?i)\bcookie\s*[:=]\s*.+""")

    // 裸的凭证键值（不一定在 URL 中，也没有 `?&` 前缀）。刻意不含裸 `key=`，
    // 因为焦点诊断日志的 `restore request key=bili:…` 是关键排查信息，不能被打码。
    private val bareCredential = Regex(
        """(?i)\b(sessdata|bili_jct|access_token|refresh_token|id_token|password|passwd|secret|""" +
            """api_key|apikey|appkey|token)=([^\s&"'}]+)""",
    )

    fun redact(input: String): String {
        if (input.isEmpty()) return input
        var out = input
        out = userInfo.replace(out, "$1***@")
        out = authHeader.replace(out, "Authorization: ***")
        out = cookieHeader.replace(out, "Cookie: ***")
        out = sensitiveQuery.replace(out, "$1***")
        out = bareCredential.replace(out, "$1=***")
        return out
    }
}

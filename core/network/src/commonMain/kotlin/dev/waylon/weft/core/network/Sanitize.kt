package dev.waylon.weft.core.network

/**
 * 日志与错误文案的脱敏工具（见 AGENTS.md §4.4）。
 *
 * 排错仍需知道「是哪个接口坏了」，所以保留 scheme/host/path 与参数名，
 * 删掉 userinfo（`user:pass@`），把查询参数值一律换成 `***`，并丢弃 fragment
 * （OAuth 等令牌常放在 `#access_token=` 里）。
 *
 * 纯 Kotlin、无平台依赖，可在 commonTest 固定行为。
 */
object Sanitize {

    private val URL_PATTERN = Regex("""https?://[^\s"'<>（）()，。；、\]]+""")

    /**
     * `https://u:p@host.com/path?token=abc&pn=1` →
     * `https://host.com/path?token=***&pn=***`
     */
    fun url(raw: String): String {
        val withoutFragment = raw.substringBefore('#')
        val queryStart = withoutFragment.indexOf('?')
        val base = if (queryStart >= 0) withoutFragment.substring(0, queryStart) else withoutFragment
        val query = if (queryStart >= 0) withoutFragment.substring(queryStart + 1) else ""

        val schemeEnd = base.indexOf("://")
        val safeBase = if (schemeEnd >= 0) {
            val authorityAndPath = base.substring(schemeEnd + 3)
            // 只去掉 authority 里的 userinfo；路径里出现 @ 不算。
            val pathStart = authorityAndPath.indexOf('/')
            val authority = if (pathStart >= 0) authorityAndPath.substring(0, pathStart) else authorityAndPath
            val path = if (pathStart >= 0) authorityAndPath.substring(pathStart) else ""
            val host = authority.substringAfterLast('@')
            base.substring(0, schemeEnd + 3) + host + path
        } else {
            base
        }

        if (query.isEmpty()) return safeBase
        val keys = query.split('&')
            .map { it.substringBefore('=') }
            .filter { it.isNotEmpty() }
        if (keys.isEmpty()) return safeBase
        return safeBase + "?" + keys.joinToString("&") { "$it=***" }
    }

    /** 把一段文本中出现的每个 URL 都替换成脱敏形式，其余内容原样保留。 */
    fun text(input: String): String =
        if (input.contains("http://") || input.contains("https://")) {
            URL_PATTERN.replace(input) { url(it.value) }
        } else {
            input
        }
}

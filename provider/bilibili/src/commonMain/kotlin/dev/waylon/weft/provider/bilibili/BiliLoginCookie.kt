package dev.waylon.weft.provider.bilibili

/**
 * 扫码确认后，把登录凭证从上游的几种可能载体里抠出来。
 *
 * 为什么单独成对象：B 站这套登录返回过至少三种形态——
 * 1. `data.url` 是 `crossDomain?SESSDATA=…&bili_jct=…&DedeUserID=…`（老网页端，最常见）
 * 2. 凭证改成通过响应头 `Set-Cookie` 下发（有客户端已经在用）
 * 3. `data.url` 为空、只给 `refresh_token`（新接口字段）
 *
 * 只认第一种的话，第二种/第三种情况下就会「手机确认成功、电视说没拿到凭证」。
 * 这里把三种都解析出来，且都是纯函数，可以离线单测。
 */
internal object BiliLoginCookie {

    /** Set-Cookie 里我们真正需要的字段。SESSDATA 是唯一必需项。 */
    private val NEEDED = listOf("SESSDATA", "bili_jct", "DedeUserID")

    /** `crossDomain?...` 形态。 */
    fun fromCrossDomain(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val query = url.substringAfter('?', "")
        if (query.isBlank()) return null
        val pairs = query.split('&').mapNotNull { part ->
            val index = part.indexOf('=')
            if (index <= 0) null else part.substring(0, index) to percentDecode(part.substring(index + 1))
        }.toMap()
        return build(pairs)
    }

    /**
     * `Set-Cookie: SESSDATA=xxx; Path=/; Domain=.bilibili.com; Expires=…` 形态。
     *
     * 多个 cookie 在同一个头里被逗号拼在一起，所以不能用逗号切分（Expires 里就有逗号），
     * 直接按 `name=value` 正则捞我们认识的三个字段。
     */
    fun fromSetCookie(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val pairs = NEEDED.mapNotNull { name ->
            val match = Regex("(?:^|[;,\\s])${Regex.escape(name)}=([^;,\\s]+)").find(raw)
            match?.groupValues?.get(1)?.takeIf { it.isNotBlank() }?.let { name to percentDecode(it) }
        }.toMap()
        return build(pairs)
    }

    /**
     * `refresh_token` → 官方 oauth2 refresh 接口换 cookie。
     * 这条是网络动作，放在 api 层做，这里只负责把 `cookie_info.cookies` 数组拼成 Cookie 头。
     */
    fun fromCookieList(pairs: List<Pair<String, String>>): String? = build(pairs.toMap())

    private fun build(pairs: Map<String, String>): String? {
        val sess = pairs["SESSDATA"]?.takeIf { it.isNotBlank() } ?: return null
        return buildString {
            append("SESSDATA=").append(sess)
            pairs["bili_jct"]?.takeIf { it.isNotBlank() }?.let { append("; bili_jct=").append(it) }
            pairs["DedeUserID"]?.takeIf { it.isNotBlank() }?.let { append("; DedeUserID=").append(it) }
        }
    }

    /** 从一整串 Cookie / Set-Cookie 里取某个字段的值（补 bili_jct 时用）。 */
    fun valueOf(raw: String?, name: String): String? {
        if (raw.isNullOrBlank()) return null
        val match = Regex("(?:^|[;,\\s])${Regex.escape(name)}=([^;,\\s]+)").find(raw) ?: return null
        return match.groupValues.getOrNull(1)?.takeIf { it.isNotBlank() }?.let(::percentDecode)
    }

    fun percentDecode(raw: String): String {
        if (!raw.contains('%')) return raw
        val out = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c == '%' && i + 2 < raw.length) {
                val hex = raw.substring(i + 1, i + 3).toIntOrNull(16)
                if (hex != null) {
                    out.append(hex.toChar())
                    i += 3
                    continue
                }
            }
            out.append(c)
            i++
        }
        return out.toString()
    }
}

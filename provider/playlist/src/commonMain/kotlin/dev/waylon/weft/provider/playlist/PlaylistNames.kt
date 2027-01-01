package dev.waylon.weft.provider.playlist

/**
 * 播单展示名的统一口径（首页卡片、播放详情标题、源管理列表共用，避免各处各写一套）。
 *
 * - 用户起过名（非空且不是直接粘贴的 URL）：原样使用，绝不覆盖；
 * - 未命名（添加时 name 存空串）或名字本身是 URL：优先按地址里的文件名推断一个可读名
 *   （iptv-org 的 `countries/cn.m3u` → 中国频道、`index.m3u` → 全球频道、`Free-TV.m3u` → Free-TV），
 *   推断不出再退回主机名，最后兜底「播单」。
 *
 * 只做纯字符串处理，保持 commonMain 可用（不依赖 java.net.URI）。
 */
object PlaylistNames {

    private val FILE_NAMES: Map<String, String> = mapOf(
        "cn" to "中国频道",
        "china" to "中国频道",
        "chn" to "中国频道",
        "cn-index" to "中国频道",
        "index" to "全球频道",
        "global" to "全球频道",
        "world" to "全球频道",
        "all" to "全球频道",
        "international" to "全球频道",
        "intl" to "全球频道",
        "worldwide" to "全球频道",
        "us" to "美国频道",
        "usa" to "美国频道",
        "united-states" to "美国频道",
        "hk" to "香港频道",
        "hongkong" to "香港频道",
        "hong-kong" to "香港频道",
        "tw" to "台湾频道",
        "taiwan" to "台湾频道",
        "free-tv" to "Free-TV",
        "freetv" to "Free-TV",
        "free_tv" to "Free-TV",
        "free" to "Free-TV",
    )

    fun displayName(name: String?, url: String?): String {
        val raw = name?.trim().orEmpty()
        val looksLikeUrl = raw.contains("://") ||
            raw.startsWith("www.") ||
            (raw.contains('.') && raw.contains('/'))
        // 用户自定义名优先；空名或把 URL 当名字时才走推断。
        if (raw.isNotEmpty() && !looksLikeUrl) return raw

        val primary = url?.trim().orEmpty().ifBlank { raw }
        return inferredFromUrl(primary)
            ?: inferredFromUrl(raw)
            ?: hostOf(primary)
            ?: hostOf(raw)
            ?: "播单"
    }

    /**
     * 从 URL 路径推断中文名：先看最后一段文件名（`countries/cn.m3u` → 中国频道）；
     * 文件名是 `playlist.m3u8` 这类通用名时，再从近到远看目录段
     * （`Free-TV/IPTV/playlist.m3u8` → Free-TV）。不认识的段返回 null（不编造）。
     */
    fun inferredFromUrl(value: String?): String? {
        if (value.isNullOrBlank()) return null
        val path = value.substringAfter("://", value)
            .substringBefore('?')
            .substringBefore('#')
        val segments = path.trim('/').split('/').filter { it.isNotBlank() }
        if (segments.isEmpty()) return null

        lookupSegment(segments.last())?.let { return it }
        // 文件名没命中（常是 playlist/index 之类）时，回退到最近的目录段。
        for (segment in segments.dropLast(1).asReversed()) {
            lookupSegment(segment)?.let { return it }
        }
        return null
    }

    private fun lookupSegment(segment: String): String? {
        // 只去掉最后一段扩展名（.m3u / .m3u8 / .txt / .json 等），保留名字里的点。
        val base = segment.substringBeforeLast('.', segment).trim()
        if (base.isBlank()) return null
        val key = base.lowercase().replace(' ', '-').replace('_', '-')
        return FILE_NAMES[key]
    }

    fun hostOf(value: String?): String? {
        if (value.isNullOrBlank()) return null
        val host = value.substringAfter("://", value)
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
            .removePrefix("www.")
            .trim()
        return host.takeIf { it.isNotBlank() && '.' in it }
    }
}

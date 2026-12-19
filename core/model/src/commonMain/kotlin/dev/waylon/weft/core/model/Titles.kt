package dev.waylon.weft.core.model

/**
 * 单片内容里那些"没有信息量"的条目标题。
 *
 * B 站投稿、部分归档源会把唯一一集叫「正片」/「播放」；把它拼到标题上会变成
 * 「一口气跳完 2026 年热门舞蹈！ · 正片」，纯噪音。
 */
val GENERIC_EPISODE_TITLES = setOf("正片", "播放", "默认", "正片 1", "1")

fun isGenericEpisodeTitle(title: String?): Boolean {
    val t = title?.trim() ?: return true
    return t.isEmpty() || t in GENERIC_EPISODE_TITLES
}

/**
 * 媒体标题 + 分集标题 → 展示标题。分集是通用名、和媒体同名、或为空时不拼。
 */
fun composeTitle(mediaTitle: String?, episodeTitle: String?): String {
    val media = mediaTitle?.trim().orEmpty()
    val ep = episodeTitle?.trim()
    return when {
        media.isEmpty() -> ep.orEmpty()
        isGenericEpisodeTitle(ep) -> media
        ep.equals(media, ignoreCase = true) -> media
        else -> "$media · $ep"
    }
}

/**
 * 抹掉历史数据里被拼进标题的通用分集名（旧版本写成「标题 · 正片」）。
 * 只处理结尾那一段，中间出现的「·」不动。
 */
fun stripGenericEpisodeSuffix(raw: String): String {
    val t = raw.trim()
    val idx = t.lastIndexOf(" · ")
    if (idx <= 0) return t
    return if (isGenericEpisodeTitle(t.substring(idx + 3))) t.substring(0, idx).trim() else t
}

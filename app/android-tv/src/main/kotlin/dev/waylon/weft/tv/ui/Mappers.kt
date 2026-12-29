package dev.waylon.weft.tv.ui

import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.model.isGenericEpisodeTitle
import dev.waylon.weft.core.model.stripGenericEpisodeSuffix
import dev.waylon.weft.core.store.FavoriteEntry
import dev.waylon.weft.core.store.HistoryEntry

/** 播放器/历史卡片统一用的干净片名（抹掉旧数据里的「· 正片」）。 */
internal fun cleanMediaTitle(raw: String): String = stripGenericEpisodeSuffix(raw)

fun HistoryEntry.toMediaItem(): MediaItem = MediaItem(
    id = MediaId(providerId, mediaId),
    title = cleanMediaTitle(title),
    subtitle = episodeTitle?.takeIf { !isGenericEpisodeTitle(it) }?.trim(),
    posterUrl = posterUrl,
    backdropUrl = posterUrl,
    progress = progress,
    live = isLive,
    durationMs = durationMs.takeIf { it > 0 },
    episodeId = episodeId,
)

fun FavoriteEntry.toMediaItem(): MediaItem = MediaItem(
    id = MediaId(providerId, mediaId),
    title = title,
    posterUrl = posterUrl,
    backdropUrl = posterUrl,
    year = year,
    author = author,
    publishedAt = publishedAt,
    views = views,
    durationMs = durationMs?.takeIf { it > 0 },
    // 角标由 MineViewModel 按来源填短名；这里不再写死「收藏」，分区标题已经说明这是本机收藏。
)

fun MediaItem.toHistoryEntry(positionMs: Long = 0, durationMs: Long = 0, episodeId: String? = null, episodeTitle: String? = null): HistoryEntry =
    HistoryEntry(
        providerId = id.providerId,
        mediaId = id.value,
        title = title,
        posterUrl = posterUrl,
        episodeId = episodeId,
        episodeTitle = episodeTitle,
        positionMs = positionMs,
        durationMs = durationMs,
        isLive = live,
    )

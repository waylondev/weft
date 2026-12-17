package dev.waylon.weft.tv.ui

import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.store.FavoriteEntry
import dev.waylon.weft.core.store.HistoryEntry

fun HistoryEntry.toMediaItem(): MediaItem = MediaItem(
    id = MediaId(providerId, mediaId),
    title = title,
    subtitle = episodeTitle ?: "继续观看",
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
    badge = "收藏",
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

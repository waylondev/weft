package dev.waylon.weft.tv.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.store.WeftStore
import dev.waylon.weft.tv.download.DownloadEntry
import dev.waylon.weft.tv.download.OfflineDownloads
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class MineViewModel(private val store: WeftStore) : ViewModel() {

    data class UiState(
        val favorites: List<MediaItem> = emptyList(),
        val history: List<MediaItem> = emptyList(),
    )

    val state: StateFlow<UiState> = combine(store.favorites, store.history) { favorites, history ->
        UiState(
            favorites = favorites.map { it.toMediaItem() },
            history = history.map { it.toMediaItem() },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState())

    /** 离线缓存清单：独立于数据库，直接订阅仓库。 */
    val downloads: StateFlow<List<DownloadEntry>> get() = OfflineDownloads.items

    fun removeDownload(entry: DownloadEntry) = OfflineDownloads.remove(entry.key)

    init {
        viewModelScope.launch { store.load() }
    }

    fun clearHistory() = viewModelScope.launch { store.clearHistory() }

    fun removeHistory(item: MediaItem) =
        viewModelScope.launch { store.removeHistory(item.id.toString()) }

    fun removeFavorite(item: MediaItem) = viewModelScope.launch {
        store.toggleFavorite(
            dev.waylon.weft.core.store.FavoriteEntry(
                providerId = item.id.providerId,
                mediaId = item.id.value,
                title = item.title,
                posterUrl = item.posterUrl,
            ),
        )
    }
}

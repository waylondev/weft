package dev.waylon.weft.tv.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.provider.ProviderHub
import dev.waylon.weft.core.store.WeftStore
import dev.waylon.weft.tv.download.DownloadEntry
import dev.waylon.weft.tv.download.OfflineDownloads
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MineViewModel(
    private val store: WeftStore,
    private val hub: ProviderHub,
) : ViewModel() {

    /** 收藏按来源聚合的筛选项；顺序按最近收藏出现的先后（store 已按 addedAt 倒序）。 */
    data class SourceOption(val id: String, val label: String, val count: Int)

    data class UiState(
        val favorites: List<MediaItem> = emptyList(),
        val history: List<MediaItem> = emptyList(),
        val sourceOptions: List<SourceOption> = emptyList(),
    )

    val state: StateFlow<UiState> = combine(store.favorites, store.history) { favorites, history ->
        val options = favorites
            .groupBy { it.providerId }
            .map { (providerId, entries) -> SourceOption(providerId, sourceLabel(providerId), entries.size) }
        UiState(
            // 角标显示来源短名：收藏是全源本地数据，卡片上必须看得出出自哪个源。
            favorites = favorites.map { entry ->
                entry.toMediaItem().copy(badge = sourceLabel(entry.providerId))
            },
            history = history.map { it.toMediaItem() },
            sourceOptions = options,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState())

    /** 离线缓存清单：独立于数据库，直接订阅仓库。 */
    val downloads: StateFlow<List<DownloadEntry>> get() = OfflineDownloads.items

    /** 离线目录实际占用；仅在清单条目/状态变化时重新统计，不跟随下载进度高频刷盘。 */
    private val _downloadBytes = MutableStateFlow(0L)
    val downloadBytes: StateFlow<Long> = _downloadBytes

    private var lastDownloadSig: String? = null

    fun removeDownload(entry: DownloadEntry) = OfflineDownloads.remove(entry.key)

    fun clearAllDownloads() {
        OfflineDownloads.clearAll()
        viewModelScope.launch {
            _downloadBytes.value = withContext(Dispatchers.IO) { OfflineDownloads.usedBytes() }
        }
    }

    init {
        viewModelScope.launch { store.load() }
        viewModelScope.launch {
            OfflineDownloads.items.collect { list ->
                // 进度字节在下载中每 400ms 变一次，但状态始终是 DOWNLOADING；
                // 用 key:state 做签名，只在入队/开始/完成/失败/删除这类结构变化时 walk 目录。
                val sig = list.joinToString("|") { "${it.key}:${it.state}" }
                if (sig != lastDownloadSig) {
                    lastDownloadSig = sig
                    _downloadBytes.value = withContext(Dispatchers.IO) { OfflineDownloads.usedBytes() }
                }
            }
        }
    }

    fun clearHistory() = viewModelScope.launch { store.clearHistory() }

    fun clearFavorites() = viewModelScope.launch { store.clearFavorites() }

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

    /**
     * 卡片角标用短名（完整名在「源管理」与搜索结果里）。
     * 未知源（未来新插件）回退 Hub 描述名，再不行用 id，绝不留空。
     */
    private fun sourceLabel(providerId: String): String =
        SOURCE_SHORT[providerId]
            ?: hub.descriptors().firstOrNull { it.id == providerId }?.displayName
            ?: providerId.uppercase()

    private companion object {
        val SOURCE_SHORT = mapOf(
            "bili" to "B站",
            "acfun" to "A站",
            "archive" to "Archive",
            "peertube" to "PeerTube",
            "playlist" to "播单",
            "demo" to "演示",
        )
    }
}

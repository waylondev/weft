package dev.waylon.weft.tv.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.waylon.weft.core.model.ContentFailure
import dev.waylon.weft.core.model.ContentFailures
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.provider.ProviderHub
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 合集页状态：一个合集内的有序视频，页码分页。
 *
 * 分页 / 四态 / 去重与搜索结果、相关推荐同一套约定：
 * - 首屏失败给整页错误（可重试）；
 * - 翻页失败保留已加载内容与下一页页码，只在墙尾给重试，不吞成空页、也不假装到底
 *   （见 [dev.waylon.weft.core.provider.CollectionProvider] 的分页约定）；
 * - 上游成功但空页 = 真的没有内容，走空态，不臆测登录 / 风控。
 */
class CollectionViewModel(
    private val hub: ProviderHub,
    private val providerId: String,
    private val collectionId: String,
    val title: String,
) : ViewModel() {

    data class UiState(
        val loading: Boolean = true,
        val items: List<MediaItem> = emptyList(),
        val hasMore: Boolean = false,
        val loadingMore: Boolean = false,
        /** 续页失败：非空时墙尾展示重试，且关闭触底自动加载，避免失败→自动重试循环。 */
        val loadMoreFailure: ContentFailure? = null,
        /** 首屏失败：非空且列表为空时占满整页错误态。 */
        val error: ContentFailure? = null,
    ) {
        val empty: Boolean get() = !loading && items.isEmpty() && error == null
        val canLoadMore: Boolean get() = hasMore && !loadingMore && loadMoreFailure == null
    }

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    /** 下一次要请求的页码；成功后才推进，失败保留原页供重试。 */
    private var nextPage: Int? = 1

    init {
        load()
    }

    fun load() {
        _state.update {
            it.copy(
                loading = true,
                error = null,
                items = emptyList(),
                hasMore = false,
                loadingMore = false,
                loadMoreFailure = null,
            )
        }
        nextPage = 1
        fetch(page = 1, append = false)
    }

    fun loadMore() {
        val page = nextPage ?: return
        val current = _state.value
        if (current.loadingMore || current.loadMoreFailure != null) return
        _state.update { it.copy(loadingMore = true, loadMoreFailure = null) }
        fetch(page = page, append = true)
    }

    private fun fetch(page: Int, append: Boolean) {
        viewModelScope.launch {
            runCatching { hub.collectionPage(providerId, collectionId, page, PAGE_SIZE) }
                .onSuccess { result ->
                    _state.update { current ->
                        val merged = if (append) {
                            // 分页去重：两次请求间同一视频可能抖动重复，重复项直接吞掉。
                            val seen = current.items.mapTo(HashSet()) { it.id }
                            current.items + result.items.filter { seen.add(it.id) }
                        } else {
                            result.items
                        }
                        nextPage = result.nextPage
                        current.copy(
                            loading = false,
                            loadingMore = false,
                            items = merged,
                            hasMore = result.nextPage != null,
                            loadMoreFailure = null,
                            error = null,
                        )
                    }
                }
                .onFailure { error ->
                    val failure = ContentFailures.from(error)
                    _state.update { current ->
                        if (append) {
                            // 续页失败：保留已加载内容，下一页页码不变，由墙尾「重试」承接。
                            current.copy(loadingMore = false, loadMoreFailure = failure)
                        } else {
                            current.copy(loading = false, error = failure)
                        }
                    }
                }
        }
    }

    companion object {
        const val PAGE_SIZE = 20
    }
}

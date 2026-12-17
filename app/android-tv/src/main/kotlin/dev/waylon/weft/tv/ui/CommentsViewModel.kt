package dev.waylon.weft.tv.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.waylon.weft.core.model.CommentPage
import dev.waylon.weft.core.model.MediaComment
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.provider.ProviderHub
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 评论页状态。
 *
 * 电视端的评论不做"无限滚动"：遥控器一路往下按几十屏才能到底，体验比翻十页书更糟。
 * 所以一次给 20 条热度最高的，到底由用户主动按「再看一批」。
 */
class CommentsViewModel(
    private val hub: ProviderHub,
    private val mediaId: MediaId,
) : ViewModel() {

    data class UiState(
        val loading: Boolean = true,
        val loadingMore: Boolean = false,
        val items: List<MediaComment> = emptyList(),
        val total: Int = 0,
        val nextPage: Int? = null,
        val error: String? = null,
    ) {
        val empty: Boolean get() = !loading && items.isEmpty() && error == null
        val canLoadMore: Boolean get() = nextPage != null && !loadingMore
    }

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var page = 0

    init {
        load()
    }

    fun load() {
        page = 0
        _state.update { it.copy(loading = true, error = null, items = emptyList(), nextPage = null) }
        fetch(page = 1, append = false)
    }

    fun loadMore() {
        val next = _state.value.nextPage ?: return
        if (_state.value.loadingMore) return
        _state.update { it.copy(loadingMore = true) }
        fetch(page = next, append = true)
    }

    private fun fetch(page: Int, append: Boolean) {
        viewModelScope.launch {
            runCatching { hub.comments(mediaId, page) }
                .onSuccess { result -> apply(result, page, append) }
                .onFailure { error ->
                    _state.update {
                        it.copy(
                            loading = false,
                            loadingMore = false,
                            error = error.toUserMessage(),
                        )
                    }
                }
        }
    }

    private fun apply(result: CommentPage, page: Int, append: Boolean) {
        this.page = page
        _state.update { current ->
            current.copy(
                loading = false,
                loadingMore = false,
                // 分页去重：上游热度排序在两次请求之间会抖动，重复项直接吞掉
                items = if (append) {
                    val seen = current.items.mapTo(HashSet()) { it.id }
                    current.items + result.items.filter { seen.add(it.id) }
                } else {
                    result.items
                },
                total = result.total,
                nextPage = result.nextPage,
                error = null,
            )
        }
    }
}

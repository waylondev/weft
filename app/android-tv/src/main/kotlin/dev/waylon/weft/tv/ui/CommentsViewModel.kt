package dev.waylon.weft.tv.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.waylon.weft.core.model.CommentPage
import dev.waylon.weft.core.model.MediaComment
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.provider.CommentSort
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
 * 所以一次给 20 条，滑到接近底部再自动接下一批（和首页、搜索结果、我的库同一个判据）。
 *
 * 排序只有两档，都是上游给得出的：热门（默认，回答"大家认可什么"）与最新
 * （回答"现在大家在说什么"，看连载/直播时用它）。换档等于换一条列表，从头取。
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
        val sort: CommentSort = CommentSort.Hot,
        val error: String? = null,
    ) {
        val empty: Boolean get() = !loading && items.isEmpty() && error == null
        val canLoadMore: Boolean get() = nextPage != null && !loadingMore

        /**
         * 列表末尾的说明。
         *
         * 热评只有一小撮（上游 `mode=3` 的第一批常常三五行就到底），此时总数仍有几千条，
         * 再写「已经到底了」就是骗人；如实说清"只是热评到底了"，用户才知道还有多少没看到。
         * 最新是按时间倒序的全量，取不到下一批就是真到底。
         */
        val listEndLabel: String
            get() = when {
                sort == CommentSort.Newest -> "已经到底了 · 全部 $total 条"
                total > items.size -> "热门评论就这些了 · 全部 $total 条"
                else -> "已经到底了"
            }
    }

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        load()
    }

    fun load() {
        _state.update { it.copy(loading = true, error = null, items = emptyList(), nextPage = null) }
        fetch(page = 1, append = false)
    }

    /** 换排序：整条列表从头取，和第一次进页一样。 */
    fun select(sort: CommentSort) {
        if (sort == _state.value.sort) return
        _state.update { it.copy(sort = sort) }
        load()
    }

    fun loadMore() {
        val next = _state.value.nextPage ?: return
        if (_state.value.loadingMore) return
        _state.update { it.copy(loadingMore = true) }
        fetch(page = next, append = true)
    }

    private fun fetch(page: Int, append: Boolean) {
        val sort = _state.value.sort
        viewModelScope.launch {
            runCatching { hub.comments(mediaId, page, sort) }
                .onSuccess { result -> apply(result, page, append, sort) }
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

    private fun apply(result: CommentPage, page: Int, append: Boolean, sort: CommentSort) {
        _state.update { current ->
            // 换档途中回来的旧档结果直接丢掉，否则「最新」里会混进热评那批。
            if (current.sort != sort) return@update current
            current.copy(
                loading = false,
                loadingMore = false,
                // 分页去重：同一批在两次请求之间会抖动，重复项直接吞掉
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

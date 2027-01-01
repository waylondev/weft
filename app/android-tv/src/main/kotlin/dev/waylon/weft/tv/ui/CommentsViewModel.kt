package dev.waylon.weft.tv.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.waylon.weft.core.model.ContentFailures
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
        /** 不透明分页游标；null 表示上游不再给下一页。 */
        val nextCursor: String? = null,
        val sort: CommentSort = CommentSort.Hot,
        val error: String? = null,
        /**
         * 已有评论时「加载下一页」失败的提示。
         *
         * 与首屏 [error] 分开：续页失败不能盖整页错误，已加载的评论和游标都保留，
         * 由列表底部的「重试」承接；为 null 表示当前没有续页错误。
         */
        val appendError: String? = null,
    ) {
        val empty: Boolean get() = !loading && items.isEmpty() && error == null
        val canLoadMore: Boolean get() = nextCursor != null && !loadingMore

        /**
         * 列表末尾的说明，只在没有下一页时出现。
         *
         * 不能在只加载了几条时写"已经到底了 · 全部 N 条"：B 站游客/风控会话会把热门
         * 压缩成几条精选并提前给结束标记，而 total 仍是几千条。按"实际加载数 vs 总数"
         * 区分三种诚实状态：真到底 / 热门精选结束（引导切最新）/ 最新暂时只给到这些。
         */
        val listEndLabel: String
            get() {
                val reachedTotal = total <= 0 || items.size >= total
                // 总数远多于已加载、且上游已不给游标：游客/风控会话常只放几条精选预览
                // （实测 total 上千、首页 3 条、第二页空），UP 主也可能开评论精选。
                // 此时「切最新」未必有更多（最新序同样被限流），不能笃定引导切排序。
                val limitedPreview = !reachedTotal && nextCursor == null && total - items.size > 20
                return when {
                    reachedTotal -> "已经到底了"
                    limitedPreview -> "评论只放出了少量精选，登录账号或稍后重试可看更多，也可切到「最新」"
                    sort == CommentSort.Hot -> "热门评论就这些，切到「最新」看更多"
                    else -> "暂时只加载到这些"
                }
            }
    }

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        load()
    }

    fun load() {
        _state.update {
            it.copy(
                loading = true,
                error = null,
                appendError = null,
                items = emptyList(),
                nextCursor = null,
            )
        }
        fetch(cursor = null, append = false)
    }

    /** 换排序：整条列表从头取，和第一次进页一样。 */
    fun select(sort: CommentSort) {
        if (sort == _state.value.sort) return
        _state.update { it.copy(sort = sort) }
        load()
    }

    fun loadMore() {
        val next = _state.value.nextCursor ?: return
        if (_state.value.loadingMore) return
        _state.update { it.copy(loadingMore = true, appendError = null) }
        fetch(cursor = next, append = true)
    }

    private fun fetch(cursor: String?, append: Boolean) {
        val sort = _state.value.sort
        viewModelScope.launch {
            runCatching { hub.comments(mediaId, cursor, sort) }
                .onSuccess { result -> apply(result, append, sort) }
                .onFailure { error ->
                    val message = ContentFailures.from(error).message
                    _state.update { current ->
                        if (append) {
                            // 续页失败：保留已加载评论与游标，只在底部给可重试提示，
                            // 不盖整页错误，也不静默吞掉让用户以为已经到底。
                            current.copy(loadingMore = false, appendError = message)
                        } else {
                            current.copy(loading = false, loadingMore = false, error = message)
                        }
                    }
                }
        }
    }

    private fun apply(result: CommentPage, append: Boolean, sort: CommentSort) {
        _state.update { current ->
            // 换档途中回来的旧档结果直接丢掉，否则「最新」里会混进热评那批。
            if (current.sort != sort) return@update current
            val merged = if (append) {
                // 分页去重：同一批在两次请求之间会抖动，重复项直接吞掉。
                val seen = current.items.mapTo(HashSet()) { it.id }
                current.items + result.items.filter { seen.add(it.id) }
            } else {
                result.items
            }
            // 上游给了游标却整页都是重复（假游标 / 精选预览结束）时收口，
            // 否则自动续页会拿着同一个游标无限请求。
            val stalePage = append && merged.size == current.items.size
            current.copy(
                loading = false,
                loadingMore = false,
                items = merged,
                // 空续页 / 风控精选页可能不带 all_count（解析为 0），不能用 0 覆盖首页
                // 已知总数：否则会误判「已经到底」，把精选/登录引导一起吞掉。
                total = result.total.takeIf { it > 0 } ?: current.total,
                nextCursor = if (stalePage) null else result.nextCursor,
                error = null,
                appendError = null,
            )
        }
    }
}

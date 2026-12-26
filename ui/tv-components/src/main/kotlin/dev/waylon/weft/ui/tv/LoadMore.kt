package dev.waylon.weft.ui.tv

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow

/**
 * 列表滑到接近尾部就续页。
 *
 * 电视端"往下翻"本身就是"我要看更多"，再让人停下来找一次「加载更多」按钮是多余的一步，
 * 而且每页各写一遍触发条件必然走味（曾经首页、搜索结果、我的库、评论、横向行五套阈值）。
 * 现在所有续页都走这里：网格、纵向列表、横向行都是同一个判据。
 *
 * 不去重、不判断"还有没有下一页"——那是调用方状态机的事（各页的守卫写在各自的 loadMore 里）。
 */
@Composable
fun LazyGridState.loadMoreNearEnd(enabled: Boolean, onLoadMore: () -> Unit) {
    LaunchedEffect(this, enabled) {
        if (!enabled) return@LaunchedEffect
        snapshotFlow {
            val info = layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: 0) to info.totalItemsCount
        }.collect { (last, total) -> if (tailReached(last, total)) onLoadMore() }
    }
}

/** 纵向列表（评论）与横向行（首页一排）同一个判据：条数算"最后可见的下标"。 */
@Composable
fun LazyListState.loadMoreNearEnd(enabled: Boolean, onLoadMore: () -> Unit) {
    LaunchedEffect(this, enabled) {
        if (!enabled) return@LaunchedEffect
        snapshotFlow {
            val info = layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: 0) to info.totalItemsCount
        }.collect { (last, total) -> if (tailReached(last, total)) onLoadMore() }
    }
}

// 提前几格就要下一批：等真滑到最后一格才要，用户会先看到一片空白。
private const val TAIL_SLACK = 6

private fun tailReached(last: Int, total: Int): Boolean = total > 0 && last >= total - TAIL_SLACK

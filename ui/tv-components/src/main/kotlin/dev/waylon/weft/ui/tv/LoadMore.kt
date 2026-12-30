package dev.waylon.weft.ui.tv

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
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
    // effect 只按 gridState/enabled 重启；回调必须取最新实例，否则切分区时 effect 在
    // 「上一屏兜底、新分区数据还没到」的窗口里启动，会永久捕获当时为 null 的 section，
    // 表现为新分区滚到底既不翻页也无提示。
    val latestOnLoadMore by rememberUpdatedState(onLoadMore)
    LaunchedEffect(this, enabled) {
        if (!enabled) return@LaunchedEffect
        snapshotFlow {
            val info = layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: 0) to info.totalItemsCount
        }.collect { (last, total) -> if (tailReached(last, total)) latestOnLoadMore() }
    }
}

/** 纵向列表（评论）与横向行（首页一排）同一个判据：条数算"最后可见的下标"。 */
@Composable
fun LazyListState.loadMoreNearEnd(enabled: Boolean, onLoadMore: () -> Unit) {
    val latestOnLoadMore by rememberUpdatedState(onLoadMore)
    LaunchedEffect(this, enabled) {
        if (!enabled) return@LaunchedEffect
        snapshotFlow {
            val info = layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: 0) to info.totalItemsCount
        }.collect { (last, total) -> if (tailReached(last, total)) latestOnLoadMore() }
    }
}

// 提前几格就要下一批：等真滑到最后一格才要，用户会先看到一片空白。
private const val TAIL_SLACK = 6

private fun tailReached(last: Int, total: Int): Boolean = total > 0 && last >= total - TAIL_SLACK

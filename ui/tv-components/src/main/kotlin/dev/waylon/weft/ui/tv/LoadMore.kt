package dev.waylon.weft.ui.tv

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow

/**
 * 网格滑到接近尾部就续页。
 *
 * 电视端"往下翻"本身就是"我要看更多"，再让人停下来找一次「加载更多」按钮是多余的一步，
 * 而且三页各写一遍触发条件必然走味。首页、搜索结果、我的库共用这一处：
 * 触发点统统留 [TAIL_SLACK] 个格子的余量，等真滑到最后一格再要，用户会先看到一片空白。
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
        }.collect { (last, total) ->
            if (total > 0 && last >= total - TAIL_SLACK) onLoadMore()
        }
    }
}

private const val TAIL_SLACK = 6

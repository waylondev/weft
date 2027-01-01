package dev.waylon.weft.ui.tv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import kotlinx.coroutines.delay

/**
 * 管理模式删除单条后的焦点恢复：原卡从树里移除时 Compose 不会自动做空间导航，
 * 焦点会丢失。这里记录「被删条目所在位置」，列表 size 变化后把焦点还给同位置的下一张。
 *
 * 收藏 / 缓存 / 观看记录 / 最近搜索等所有「管理模式单删」列表共用，避免各写一份。
 */
class DeleteFocusState<T>(
    val requesters: Map<String, FocusRequester>,
    val requestRestore: (Int) -> Unit,
)

@Composable
fun <T> rememberDeleteFocus(
    items: List<T>,
    keyOf: (T) -> String,
    /**
     * 某些项需要复用外部持有的 [FocusRequester]（例如搜索页第一个词同时是进页面的焦点锚点）。
     * 返回 null 时为该项新建一个 requester。
     */
    requesterFor: ((index: Int, item: T) -> FocusRequester?)? = null,
): DeleteFocusState<T> {
    val requesters = remember(items) {
        items.mapIndexed { index, item ->
            keyOf(item) to (requesterFor?.invoke(index, item) ?: FocusRequester())
        }.toMap()
    }
    var pendingIndex by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(items.size) {
        val index = pendingIndex ?: return@LaunchedEffect
        pendingIndex = null
        if (items.isEmpty()) return@LaunchedEffect
        val target = items[index.coerceAtMost(items.lastIndex)]
        // 等删除后的新卡完成组合再请求焦点，否则 requester 还没 attach。
        delay(120)
        runCatching { requesters[keyOf(target)]?.requestFocus() }
    }
    return remember(requesters) { DeleteFocusState(requesters) { pendingIndex = it } }
}

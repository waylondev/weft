package dev.waylon.weft.tv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.waylon.weft.core.model.MediaItem

/**
 * 合集页：一个合集内的有序视频墙（如 B 站 UGC 合集 / 视频系列）。
 *
 * 网格密度、焦点滚动、分页尾、首卡落焦与四态全部在 [PagedPosterWallScreen]，
 * 这里只给合集专属文案、角标开关与「TA 的合集」兜底入口。
 */
@Composable
fun CollectionScreen(
    vm: CollectionViewModel,
    title: String,
    onOpen: (MediaItem) -> Unit,
    onBack: () -> Unit,
    /** 标题栏「TA 的合集 / 系列」兜底入口；null 时不渲染。 */
    onOpenAuthor: (() -> Unit)? = null,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    PagedPosterWallScreen(
        state = state,
        title = "合集",
        subtitle = title.takeIf { it.isNotBlank() && it != "合集" },
        emptyText = "这个合集暂时没有可播放的视频。",
        errorTitle = "合集加载失败",
        // 合集内都是同一源的视频，不重复挂源名角标（同搜索结果墙）。
        showBadge = false,
        onOpen = onOpen,
        onBack = onBack,
        onRetry = vm::load,
        onLoadMore = vm::loadMore,
        onHeaderAction = onOpenAuthor,
        headerActionText = if (onOpenAuthor != null) "TA 的合集" else null,
    )
}

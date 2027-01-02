package dev.waylon.weft.tv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.waylon.weft.core.model.MediaItem

/**
 * 作者的合集 / 系列聚合页：卡片是合集摘要，左上角标区分「合集 / 系列」，
 * 点击进入对应合集的分集页（[CollectionScreen]）。
 *
 * 布局、焦点、分页与四态复用 [PagedPosterWallScreen]；源不支持该能力时详情页不放入口。
 */
@Composable
fun AuthorCollectionsScreen(
    vm: AuthorCollectionsViewModel,
    authorName: String?,
    onOpen: (MediaItem) -> Unit,
    onBack: () -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    PagedPosterWallScreen(
        state = state,
        title = "作者的合集",
        subtitle = authorName?.takeIf { it.isNotBlank() },
        emptyText = "这个 UP 主暂时没有公开的合集或系列。",
        errorTitle = "合集加载失败",
        // 合集 / 系列卡片需要类型角标（合集 / 系列），与合集内视频墙相反。
        showBadge = true,
        onOpen = onOpen,
        onBack = onBack,
        onRetry = vm::load,
        onLoadMore = vm::loadMore,
    )
}

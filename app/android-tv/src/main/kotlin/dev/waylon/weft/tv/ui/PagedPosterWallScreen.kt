package dev.waylon.weft.tv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.model.PagedState
import dev.waylon.weft.ui.tokens.LocalCompactUi
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.AmbientBackdrop
import dev.waylon.weft.ui.tv.ButtonTone
import dev.waylon.weft.ui.tv.ErrorPane
import dev.waylon.weft.ui.tv.FocusMemory
import dev.waylon.weft.ui.tv.FocusOnReady
import dev.waylon.weft.ui.tv.LoadingPane
import dev.waylon.weft.ui.tv.PagedFooter
import dev.waylon.weft.ui.tv.PosterCard
import dev.waylon.weft.ui.tv.WeftButton
import dev.waylon.weft.ui.tv.loadMoreNearEnd

/**
 * 「一排媒体卡片」的二级页公共骨架：返回 + 标题（+ 可选标题栏动作）、加载 / 错误 / 空态、
 * 统一网格密度、焦点滚动、分页尾与首卡落焦。合集分集页与作者合集 / 系列页共用，
 * 不按 providerId 写任何分支；差异只由调用方传入的文案、角标开关与点击去向决定。
 *
 * 网格密度、焦点滚动（[WallFocusScope]）、分页尾 [PagedFooter]、首卡落焦与
 * 「第一行按上回到头部」全部复用搜索结果墙（[ResultsBlock]）那一套公共内核。
 */
@Composable
fun PagedPosterWallScreen(
    state: PagedFeedViewModel.UiState,
    title: String,
    subtitle: String?,
    emptyText: String,
    errorTitle: String,
    showBadge: Boolean,
    onOpen: (MediaItem) -> Unit,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onHeaderAction: (() -> Unit)? = null,
    headerActionText: String? = null,
) {
    val gridState = rememberLazyGridState()
    val backFocus = remember { FocusRequester() }
    val firstCardFocus = remember { FocusRequester() }
    val retryFocus = remember { FocusRequester() }

    // 续页失败时把焦点送到墙尾「重试」，遥控器用户不用在网格里来回找。
    LaunchedEffect(state.loadMoreFailure) {
        if (state.loadMoreFailure != null) runCatching { retryFocus.requestFocus() }
    }

    AmbientBackdrop(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = WeftDimen.ScreenPadding),
        ) {
            Spacer(Modifier.height(36.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 二级页的返回锚点：也是网格第一行按「上」的落点；系统 / 遥控返回键同样可退。
                WeftButton(
                    text = "返回",
                    icon = Icons.Rounded.ArrowBack,
                    tone = ButtonTone.Ghost,
                    onClick = onBack,
                    focusRequester = backFocus,
                )
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = WeftType.Headline,
                        color = WeftColors.TextPrimary,
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = WeftType.Label,
                            color = WeftColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                // 低频兜底入口（如合集页 → 该 UP 的全部合集 / 系列）：弱视觉 Ghost，不抢首焦。
                if (onHeaderAction != null && !headerActionText.isNullOrBlank()) {
                    Spacer(Modifier.width(16.dp))
                    WeftButton(
                        text = headerActionText,
                        icon = Icons.Rounded.PlaylistPlay,
                        tone = ButtonTone.Ghost,
                        onClick = onHeaderAction,
                    )
                }
            }
            Spacer(Modifier.height(20.dp))

            when {
                state.loading -> Box(
                    Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    LoadingPane()
                }

                state.error != null && state.items.isEmpty() -> Box(
                    Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    ErrorPane(
                        message = state.error?.message.orEmpty(),
                        onRetry = onRetry,
                        title = errorTitle,
                    )
                }

                state.empty -> Box(
                    Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.TopStart,
                ) {
                    Text(
                        text = emptyText,
                        style = WeftType.Body,
                        color = WeftColors.TextSecondary,
                    )
                }

                else -> PagedPosterGrid(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    state = state,
                    gridState = gridState,
                    firstCardFocus = firstCardFocus,
                    backFocus = backFocus,
                    retryFocus = retryFocus,
                    showBadge = showBadge,
                    onOpen = onOpen,
                    onLoadMore = onLoadMore,
                )
            }
        }
    }
}

@Composable
private fun PagedPosterGrid(
    modifier: Modifier,
    state: PagedFeedViewModel.UiState,
    gridState: LazyGridState,
    firstCardFocus: FocusRequester,
    backFocus: FocusRequester,
    retryFocus: FocusRequester,
    showBadge: Boolean,
    onOpen: (MediaItem) -> Unit,
    onLoadMore: () -> Unit,
) {
    BoxWithConstraints(modifier) {
        val columns = WallGrid.columns(maxWidth, LocalCompactUi.current)
        // 与首页 / 搜索结果完全一致的格宽与高度反推：保证一屏两整行，连续↓焦点不贴底。
        val hPad = 10.dp
        val bottomPad = 24.dp
        val gapH = WeftDimen.CardGap
        val gapV = 20.dp
        val cellWidth = (maxWidth - hPad * 2 - gapH * (columns - 1)) / columns
        val coverHeight = WallGrid.fitCoverHeight(
            cellWidth = cellWidth,
            availableHeight = maxHeight - bottomPad,
            verticalGap = gapV,
        )

        // 续页纯滚动驱动；续页失败时关闭自动触发，交给墙尾重试，避免失败→自动重试循环。
        gridState.loadMoreNearEnd(
            enabled = state.canLoadMore && state.items.isNotEmpty(),
            onLoadMore = onLoadMore,
        )

        // 首次进入把焦点送进第一张卡；从详情返回时本页仍在返回栈、key 不变，不抢已恢复的焦点。
        FocusOnReady(requester = firstCardFocus, key = Unit)

        val appendFailure = state.loadMoreFailure

        WallFocusScope {
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                state = gridState,
                modifier = Modifier.fillMaxSize(),
                cacheWindow = WallGrid.FocusCacheWindow,
                contentPadding = PaddingValues(start = hPad, end = hPad, bottom = bottomPad),
                horizontalArrangement = Arrangement.spacedBy(gapH),
                verticalArrangement = Arrangement.spacedBy(gapV),
            ) {
                gridItems(state.items, key = { it.id.toString() }) { item ->
                    val index = state.items.indexOf(item)
                    PosterCard(
                        item = item,
                        onClick = {
                            // 触摸打开时焦点未必在卡片上，显式记 key+位置，供详情返回恢复。
                            FocusMemory.note(item.id.toString(), index)
                            onOpen(item)
                        },
                        width = cellWidth,
                        coverHeight = coverHeight,
                        // 合集内都是同一源，不重复挂源名角标；作者合集页用角标区分「合集 / 系列」。
                        showBadge = showBadge,
                        focusIndex = index,
                        focusRequester = if (index == 0) firstCardFocus else null,
                        // 第一行按上确定回到顶部返回按钮；其余行走框架默认几何导航。
                        modifier = if (index < columns) {
                            Modifier.focusProperties { up = backFocus }
                        } else {
                            Modifier
                        },
                    )
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    PagedFooter(
                        state = when {
                            state.loadingMore -> PagedState.Loading
                            appendFailure != null -> PagedState.Error(appendFailure)
                            !state.hasMore -> PagedState.End
                            else -> PagedState.Idle
                        },
                        onRetry = onLoadMore,
                        endText = "已经到底了",
                        focusRequester = retryFocus,
                        errorFocusable = true,
                    )
                }
            }
        }
    }
}

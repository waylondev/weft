package dev.waylon.weft.tv.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.waylon.weft.core.model.FeedSection
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.ButtonTone
import dev.waylon.weft.ui.tv.EmptyPane
import dev.waylon.weft.ui.tv.ErrorPane
import dev.waylon.weft.ui.tv.FocusMemory
import dev.waylon.weft.ui.tv.FocusableSurface
import dev.waylon.weft.ui.tv.LoadingPane
import dev.waylon.weft.ui.tv.PosterCard
import dev.waylon.weft.ui.tv.WeftButton
import dev.waylon.weft.ui.tv.loadMoreNearEnd

/** 内容墙在"一张卡片都没有"时的主状态；有卡片时一律是内容态，分页/弱提示只在墙尾叠加。 */
internal enum class WallFeedback { Loading, Error, Empty, Content }

/**
 * 内容区状态的唯一决策入口（纯函数，可单测）。
 *
 * 优先级：有卡片 > 加载中 > 整页错误 > 空态兜底。
 * 加载中即使残留旧 error 也先显示加载，避免"点了重试还挂着旧错误"；
 * 无内容且既没在加载也没有错误标记时落到空态+重试，绝不留一块无法操作的空白。
 */
internal fun wallFeedback(
    hasItems: Boolean,
    loading: Boolean,
    error: String?,
): WallFeedback = when {
    hasItems -> WallFeedback.Content
    loading -> WallFeedback.Loading
    error != null -> WallFeedback.Error
    else -> WallFeedback.Empty
}

/**
 * 源级弱提示条是否显示：只在"墙上确实有内容、且没有整页错误"时出现。
 * 整页失败由 ErrorPane 唯一承接，避免同一轮失败出现两个重试入口
 * （真机复现：PeerTube 超时同时出现中央错误卡和左下角"这次没响应"横幅）。
 */
internal fun shouldShowSourceHealthBar(error: String?, hasItems: Boolean, failedCount: Int): Boolean =
    failedCount > 0 && error == null && hasItems

/**
 * 首页分区内容墙。
 *
 * 焦点走 Compose 原生机制（与搜索结果墙同一套）：每张 [PosterCard] 都是真实可聚焦节点，
 * 遥控器方向键由框架几何导航，聚焦项由 Compose 默认的最小可见滚动自动完整
 * 滚入视口。这里不再自持游标、不拦截方向键、不手写几何滚动、不画 forcedFocus 假高亮。
 *
 * 唯一的显式焦点桥是「第一行按上」：用 [focusProperties] 声明式指向分区行当前 chip，
 * 替代旧的容器 onPreviewKeyEvent / TvKeyBus 手动改下标。
 */
@Composable
internal fun HomeContent(
    section: FeedSection?,
    onOpen: (MediaItem) -> Unit,
    gridState: LazyGridState,
    /**
     * 只绑第一行第一张卡：分区行 DOWN 的默认落点（冷启动/刚切分区、没有可恢复焦点时）。
     * 「回到上次那张卡」由 FocusMemory 恢复信号驱动目标卡自己 requestFocus，不依赖把同一个
     * requester 动态迁移到不同 index（那样在 LazyGrid 回收/重组时序下会 FocusRequester 未初始化）。
     */
    firstCardRequester: FocusRequester,
    /** 第一行卡片按「上」的落点：分区行当前选中 chip。 */
    firstRowUpRequester: FocusRequester,
    /** 卡片获得焦点时上报当前焦点区域，供首页 BACK 做「墙→分区→源」逐级返回。 */
    onZone: (HomeZone) -> Unit,
    loadingMore: Boolean,
    /** 续页失败/超时：墙尾给可聚焦的重试按钮；TV 滚到底也会自动重试。 */
    loadMoreError: Boolean = false,
    onRetryLoadMore: () -> Unit = {},
    /** 这一屏的第一页还在路上（切分区；有旧墙时保留旧内容 + 顶部细进度条）。 */
    loadingSection: Boolean = false,
    /** 整轮刷新 / 整页型源首屏加载，且墙上还没有卡片：内容区显示统一加载态。 */
    initialLoading: Boolean = false,
    /** 上游明确返回空分区（区别于超时/失败的"没取到"）：空态用"暂时没有内容"文案。 */
    emptyConfirmed: Boolean = false,
    /** 这一区已经翻到上游给不出下一页：墙尾如实说一句，别让用户以为翻页坏了。 */
    endHint: String? = null,
    emptyHint: String = "这个分区暂时没有内容",
    onLoadMore: () -> Unit,
    error: String?,
    onRetry: () -> Unit,
    failedSources: List<String>,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val pad = if (compact) 30.dp else WeftDimen.ScreenPadding
    val items = section?.items.orEmpty()

    // 续页靠滑到底自动触发，和搜索结果、我的库同一处逻辑；这里不再摆「加载更多」按钮。
    gridState.loadMoreNearEnd(
        enabled = section != null && section.providerId.isNotBlank(),
        onLoadMore = onLoadMore,
    )

    BoxWithConstraints(
        // 内容墙区域：任意卡片/重试按钮持焦都算 Wall 层，BACK 先回分区行而不是退出。
        modifier.onFocusChanged { if (it.hasFocus) onZone(HomeZone.Wall) },
    ) {
        // 列数按"这一屏有多宽"算，而不是写死：同一个 APK 要落在 960dp 的盒子和 4K 电视上。
        val columns = WallGrid.columns(maxWidth, compact)
        val gap = WeftDimen.CardGap
        // 格宽自己算：LazyVerticalGrid 只负责摆格子，卡片要知道自己到底多宽多高。
        val cellWidth = (maxWidth - pad * 2 - gap * (columns - 1)) / columns
        // 封面按 16:9 是理想值；但一屏必须完整放下两排，高度反推统一走 WallGrid，
        // 搜索结果墙共用同一套密度：高屏（85 寸）走 16:9，矮屏（手机横屏）自动收矮，
        // 兜底不低于理想高度的 62%，宁可让第三排放不下也不缩成一条。
        val gapV = 18.dp
        val coverHeight = WallGrid.fitCoverHeight(
            cellWidth = cellWidth,
            availableHeight = maxHeight - 6.dp - 48.dp,
            verticalGap = gapV,
        )

        val feedback = wallFeedback(
            hasItems = items.isNotEmpty(),
            loading = initialLoading || loadingSection,
            error = error,
        )
        WallFocusScope {
            if (feedback != WallFeedback.Content) {
                // 无卡片时状态层占满内容区（顶栏源切换/搜索/设置与分区行始终在外面、可操作）。
                // 加载 / 错误 / 空三态互斥，且都带明确出口，绝不留一块无法操作的空白。
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    when (feedback) {
                        WallFeedback.Error ->
                            ErrorPane(message = error.orEmpty(), onRetry = onRetry)

                        WallFeedback.Loading ->
                            LoadingPane(
                                label = if (loadingSection) "正在加载这个分区…" else "正在连接内容源…",
                            )

                        WallFeedback.Empty ->
                            EmptyPane(
                                title = if (emptyConfirmed) "这个分区暂时没有内容" else "内容没取到",
                                hint = if (emptyConfirmed) "换个分区看看，或稍后再来。" else emptyHint,
                                action = {
                                    WeftButton(text = "重试", onClick = onRetry, tone = ButtonTone.Ghost)
                                },
                            )

                        WallFeedback.Content -> Unit
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    state = gridState,
                    modifier = Modifier.fillMaxSize(),
                    cacheWindow = WallGrid.FocusCacheWindow,
                    contentPadding = PaddingValues(start = pad, end = pad, top = 6.dp, bottom = 48.dp),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                    verticalArrangement = Arrangement.spacedBy(gapV),
                ) {
                    itemsIndexed(items, key = { _, item -> item.id.toString() }) { index, item ->
                        PosterCard(
                            item = item,
                            onClick = {
                                // 触摸打开时焦点未必在这张卡上，显式记一次 key+位置，供详情返回恢复。
                                FocusMemory.note(item.id.toString(), index)
                                onOpen(item)
                            },
                            width = cellWidth,
                            coverHeight = coverHeight,
                            // 仅「进入索引」那张卡挂分区行 DOWN 的落点 requester；索引随分区记忆，
                            // 因此 BACK 回分区再 DOWN 能回到离开时的卡，而不是永远第一张。冷启动入口由
                            // HomeScreen 统一落到分区 chip（简单行节点，比懒加载首卡更易拿到真实焦点），
                            // 这里不用 entryFocus 自绘假高亮，避免"看着有框、方向键却乱跳"。
                            focusRequester = if (index == 0) firstCardRequester else null,
                            focusIndex = index,
                            showBadge = false,
                            onFocused = { focused ->
                                // 区域上报已上移到内容墙容器；这里记最后聚焦的卡，供详情返回与
                                // 「分区行 DOWN 回原位」共用同一条 FocusMemory 恢复链路。
                                if (focused) FocusMemory.note(item.id.toString(), index)
                            },
                            modifier = if (index < columns) {
                                // 第一行按上确定回分区行；其余行不设，走框架默认几何导航（同列上一张）。
                                Modifier.focusProperties { up = firstRowUpRequester }
                            } else {
                                Modifier
                            },
                        )
                    }

                    // 分页加载/失败只在墙尾；有卡片时才会进入这个网格。
                    if (loadingMore || loadMoreError) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            LoadMoreFooter(
                                loading = loadingMore,
                                failed = loadMoreError && !loadingMore,
                                onRetry = onRetryLoadMore,
                            )
                        }
                    }

                    // 部分源失败的弱提示：仅在墙上有内容、且没有整页错误时出现（见 shouldShowSourceHealthBar）。
                    if (shouldShowSourceHealthBar(error, items.isNotEmpty(), failedSources.size)) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            SourceHealthBar(names = failedSources, onRetry = onRetry)
                        }
                    }
                }
            }
        }

        // 「到底了」贴在墙的下沿：末卡滚进视口（或已滚到底）才浮出来，避免首屏挡内容。
        val lastCardIndex = items.size - 1
        val lastCardVisible = gridState.layoutInfo.visibleItemsInfo
            .any { it.index == lastCardIndex }
        if (endHint != null && items.isNotEmpty() && !loadingMore && !loadMoreError && lastCardVisible) {
            Text(
                text = endHint,
                style = WeftType.Mono,
                color = WeftColors.TextDisabled,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 8.dp)
                    .clip(RoundedCornerShape(50))
                    .background(WeftColors.Void.copy(alpha = 0.72f))
                    .padding(horizontal = 14.dp, vertical = 5.dp),
            )
        }
    }
}

/**
 * 胶囊的三层视觉语言。
 *
 * 一行里混着三类东西——页面（推荐/热门）、内容源（B站/A站）、分区（动画/影视）——
 * 之前它们尺寸完全一样，用户分不清哪一行是"换页"、哪一行是"换频道"。
 * 现在字号 24 / 15 / 13、高度 46 / 34 / 30、字重 Bold / Medium / Regular，
 * 三米外也能一眼分出层级。
 */
internal enum class PillTier { Page, Source, Chip }

/**
 * 胶囊：页签、源、分区 chip 共用。
 *
 * 选中态用底色 + 描边双保险：只描边的话，电视上隔三米看不出哪个是当前分区。
 * 焦点高亮完全由真实焦点（[FocusableSurface] 的 onFocused）驱动，不再有应用游标假高亮。
 */
@Composable
internal fun Pill(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    tier: PillTier = PillTier.Chip,
    small: Boolean = false,
    /** 这一枚的焦点入口：方向键桥要能把焦点直接放到它身上。 */
    focusRequester: FocusRequester? = null,
    /** 焦点落到这一枚上时回调一次（真）：分区"焦点即切（防抖）"靠它。 */
    onFocus: (() -> Unit)? = null,
    /** 焦点桥（focusProperties）挂在这一枚自己身上，不能挂在 Row 上。 */
    keyModifier: Modifier = Modifier,
) {
    val isPage = tier == PillTier.Page
    val isSource = tier == PillTier.Source
    // 分区胶囊：未选就是"纯文字"（无底无边），选中是 accent 淡填充。
    var focusedRaw by remember { mutableStateOf(false) }
    val focused = focusedRaw
    val bg by animateColorAsState(
        targetValue = when {
            selected -> WeftColors.Accent.copy(alpha = 0.18f)
            isPage -> Color.Transparent
            isSource -> Color.White.copy(alpha = 0.05f)
            focused -> Color.White.copy(alpha = 0.10f)
            else -> Color.Transparent
        },
        label = "pillBg",
    )
    val fg = if (selected) WeftColors.Accent else WeftColors.TextSecondary
    val height = when (tier) {
        PillTier.Page -> 46.dp
        PillTier.Source -> 34.dp
        PillTier.Chip -> if (small) 30.dp else 32.dp
    }
    val fontSize = when (tier) {
        PillTier.Page -> 24.sp
        PillTier.Source -> 15.sp
        PillTier.Chip -> if (small) 12.5.sp else 14.sp
    }
    FocusableSurface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        focusScale = 1.04f,
        glow = false,
        chrome = false,
        focusRequester = focusRequester,
        onFocused = { isFocused ->
            focusedRaw = isFocused
            if (isFocused) onFocus?.invoke()
        },
        modifier = Modifier.height(height).then(keyModifier),
    ) {
        Row(
            modifier = Modifier
                // 只吃高度、不吃宽度：胶囊宽度必须跟着文字走。
                .fillMaxHeight()
                .clip(RoundedCornerShape(50))
                .background(bg)
                // 焦点框：电视上"光标在哪"必须一眼可见。
                .border(
                    width = when {
                        focused -> 2.dp
                        isSource -> 1.dp
                        else -> 0.dp
                    },
                    color = when {
                        focused -> WeftColors.Accent
                        !isSource -> Color.Transparent
                        selected -> WeftColors.Accent.copy(alpha = 0.45f)
                        else -> WeftColors.Outline.copy(alpha = 0.6f)
                    },
                    shape = RoundedCornerShape(50),
                )
                .padding(horizontal = when (tier) { PillTier.Page -> 6.dp; PillTier.Source -> 12.dp; else -> 14.dp }),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            icon?.let {
                Icon(
                    imageVector = it,
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(if (small) 14.dp else 16.dp),
                )
            }
            Text(
                text = text,
                style = WeftType.Label.copy(
                    fontSize = fontSize,
                    fontWeight = when (tier) {
                        PillTier.Page -> FontWeight.Bold
                        PillTier.Source -> FontWeight.Medium
                        else -> FontWeight.Normal
                    },
                ),
                color = if (selected) WeftColors.Accent else if (focused) WeftColors.TextPrimary else fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}



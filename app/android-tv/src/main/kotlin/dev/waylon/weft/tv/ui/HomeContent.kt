package dev.waylon.weft.tv.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.waylon.weft.core.model.FeedSection
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.ButtonTone
import dev.waylon.weft.ui.tv.ErrorPane
import dev.waylon.weft.ui.tv.FocusableSurface
import dev.waylon.weft.ui.tv.FocusMemory
import dev.waylon.weft.ui.tv.HistoryCard
import dev.waylon.weft.ui.tv.PosterCard
import dev.waylon.weft.ui.tv.WeftButton
import dev.waylon.weft.ui.tv.loadMoreNearEnd

@Composable
internal fun HomeContent(
    section: FeedSection?,
    continueItems: List<MediaItem>,
    showContinue: Boolean,
    onResume: (MediaItem) -> Unit,
    onOpen: (MediaItem) -> Unit,
    gridState: LazyGridState,
    /** 冷启动焦点落点：有「继续观看」就在它首卡，没有就在内容墙首卡。 */
    entryRequester: FocusRequester?,
    /** 内容墙首卡的焦点入口：分区行往下、以及「继续观看」往下都落到它身上。 */
    wallRequester: FocusRequester,
    /** 首卡往上：有分区行就回分区行，没有就交给 Compose（推荐页顶部只有页签）。 */
    headerExitUp: (() -> Boolean)? = null,
    loadingMore: Boolean,
    /** 这一屏的第一页还在路上。 */
    loadingSection: Boolean = false,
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
    val hasContinue = showContinue && continueItems.isNotEmpty()

    // 续页靠滑到底自动触发，和搜索结果、我的库同一处逻辑；这里不再摆「加载更多」按钮。
    gridState.loadMoreNearEnd(enabled = section != null && section.providerId.isNotBlank(), onLoadMore = onLoadMore)

    // 返回还焦点时，如果离开时那张卡已经不在视口里（看过即隐藏让列表整体前移），
    // 先把它滚回来再让卡片认领；已经在屏上就什么都不做，免得用户看到画面自己跳一下。
    LaunchedEffect(FocusMemory.signal, items) {
        if (!FocusMemory.restorePending) return@LaunchedEffect
        val spot = FocusMemory.spot ?: return@LaunchedEffect
        val index = items.indexOfFirst { it.id.toString() == spot.key }
            .takeIf { it >= 0 }
            ?: spot.index?.takeIf { it in items.indices }
            ?: return@LaunchedEffect
        // 网格里还有"继续观看/错误条"这些整行 item，序号要加上它们再比。
        val headerCount = (if (error != null) 1 else 0) + (if (hasContinue) 1 else 0)
        val gridIndex = index + headerCount
        // 还没量完就先不动：一帧之后再判断，避免把本来就在屏上的位置硬顶到顶部。
        val laidOut = gridState.layoutInfo.visibleItemsInfo
        if (laidOut.isNotEmpty() && laidOut.none { it.index == gridIndex }) {
            runCatching { gridState.scrollToItem(gridIndex) }
        }
    }

    BoxWithConstraints(modifier) {
        // 列数按"这一屏有多宽"算，而不是写死：同一个 APK 要落在 960dp 的盒子和 4K 电视上。
        // 阈值与搜索结果、我的库共用 [WallGrid] 一处，三页才对得齐。
        val columns = WallGrid.columns(maxWidth, compact)
        val gap = WeftDimen.CardGap

        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            state = gridState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = pad, end = pad, top = 6.dp, bottom = 48.dp),
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            error?.let { message ->
                item(span = { GridItemSpan(maxLineSpan) }) {
                    ErrorPane(message = message, onRetry = onRetry)
                }
            }

            // 播过的已经从下面这片内容里滤掉了（WatchedFilter.seenKeys），
            // 那"看到一半的怎么回去"就必须有明确入口，否则藏掉等于丢掉。
            if (hasContinue) {
                item(span = { GridItemSpan(maxLineSpan) }, key = "continue-watching") {
                    ContinueWatchingRow(
                        items = continueItems,
                        onResume = onResume,
                        entryRequester = entryRequester,
                        // 横向行里的卡片往下一按，焦点要落到内容墙首卡：几何焦点搜索跨不出 LazyRow。
                        onExitDown = { moveFocusTo(wallRequester) },
                        // 往上同理：不接的话会越过顶部页签、落到「热门」上。
                        onExitUp = headerExitUp,
                    )
                }
            }

            if (items.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.fillMaxWidth().height(220.dp), contentAlignment = Alignment.Center) {
                        // 正在取第一页时不能说"没有内容"——那句话会让人直接退出去。
                        if (loadingSection) {
                            Text(
                                text = "正在加载…",
                                style = WeftType.Body,
                                color = WeftColors.TextSecondary,
                            )
                        } else {
                            // 不是"还在加载"就必须给出口：一页没取到（超时/失败/确实空）时，
                            // 只写一句话会让遥控器无处可去——这里永远配一个能按的重试。
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = emptyHint,
                                    style = WeftType.Body,
                                    color = WeftColors.TextSecondary,
                                )
                                Spacer(Modifier.height(14.dp))
                                WeftButton(text = "重试", onClick = onRetry, tone = ButtonTone.Ghost)
                            }
                        }
                    }
                }
            }

            itemsIndexed(items, key = { _, item -> item.id.toString() }) { index, item ->
                // 只有第一张卡承担"冷启动落点"；「继续观看」在的时候它已经接走了。
                val isFirst = index == 0
                // 卡宽就吃这一格的实际宽度：列宽由 GridCells 均分，卡片跟着走。
                BoxWithConstraints {
                    PosterCard(
                        item = item,
                        onClick = { onOpen(item) },
                        width = maxWidth,
                        modifier = when {
                            // 反向同理：内容墙首卡往上，先回到「继续观看」首卡。
                            isFirst && hasContinue && entryRequester != null ->
                                Modifier.crossFocus(Key.DirectionUp) { moveFocusTo(entryRequester) }

                            // 没有「继续观看」时（热门页）往上就是分区行：几何搜索会一路飞到顶部页签，
                            // 把中间那一整行分区跳过去——真机上用户按 ↑ 会直接落在「推荐」上。
                            isFirst && headerExitUp != null ->
                                Modifier.crossFocus(Key.DirectionUp) { headerExitUp() }

                            else -> Modifier
                        },
                        focusRequester = if (isFirst) wallRequester else null,
                        entryFocus = isFirst && !hasContinue,
                        // 返回还焦点靠它落回"原来的位置"：看过即隐藏的墙里，原卡常常已经不在了。
                        focusIndex = index,
                    )
                }
            }

            if (loadingMore) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                        Text("正在加载更多…", style = WeftType.Body, color = WeftColors.TextSecondary)
                    }
                }
            }

            // 单个源挂了不盖整页，只在末尾交代一句「谁没来」，点一下重试。
            if (failedSources.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    SourceHealthBar(names = failedSources, onRetry = onRetry)
                }
            }

            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = WeftDimen.SectionGap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .width(24.dp)
                            .height(1.dp)
                            .background(WeftColors.OutlineSoft),
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = "Weft · 多源聚合",
                        style = WeftType.Mono,
                        color = WeftColors.TextDisabled,
                    )
                }
            }
        }
    }
}

/**
 * 胶囊：页签、分区 chip、搜索入口共用。
 *
 * 选中态用底色 + 描边双保险：只描边的话，电视上隔三米看不出哪个是当前分区。
 */
@Composable
internal fun Pill(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    small: Boolean = false,
    /** 这一枚的焦点入口：方向键桥要能把焦点直接放到它身上。 */
    focusRequester: FocusRequester? = null,
) {
    val bg by animateColorAsState(
        targetValue = if (selected) WeftColors.Accent.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.04f),
        label = "pillBg",
    )
    val fg = if (selected) WeftColors.Accent else WeftColors.TextSecondary
    FocusableSurface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        focusScale = 1.04f,
        glow = false,
        focusRequester = focusRequester,
        modifier = Modifier.height(if (small) 30.dp else 36.dp),
    ) {
        Row(
            modifier = Modifier
                // 只吃高度、不吃宽度：胶囊宽度必须跟着文字走。
                // 原来写 fillMaxSize，放进 Row 里第一个胶囊就把整行吃掉，
                // 「热门」和「搜索」被挤成 0 宽——电视上就是只剩一个巨大的「推荐」。
                .fillMaxHeight()
                .clip(RoundedCornerShape(50))
                .background(bg)
                .border(
                    width = 1.dp,
                    color = if (selected) WeftColors.Accent.copy(alpha = 0.55f) else WeftColors.Outline,
                    shape = RoundedCornerShape(50),
                )
                .padding(horizontal = if (small) 14.dp else 18.dp),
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
                style = WeftType.Label.copy(fontSize = if (small) 12.5.sp else 14.sp),
                color = if (selected) WeftColors.TextPrimary else fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun HomeSkeleton() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(WeftDimen.ScreenPadding),
    ) {
        Spacer(Modifier.height(70.dp))
        Text(
            text = "WEFT · 首页",
            style = WeftType.Mono.copy(fontSize = 11.sp, letterSpacing = 2.4.sp),
            color = WeftColors.Accent,
        )
        Spacer(Modifier.height(12.dp))
        Text("正在连接内容源", style = WeftType.Display, color = WeftColors.TextPrimary)
        Spacer(Modifier.height(8.dp))
        Text("正在织入你的片单…", style = WeftType.Body, color = WeftColors.TextSecondary)
        Spacer(Modifier.height(52.dp))
        dev.waylon.weft.ui.tv.SkeletonRow()
        Spacer(Modifier.height(44.dp))
        dev.waylon.weft.ui.tv.SkeletonRow(wide = true)
    }
}

/**
 * 首页顶部的「继续观看」。
 *
 * 为什么它必须存在：首页已经把播过的内容从内容墙里滤掉了（见 [WatchedFilter]），
 * 如果不给一个续播入口，"看了一半想接着看"就变成要去「我的 · 观看记录」翻——
 * 多两层导航，电视上用遥控器就是很贵的事。云视听、YouTube TV 也都是把续播放在首屏。
 *
 * 用 HistoryCard 而不是普通海报卡：那张卡自带进度条和"还剩多少"，
 * 用户一眼就能分清哪条是刚看了一半的。
 */

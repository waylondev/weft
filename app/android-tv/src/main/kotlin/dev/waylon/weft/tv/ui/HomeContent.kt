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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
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
import dev.waylon.weft.ui.tv.HistoryCard
import dev.waylon.weft.ui.tv.PosterCard
import dev.waylon.weft.ui.tv.WeftButton

@Composable
internal fun HomeContent(
    section: FeedSection?,
    continueItems: List<MediaItem>,
    showContinue: Boolean,
    onResume: (MediaItem) -> Unit,
    onOpen: (MediaItem) -> Unit,
    gridState: LazyGridState,
    firstCardRequester: FocusRequester?,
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

    // 快到尾部就要下一批：等真滑到最后一格才要，用户会看到空白等待。
    LaunchedEffect(gridState, section?.key, items.size) {
        snapshotFlow {
            val info = gridState.layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: 0) to info.totalItemsCount
        }.collect { (last, total) ->
            if (total > 0 && last >= total - 6) onLoadMore()
        }
    }

    BoxWithConstraints(modifier) {
        // 列数按"这一屏有多宽"算，而不是写死：同一个 APK 要落在 960dp 的盒子和 4K 电视上。
        // 手机横屏很矮，列数多一档，一屏能看见两排，不然一次只看到一排卡。
        val columns = when {
            maxWidth >= 1000.dp -> 6
            maxWidth >= 620.dp -> if (compact) 6 else 5
            else -> 4
        }
        val gap = WeftDimen.CardGap
        val cardWidth = ((maxWidth - pad * 2 - gap * (columns - 1)) / columns)
            .coerceIn(104.dp, 232.dp)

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
            if (showContinue && continueItems.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }, key = "continue-watching") {
                    ContinueWatchingRow(
                        items = continueItems,
                        onResume = onResume,
                        firstCardRequester = firstCardRequester,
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
                PosterCard(
                    item = item,
                    onClick = { onOpen(item) },
                    width = cardWidth,
                    focusRequester = if (isFirst && !showContinue) firstCardRequester else null,
                    entryFocus = isFirst,
                )
            }

            if (loadingMore) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                        Text("正在加载更多…", style = WeftType.Body, color = WeftColors.TextSecondary)
                    }
                }
            } else if (section != null && items.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.fillMaxWidth().padding(top = 4.dp), contentAlignment = Alignment.Center) {
                        // 键盘/遥控器到不了"滑到底"这个动作时，这里给一个能按的续页。
                        WeftButton(text = "加载更多", onClick = onLoadMore, tone = ButtonTone.Ghost)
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
                        text = "Weft · 多源聚合 · 经纬成布",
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

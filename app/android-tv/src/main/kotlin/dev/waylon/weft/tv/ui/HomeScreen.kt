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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.waylon.weft.core.model.FeedSection
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.tv.diag.Diag
import dev.waylon.weft.ui.tv.AmbientBackdrop
import dev.waylon.weft.ui.tv.ButtonTone
import dev.waylon.weft.ui.tv.ErrorPane
import dev.waylon.weft.ui.tv.FocusableSurface
import dev.waylon.weft.ui.tv.HistoryCard
import dev.waylon.weft.ui.tv.PosterCard
import dev.waylon.weft.ui.tv.WeftButton
import dev.waylon.weft.ui.tv.edgeFadeRight
import kotlinx.coroutines.delay

/**
 * 首页。
 *
 * 结构只有三层：**一级页签（推荐 / 热门）→ 分区 chip（仅热门）→ 一屏内容墙**。
 *
 * 旧版把 9 个分区各占一行竖着堆：一屏 3 行，九个分区就是三屏，用户每次打开都要先
 * "挑一行看"，而其中八行其实是同一批片子按类别切了一刀。改成"选类别，再看这一屏"之后，
 * 首页只承载一个决策点，内容也不是"往下一行行翻"，而是"选完就往下滑这一片"。
 *
 * 搜索留在顶部右侧：它是一个**动作**，不是一块内容，所以不占用页签、也不在首页塞输入框
 * （电视上打字贵，搜索页里已经有「一句话片单」这种真正的入口）。
 */
@Composable
fun HomeScreen(
    vm: HomeViewModel,
    onOpen: (MediaItem) -> Unit,
    onResume: (MediaItem) -> Unit,
    /** 点「搜索」：跳到搜索页。首页不自己渲染输入框。 */
    onSearch: () -> Unit = {},
    /** 再点一次「首页」= 回顶。 */
    reselectTick: Int = 0,
) {
    val state by vm.state.collectAsStateWithLifecycle()

    if (state.loading && state.sections.isEmpty()) {
        AmbientBackdrop(Modifier.fillMaxSize()) { HomeSkeleton() }
        return
    }

    // chip 与页签永远按"骨架"画：还没取到内容的分区也得在，否则用户会以为它没了。
    val tabs = remember(state.tabs, state.sections) {
        if (state.tabs.isNotEmpty()) state.tabs else state.sections
    }
    val recommendKey = remember(tabs) { HomeTabs.recommendOf(tabs)?.key }
    val hot = remember(tabs) { HomeTabs.hotOf(tabs) }
    val hotKey = state.hotKey.ifBlank { hot.firstOrNull()?.key.orEmpty() }
    val showHot = state.topTab == 1
    // 选中的 key 决定"现在该看哪一区"；内容按 key 去 sections 里取，取不到就是还没回来。
    val chosenKey = if (showHot) hotKey else recommendKey.orEmpty()
    val section = state.sections.firstOrNull { it.key == chosenKey }
    val sectionLoading = chosenKey.isNotEmpty() && chosenKey in state.loadingSections ||
        (section == null && chosenKey.isNotEmpty() && !state.loading)
    val gridState = vm.gridState(chosenKey.ifEmpty { HomeTabs.RECOMMEND })

    // 换页签 / 换分区要回顶：用户选「动画」是来看动画的，不该继承上一段的滚动位置。
    // 但"进详情再返回"不能回顶（gridState 挂在 VM 上），所以只在 key 真的变了时才滚。
    var lastKey by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(chosenKey) {
        if (chosenKey.isNotEmpty() && lastKey != null && chosenKey != lastKey) {
            runCatching { gridState.scrollToItem(0) }
        }
        lastKey = chosenKey
    }
    LaunchedEffect(reselectTick) {
        if (reselectTick > 0) runCatching { gridState.scrollToItem(0) }
    }

    // 手机横屏只有 ~390dp 高，电视约 540dp：顶部留白按视口给，别把第一排挤出去。
    val shortViewport = LocalConfiguration.current.screenHeightDp < 500
    val firstCardRequester = remember { FocusRequester() }
    val showContinue = !showHot && state.continueWatching.isNotEmpty()

    // 冷启动焦点：落在这一屏的第一张卡上，按确定就开始看。
    // 停在顶部页签的话，用户得先摸方向键才能开始，这是"打开就能用"和"打开还要找"的区别。
    // 数据是异步回来的、卡片也才刚进组合，一次性 request 常打在"还没绑上"的空档里，
    // 而且失败会被静默吞掉——所以重试几次，谁先成功谁算。
    LaunchedEffect(chosenKey, showContinue) {
        if (section == null && !showContinue) return@LaunchedEffect
        repeat(6) { attempt ->
            delay(if (attempt == 0) 400L else 300L)
            val ok = runCatching { firstCardRequester.requestFocus() }.isSuccess
            Diag.log("home", "冷启动焦点 attempt=$attempt ok=$ok")
            if (ok) return@LaunchedEffect
        }
    }

    AmbientBackdrop(modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            HomeTopBar(
                topTab = state.topTab,
                onTab = vm::selectTopTab,
                onSearch = onSearch,
                compact = shortViewport,
            )
            if (showHot && hot.isNotEmpty()) {
                ChipRow(
                    sections = hot,
                    selectedKey = chosenKey,
                    onSelect = vm::selectHotKey,
                    compact = shortViewport,
                )
            }
            HomeContent(
                section = section,
                continueItems = state.continueWatching,
                showContinue = showContinue,
                onResume = onResume,
                onOpen = onOpen,
                gridState = gridState,
                firstCardRequester = firstCardRequester,
                loadingMore = chosenKey in state.loadingMore,
                loadingSection = sectionLoading,
                emptyHint = if (!showHot && recommendKey == null) {
                    "这个源没有推荐流，去「热门」按分区看"
                } else {
                    "这个分区暂时没有内容"
                },
                onLoadMore = { section?.let { vm.loadMore(it.key) } },
                error = state.error,
                onRetry = vm::refresh,
                failedSources = if (state.loading) emptyList() else state.failedSources,
                compact = shortViewport,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/**
 * 顶部：两个一级页签 + 搜索。
 *
 * 页签用选中态而不是下划线：电视上离得远，一块有底色的胶囊比 1px 线更容易认。
 */
@Composable
private fun HomeTopBar(
    topTab: Int,
    onTab: (Int) -> Unit,
    onSearch: () -> Unit,
    compact: Boolean,
) {
    val pad = if (compact) 30.dp else WeftDimen.ScreenPadding
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = pad, end = pad, top = if (compact) 10.dp else 16.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Pill(text = "推荐", selected = topTab == 0, onClick = { onTab(0) })
        Pill(text = "热门", selected = topTab == 1, onClick = { onTab(1) })
        Spacer(Modifier.weight(1f))
        Pill(
            text = "搜索",
            selected = false,
            icon = Icons.Rounded.Search,
            onClick = onSearch,
        )
    }
}

/** 「热门」的分区选择：横排 chip，选中一项就换下面这一屏内容。 */
@Composable
private fun ChipRow(
    sections: List<FeedSection>,
    selectedKey: String,
    onSelect: (String) -> Unit,
    compact: Boolean,
) {
    val pad = if (compact) 30.dp else WeftDimen.ScreenPadding
    val listState = rememberLazyListState()
    // 选中项要始终在可视区里：分区多的时候（B 站自带 8 个），不然用户选完看不到自己选的是哪个。
    LaunchedEffect(selectedKey, sections.size) {
        val index = sections.indexOfFirst { it.key == selectedKey }
        if (index >= 0) runCatching { listState.animateScrollToItem(index) }
    }
    LazyRow(
        state = listState,
        contentPadding = PaddingValues(horizontal = pad, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .edgeFadeRight(),
    ) {
        items(sections, key = { it.key }) { section ->
            Pill(
                text = HomeTabs.labelOf(section),
                selected = section.key == selectedKey,
                onClick = { onSelect(section.key) },
                small = true,
            )
        }
    }
}

/**
 * 一屏内容墙。
 *
 * 全是同一种卡（竖版海报）铺成网格：这一屏只回答"这个分区里有什么"，
 * 不再混排行/直播/演示三种卡型——混排的代价是用户每换一行都要重新认一遍卡片长什么样。
 */
@Composable
private fun HomeContent(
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
                            Text(
                                text = emptyHint,
                                style = WeftType.Body,
                                color = WeftColors.TextSecondary,
                            )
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
private fun Pill(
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
                .fillMaxSize()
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
private fun HomeSkeleton() {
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
@Composable
private fun ContinueWatchingRow(
    items: List<MediaItem>,
    onResume: (MediaItem) -> Unit,
    firstCardRequester: FocusRequester? = null,
) {
    val listState = rememberLazyListState()
    Column {
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "继续观看",
                style = WeftType.Title,
                color = WeftColors.TextPrimary,
                maxLines = 1,
                softWrap = false,
            )
            Spacer(Modifier.width(14.dp))
            Text(
                text = "${items.size} 条",
                style = WeftType.Mono.copy(fontSize = 12.sp, letterSpacing = 1.sp),
                color = WeftColors.TextSecondary,
            )
        }
        Spacer(Modifier.height(10.dp))
        LazyRow(
            state = listState,
            horizontalArrangement = Arrangement.spacedBy(WeftDimen.CardGap),
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 1200.dp)
                .edgeFadeRight(),
        ) {
            items(items.size, key = { items[it].id.toString() }) { index ->
                val item = items[index]
                val modifier = if (index == 0 && firstCardRequester != null) {
                    Modifier.focusRequester(firstCardRequester)
                } else {
                    Modifier
                }
                HistoryCard(
                    item = item,
                    onClick = { onResume(item) },
                    modifier = modifier,
                )
            }
        }
        Spacer(Modifier.height(6.dp))
    }
}

/**
 * 源级健康提示。
 *
 * 多源聚合最容易骗人的地方：某个源超时了，它那一块内容就静默消失，
 * 用户以为"这个源里就这么点内容"，实际是没拿到。
 * 这里只交代"谁没来"和给一个重试，不弹红框、不盖内容。
 */
@Composable
private fun SourceHealthBar(
    names: List<String>,
    onRetry: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(6.dp)
                .height(6.dp)
                .background(WeftColors.Amber, CircleShape),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = "${names.joinToString("、")} 这次没响应，其他源的内容照常显示",
            style = WeftType.Label,
            color = WeftColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Spacer(Modifier.width(14.dp))
        WeftButton(
            text = "重试",
            onClick = onRetry,
            tone = ButtonTone.Ghost,
        )
    }
}

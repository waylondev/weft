package dev.waylon.weft.tv.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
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
import dev.waylon.weft.ui.tv.MetaChip
import dev.waylon.weft.ui.tv.PosterArt
import dev.waylon.weft.ui.tv.SectionRow
import dev.waylon.weft.ui.tv.WeftButton
import dev.waylon.weft.ui.tv.edgeFadeRight
import dev.waylon.weft.ui.tv.WideCard
import dev.waylon.weft.tv.ui.LocalUiScale
import kotlinx.coroutines.delay

@Composable
fun HomeScreen(
    vm: HomeViewModel,
    onOpen: (MediaItem) -> Unit,
    onResume: (MediaItem) -> Unit,
    /** 滚动位置由外层持有：进详情再返回时，用户还停在原来那一行。 */
    listState: LazyListState = rememberLazyListState(),
    /** 再点一次「首页」= 回顶。 */
    reselectTick: Int = 0,
) {
    val state by vm.state.collectAsStateWithLifecycle()

    if (state.loading && state.sections.isEmpty()) {
        AmbientBackdrop(Modifier.fillMaxSize()) { HomeSkeleton() }
        return
    }

    LaunchedEffect(reselectTick) {
        if (reselectTick > 0) listState.scrollToItem(0)
    }

    // 手机横屏只有 ~390dp 高，电视约 540dp：顶部留白按视口给，别把第一排挤出去。
    val shortViewport = LocalConfiguration.current.screenHeightDp < 500
    // 第一排第一张卡片的落点：遥控器冷启动直接停在这里。
    val firstRowRequester = remember { FocusRequester() }

    // 只有一行行内容，没有大图门面：首页就是"内容本身"，不做编辑推荐位。
    // 大图曾经存在的理由是"电视首屏需要一张能直接播的门面"，但它天然会和下面第一行重复，
    // 重复的东西越多，用户越觉得"这页是拿列表拼出来的"。删掉之后，打开就看内容。
    val ordered = remember(state.sections) {
        HomeOrdering.sections(state.sections).filter { it.items.isNotEmpty() }
    }

    // 冷启动焦点：直接落在第一排第一张卡片上，按确定就开始看。
    // 停在左侧导航的话，用户得先摸方向键才能开始，这是"打开就能用"和"打开还要找"的区别。
    //
    // 数据是异步回来的，卡片也才刚进入组合，一次性 request 经常打在"还没绑上"的空档里，
    // 而且失败会被静默吞掉——表现就是"打开后没有任何焦点，按右键反而跳到左侧栏"。
    // 所以这里重试几次，谁先成功谁算。
    val hasContinue = state.continueWatching.isNotEmpty()
    LaunchedEffect(ordered.isNotEmpty(), hasContinue) {
        if (ordered.isEmpty() && !hasContinue) return@LaunchedEffect
        repeat(6) { attempt ->
            kotlinx.coroutines.delay(if (attempt == 0) 400L else 300L)
            val ok = runCatching { firstRowRequester.requestFocus() }.isSuccess
            Diag.log("home", "冷启动焦点 attempt=$attempt ok=$ok")
            if (ok) return@LaunchedEffect
        }
    }

    AmbientBackdrop(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                top = if (shortViewport) 14.dp else 22.dp,
                bottom = 72.dp,
            ),
        ) {
            if (state.error != null) {
                item {
                    Box(Modifier.padding(horizontal = WeftDimen.ScreenPadding)) {
                        state.error?.let { ErrorPane(message = it, onRetry = vm::refresh) }
                    }
                }
            }

            // 播过的已经在下面各推荐行里被拿掉了（WatchedFilter.seenKeys），
            // 那"看到一半的怎么回去"就必须有一个明确入口，否则藏掉等于丢掉。
            // 这一行只放本机历史，不掺任何源的内容，因此不是编辑推荐位；
            // 顺序按最近看过的排，最多 12 条，滑到底也不会翻页。
            if (hasContinue) {
                item(key = "continue-watching") {
                    ContinueWatchingRow(
                        items = state.continueWatching,
                        onResume = onResume,
                        firstCardRequester = firstRowRequester,
                    )
                }
            }

            // 首页其余只有分类行：热门 → 各分区排行 → 全站 → 正在直播，和 B 站的浏览习惯一致。
            itemsIndexed(ordered, key = { _, s -> s.key }) { index, section ->
                SectionRowBlock(
                    section = section,
                    onOpen = onOpen,
                    vm = vm,
                    listState = vm.rowState(section.key),
                    firstCardRequester = if (index == 0 && !hasContinue) firstRowRequester else null,
                )
            }

            // 单个源挂了不盖整页，只在行首交代一句「谁没来」，点一下重试。
            // 以前是静默缺席：用户以为这个源里就这些片，实际是请求失败了。
            if (state.failedSources.isNotEmpty() && !state.loading) {
                item {
                    SourceHealthBar(
                        names = state.failedSources,
                        onRetry = vm::refresh,
                    )
                }
            }

            item {
                Spacer(Modifier.height(WeftDimen.SectionGap))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = WeftDimen.ScreenPadding),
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

/** 行标题：左侧薄荷短竖线作为视觉锚点，右侧跟数量，比纯文字更有编辑感。 */
@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    count: Int? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(3.dp)
                .height(20.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(
                    Brush.verticalGradient(listOf(WeftColors.Accent, WeftColors.AccentDeep)),
                ),
        )
        Spacer(Modifier.width(12.dp))
        Text(text = title, style = WeftType.Title, color = WeftColors.TextPrimary)
        count?.let {
            Spacer(Modifier.width(10.dp))
            // 裸数字（"16"）看着像编号，加个单位才读得懂"这一行有 16 条"
            Text(
                text = "$it 条",
                style = WeftType.Mono.copy(fontSize = 11.sp, letterSpacing = 0.6.sp),
                color = WeftColors.TextDisabled,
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

/** 一行内容区（标题 + 横向卡片）。 */
/**
 * 首页顶部的「继续观看」。
 *
 * 为什么它必须存在：首页已经把播过的内容从各推荐行里滤掉了（见 [WatchedFilter]），
 * 如果不给一个续播入口，"看了一半想接着看"就变成要去「我的 · 观看记录」翻——
 * 多两层导航，电视上用遥控器就是很贵的事。云视听、YouTube TV 也都是把续播放在首行。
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
        Spacer(Modifier.height(WeftDimen.SectionGap))
        Row(
            modifier = Modifier.padding(horizontal = WeftDimen.ScreenPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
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
        Spacer(Modifier.height(12.dp))
        LazyRow(
            state = listState,
            contentPadding = PaddingValues(horizontal = WeftDimen.ScreenPadding),
            horizontalArrangement = Arrangement.spacedBy(WeftDimen.CardGap),
            modifier = Modifier.edgeFadeRight(),
        ) {
            itemsIndexed(items, key = { _, item -> item.id.toString() }) { index, item ->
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
    }
}

@Composable
private fun SectionRowBlock(
    section: FeedSection,
    firstCardRequester: FocusRequester? = null,
    onOpen: (MediaItem) -> Unit,
    vm: HomeViewModel,
    listState: LazyListState,
) {
    Spacer(Modifier.height(WeftDimen.SectionGap))
    SectionRow(
        title = section.title,
        items = section.items,
        onItemClick = onOpen,
        listState = listState,
        modifier = Modifier.padding(horizontal = WeftDimen.ScreenPadding),
        onReachEnd = { vm.loadMore(section.key) },
        firstCardRequester = firstCardRequester,
    )
}

/**
 * 源级健康提示。
 *
 * 多源聚合最容易骗人的地方：某个源超时了，那一行就静默消失，
 * 用户以为"这个源里就这么点内容"，实际是没拿到。
 * 这里只交代"谁没来"和给一个重试，不弹红框、不盖内容——
 * 别的源还好好的，没必要用一条错误把整页变成故障现场。
 */
@Composable
private fun SourceHealthBar(
    names: List<String>,
    onRetry: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = WeftDimen.ScreenPadding, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(6.dp)
                .height(6.dp)
                .background(WeftColors.Amber, RoundedCornerShape(50)),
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

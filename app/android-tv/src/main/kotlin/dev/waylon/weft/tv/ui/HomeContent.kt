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
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.waylon.weft.core.model.ContentState
import dev.waylon.weft.core.model.EmptyReason
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.model.PagedState
import dev.waylon.weft.core.model.StateAction
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.FocusMemory
import dev.waylon.weft.ui.tv.FocusOnReady
import dev.waylon.weft.ui.tv.FocusableSurface
import dev.waylon.weft.ui.tv.PagedFooter
import dev.waylon.weft.ui.tv.PosterCard
import dev.waylon.weft.ui.tv.StateHost
import dev.waylon.weft.ui.tv.loadMoreNearEnd

/**
 * 首页分区内容墙。
 *
 * 加载 / 错误 / 空 / 内容四态统一由 [StateHost] 承载（与搜索、库、详情、播放同一套公共组件），
 * 本组件只负责「有数据时」的网格密度、卡片焦点与墙尾分页 / 源健康提示，不再自造状态分支。
 *
 * 焦点走 Compose 原生机制：每张 [PosterCard] 都是真实可聚焦节点，方向键由框架几何导航，
 * 滚动统一走 [WallFocusScope] 的 pivot（焦点行稳定在视口约 30%，贴底时下方仍露出下一排，
 * 避免几何搜索找不到下一行而回退成同排横跳）。唯一显式焦点桥是「第一行按上」：用
 * [focusProperties] 声明式指向分区行当前 chip；无卡片的错误 / 空态，UP 也回到 chip。
 */
@Composable
internal fun HomeContent(
    wall: ContentState<List<MediaItem>>,
    onOpen: (MediaItem) -> Unit,
    gridState: LazyGridState,
    firstCardRequester: FocusRequester,
    firstRowUpRequester: FocusRequester,
    /** 错误 / 空态主按钮（重试 / 去配置）的焦点入口，分区行 DOWN 桥在无卡片时落到它。 */
    actionFocusRequester: FocusRequester,
    onZone: (HomeZone) -> Unit,
    pagedState: PagedState,
    onRetryLoadMore: () -> Unit,
    onLoadMore: () -> Unit,
    endHint: String? = null,
    failedSources: List<String> = emptyList(),
    onRetry: () -> Unit,
    onAction: (StateAction) -> Unit = {},
    onBack: () -> Unit = {},
    compact: Boolean,
    loadingLabel: String = "正在加载这个分区…",
    /** 从分区行按 DOWN 进入的信号（每次自增）；>0 且首卡就绪时把焦点送进第一卡。 */
    entrySignal: Int = 0,
    onEntryLanded: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val pad = if (compact) 30.dp else WeftDimen.ScreenPadding

    // 续页靠滑到底自动触发，和搜索结果、我的库同一处逻辑；这里不摆「加载更多」按钮。
    val hasContent = wall is ContentState.Success || wall is ContentState.Refreshing
    gridState.loadMoreNearEnd(
        enabled = hasContent,
        onLoadMore = onLoadMore,
    )
    // 慢加载时用户已按 DOWN：首卡挂载后由 FocusOnReady 重试落焦，真正聚焦后清掉进入信号。
    var firstCardFocused by remember { mutableStateOf(false) }

    BoxWithConstraints(
        // 内容墙区域：任意卡片 / 重试按钮持焦都算 Wall 层，BACK 先回分区行而不是退出。
        modifier.onFocusChanged { if (it.hasFocus) onZone(HomeZone.Wall) },
    ) {
        // 列数按"这一屏有多宽"算，而不是写死：同一个 APK 要落在 960dp 的盒子和 4K 电视上。
        val columns = WallGrid.columns(maxWidth, compact)
        val gap = WeftDimen.CardGap
        // 格宽自己算：LazyVerticalGrid 只负责摆格子，卡片要知道自己到底多宽多高。
        val cellWidth = (maxWidth - pad * 2 - gap * (columns - 1)) / columns
        // 封面按 16:9 是理想值；但一屏必须完整放下两排，高度反推统一走 WallGrid，
        // 搜索结果墙共用同一套密度：高屏（85 寸）走 16:9，矮屏（手机横屏）自动收矮。
        val gapV = 18.dp
        val coverHeight = WallGrid.fitCoverHeight(
            cellWidth = cellWidth,
            availableHeight = maxHeight - 6.dp - 48.dp,
            verticalGap = gapV,
        )

        // 无卡片时 UP 回到分区行：错误 / 空态按钮拿到焦点后，遥控器能原路返回。
        val stateUpBridge = Modifier.onPreviewKeyEvent { event ->
            if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionUp) {
                firstRowUpRequester.requestFocus()
                true
            } else {
                false
            }
        }

        StateHost(
            state = wall,
            onRetry = onRetry,
            onAction = onAction,
            onBack = onBack,
            actionFocusRequester = actionFocusRequester,
            compact = compact,
            loadingLabel = loadingLabel,
            // 未配置（无启用源 / 未加播单）必须让位给 StateHost 按 Unconfigured 出的
            // 「去配置 · 源管理」引导，不能被普通空分区文案覆盖；仅普通空分区用首页语境文案。
            emptyTitle = if (wall is ContentState.Empty && wall.reason == EmptyReason.NoData) {
                "这个分区暂时没有内容"
            } else {
                null
            },
            emptyHint = if (wall is ContentState.Empty && wall.reason == EmptyReason.NoData) {
                "换个分区看看，或稍后再来。"
            } else {
                null
            },
            emptyRetry = true,
            entrySignal = entrySignal.takeIf { it > 0 },
            // 错误/空态的「重试 / 去配置」只是等待用户动作的中间落点：按钮落焦后**不**清除进入信号，
            // 这样用户点重试、内容墙切到 Success 后，下方首卡 FocusOnReady 仍能凭同一信号接焦。
            // 信号清除只由首卡真正落焦时的 onLanded（见下）负责。
            onEntryLanded = {},
            modifier = if (hasContent) Modifier else stateUpBridge,
        ) { items ->
            if (entrySignal > 0) {
                FocusOnReady(
                    requester = firstCardRequester,
                    key = entrySignal,
                    isFocused = { firstCardFocused },
                    onLanded = onEntryLanded,
                )
            }
            WallFocusScope {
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
                        // 因此 BACK 回分区再 DOWN 能回到离开时的卡，而不是永远第一张。
                        focusRequester = if (index == 0) firstCardRequester else null,
                        focusIndex = index,
                        showBadge = false,
                        onFocused = { focused ->
                            if (index == 0) firstCardFocused = focused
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

                // 分页加载 / 失败只在墙尾；有卡片时才会进入这个网格。
                if (pagedState is PagedState.Loading || pagedState is PagedState.Error) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        PagedFooter(
                            state = pagedState,
                            onRetry = onRetryLoadMore,
                        )
                    }
                }

                // 部分源失败的弱提示：网格只在有内容时组合，天然满足「有内容才显示」，
                // 不会与中央错误态同时出现两个重试入口（真机复现过两个异常同屏）。
                if (failedSources.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        SourceHealthBar(names = failedSources, onRetry = onRetry)
                    }
                }
            }
            }
        }

        // 「到底了」贴在墙的下沿：末卡滚进视口（或已滚到底）才浮出来，避免首屏挡内容。
        val itemsForHint = when (wall) {
            is ContentState.Success -> wall.data
            is ContentState.Refreshing -> wall.data
            else -> emptyList()
        }
        val lastCardIndex = itemsForHint.lastIndex
        // 滚动时 layoutInfo 每帧变化，用 derivedStateOf 收敛：仅当「末卡是否可见」翻转时才重组，
        // 避免整个内容墙在滚动帧反复重组（低端电视盒子尤其敏感）。
        val lastCardVisible by remember(gridState, lastCardIndex) {
            derivedStateOf {
                lastCardIndex >= 0 &&
                    gridState.layoutInfo.visibleItemsInfo.any { it.index == lastCardIndex }
            }
        }
        if (endHint != null && itemsForHint.isNotEmpty() &&
            pagedState !is PagedState.Loading && pagedState !is PagedState.Error && lastCardVisible
        ) {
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

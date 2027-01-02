package dev.waylon.weft.tv.ui

import android.os.SystemClock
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.PlayArrow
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.collect
import dev.waylon.weft.core.model.Episode
import dev.waylon.weft.core.model.MediaDetail
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.ButtonTone
import dev.waylon.weft.ui.tv.FocusableSurface
import dev.waylon.weft.ui.tv.WeftButton

/** 左栏分组列表固定宽度：放得下「纪录片」这类三字分组名 + 频道数。 */
private val GroupRailWidth = 176.dp
private val ChannelMinWidth = 200.dp
private val ChannelCellHeight = 60.dp
private val ChannelGap = 10.dp

/**
 * 左栏「焦点移到即过滤」只响应遥控器方向键导航。
 *
 * 从播放页返回 / 详情子树重建时，Compose 会把焦点程序化回填到左栏第一项（「全部」），
 * 若这种获焦也触发选组，用户离开时选中的分组会被覆盖成「全部」，网格与焦点位置一起错位。
 * 用一个很短的时间窗区分「用户刚按过方向键」与「程序化抢焦」：方向键按下武装，
 * 返回 / 确认等非方向键解除武装（确认进播放后立刻返回也不会沿用旧武装）。
 */
internal fun updateGroupNavStamp(
    currentMs: Long,
    isDirectionKey: Boolean,
    isDismissKey: Boolean,
    nowMs: Long,
): Long = when {
    isDirectionKey -> nowMs
    isDismissKey -> 0L
    else -> currentMs
}

internal fun isUserGroupNavFocus(
    lastDirectionMs: Long,
    nowMs: Long,
    windowMs: Long = 450L,
): Boolean = nowMs - lastDirectionMs in 0..windowMs

/**
 * 直播播单容器的一屏频道浏览：紧凑顶栏 + 左分组 / 右频道。
 *
 * 旧实现把「分组横滑 chip + 频道网格」塞进整页纵向滚动长列，头部占掉大半屏、
 * 首屏只剩一行频道，28 个分组还要横向滑。这里改成电视直播常见的两栏：
 * 左栏分组（焦点移到即过滤，不强制确认），右栏当前分组的频道网格，两栏各自滚动、
 * 外层不再滚动，避免嵌套滚动把焦点吞掉。只有一个分组时隐藏左栏，频道直接平铺。
 *
 * 焦点闭环：顶栏「进入直播」↓ 到右栏首格；右栏每行首列 ← 回左栏当前分组；
 * 左栏 ↑ 回顶栏主按钮、→ 进右栏；右栏首行 ↑ 回顶栏，末行 ↓ 停住。
 */
@Composable
internal fun LiveChannelBrowser(
    detail: MediaDetail,
    favorite: Boolean,
    onToggleFavorite: () -> Unit,
    onPlay: (Episode?) -> Unit,
    playRequester: FocusRequester,
    firstChannelRequester: FocusRequester,
    selectedKey: String,
    onSelectGroup: (String) -> Unit,
    gridFirstIndex: Int,
    gridFirstOffset: Int,
    onGridScroll: (Int, Int) -> Unit,
    groupFirstIndex: Int,
    groupFirstOffset: Int,
    onGroupScroll: (Int, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val groups = remember(detail.episodes) { buildChannelGroups(detail.episodes) }
    val hasGroups = groups.size > 1
    val channels = remember(detail.episodes, selectedKey) {
        channelsForGroup(detail.episodes, selectedKey)
    }

    // 滚动位置由 VM 持有（见 DetailViewModel.liveGridFirst* / liveGroupFirst*）：播放页返回、
    // 子树重建时用离开时的下标/偏移作为初始位置，BACK 回来左右两栏都停在原处。
    val gridState = rememberLazyGridState(
        initialFirstVisibleItemIndex = gridFirstIndex.coerceAtLeast(0),
        initialFirstVisibleItemScrollOffset = gridFirstOffset.coerceAtLeast(0),
    )
    val groupListState = rememberLazyListState(
        initialFirstVisibleItemIndex = groupFirstIndex.coerceAtLeast(0),
        initialFirstVisibleItemScrollOffset = groupFirstOffset.coerceAtLeast(0),
    )

    // 滚动高频回写 VM 的普通字段（不进 StateFlow、不触发重组）。
    LaunchedEffect(gridState) {
        snapshotFlow {
            gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset
        }.collect { (index, offset) -> onGridScroll(index, offset) }
    }
    LaunchedEffect(groupListState) {
        snapshotFlow {
            groupListState.firstVisibleItemIndex to groupListState.firstVisibleItemScrollOffset
        }.collect { (index, offset) -> onGroupScroll(index, offset) }
    }

    // 最近一次「用户按方向键」的时间戳（普通数组，不驱动重组）。左栏获焦即选组前用它判定
    // 这次获焦是不是用户导航；程序化焦点回填 / 返回恢复不会武装，避免覆盖离开时的分组。
    val directionStamp = remember { longArrayOf(0L) }

    // 仅用于命令式定向请求焦点，不驱动重组，用普通 map 即可；
    // 左栏项被 Lazy 回收后 requester 仍保留，回到该组时复用。
    val groupRequesters = remember { HashMap<String, FocusRequester>() }

    // 仅在用户主动切换分组时把右栏带回第一行；首次组合（含从播放页返回、grid 位置已恢复）
    // 不能强制滚顶，否则 BACK 回来永远停在第一行。lastGroupKey 不保存：返回重建时它初始化为
    // 当前分组，首次 effect 判等跳过；用户切换后才不等并滚顶。
    var lastGroupKey by remember { mutableStateOf(selectedKey) }
    LaunchedEffect(selectedKey) {
        if (selectedKey == lastGroupKey) return@LaunchedEffect
        lastGroupKey = selectedKey
        gridState.scrollToItem(0)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = WeftDimen.ScreenPadding)
            .padding(top = 34.dp, bottom = 18.dp)
            // 只做「用户是否在用方向键导航」的记账，不消费事件，默认焦点移动照常。
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown) {
                    val k = event.key
                    val isDirection = k == Key.DirectionUp || k == Key.DirectionDown ||
                        k == Key.DirectionLeft || k == Key.DirectionRight
                    val isDismiss = k == Key.Back || k == Key.DirectionCenter || k == Key.Enter
                    directionStamp[0] = updateGroupNavStamp(
                        directionStamp[0],
                        isDirection,
                        isDismiss,
                        SystemClock.uptimeMillis(),
                    )
                }
                false
            },
    ) {
        // 紧凑顶栏：直播标识 + 标题 / 频道数，右侧主操作。
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(WeftColors.Accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.LiveTv,
                    contentDescription = null,
                    tint = WeftColors.Accent,
                    modifier = Modifier.size(26.dp),
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = detail.title,
                    style = WeftType.Title.copy(fontSize = 19.sp),
                    color = WeftColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = if (hasGroups) {
                        "共 ${detail.episodes.size} 个频道 · ${groups.size - 1} 个分组"
                    } else {
                        "共 ${detail.episodes.size} 个频道"
                    },
                    style = WeftType.Label.copy(fontSize = 13.sp),
                    color = WeftColors.TextSecondary,
                    maxLines = 1,
                )
            }
            WeftButton(
                text = "进入直播",
                icon = Icons.Rounded.PlayArrow,
                onClick = { onPlay(detail.episodes.firstOrNull()) },
                focusRequester = playRequester,
                entryFocus = true,
                entryPrimary = true,
                modifier = Modifier.focusProperties { down = firstChannelRequester },
            )
            WeftButton(
                text = if (favorite) "已收藏" else "收藏",
                icon = if (favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                tone = ButtonTone.Ghost,
                active = favorite,
                onClick = onToggleFavorite,
                modifier = Modifier.focusProperties { down = firstChannelRequester },
            )
        }

        Spacer(Modifier.height(16.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (hasGroups) {
                LazyColumn(
                    state = groupListState,
                    modifier = Modifier
                        .width(GroupRailWidth)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(WeftDimen.RadiusCard))
                        .background(WeftColors.Surface)
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    contentPadding = PaddingValues(bottom = 4.dp),
                ) {
                    items(groups, key = { it.key }) { group ->
                        // FocusRequester 必须在 remember 中构造（lint RememberInComposition）；
                        // groupRequesters 是跨 Lazy 回收的注册表，回到该组时 getOrPut 复用同一实例。
                        val groupRequester = remember(group.key) {
                            groupRequesters.getOrPut(group.key) { FocusRequester() }
                        }
                        val isFirst = group.key == groups.first().key
                        val isLast = group.key == groups.last().key
                        LiveGroupRow(
                            group = group,
                            selected = group.key == selectedKey,
                            focusRequester = groupRequester,
                            onSelect = { onSelectGroup(group.key) },
                            allowFocusSelect = {
                                isUserGroupNavFocus(directionStamp[0], SystemClock.uptimeMillis())
                            },
                            modifier = Modifier.focusProperties {
                                if (isFirst) up = playRequester
                                if (isLast) down = FocusRequester.Cancel
                                left = FocusRequester.Cancel
                                right = firstChannelRequester
                            },
                        )
                    }
                }
            }

            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            ) {
                val columns = ((maxWidth + ChannelGap) / (ChannelMinWidth + ChannelGap))
                    .toInt()
                    .coerceIn(2, 5)
                if (channels.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            "这个分组暂无频道",
                            style = WeftType.Body,
                            color = WeftColors.TextDisabled,
                        )
                    }
                } else {
                    val lastRowStart = ((channels.size - 1) / columns) * columns
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(columns),
                        state = gridState,
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.spacedBy(ChannelGap),
                        verticalArrangement = Arrangement.spacedBy(ChannelGap),
                        contentPadding = PaddingValues(bottom = 4.dp),
                    ) {
                        itemsIndexed(channels, key = { _, episode -> episode.id }) { index, episode ->
                            val colIndex = index % columns
                            // 「全部」视图每张卡标注所属分组（空 group-title 兜底为「未分类」）；
                            // 已在具体分组内时左栏已表明分组，卡片不再重复这行小字。
                            val groupLabel = if (selectedKey == GROUP_ALL) {
                                groups.firstOrNull {
                                    it.key == channelGroupKey(episode.subtitle)
                                }?.label
                            } else {
                                null
                            }
                            LiveChannelCard(
                                episode = episode,
                                groupLabel = groupLabel,
                                onClick = { onPlay(episode) },
                                focusRequester = if (index == 0) firstChannelRequester else null,
                                focusKey = episode.id,
                                focusIndex = index,
                                restoreScope = selectedKey,
                                modifier = Modifier.focusProperties {
                                    // 第一行 ↑ 回顶栏主操作；每行最左列 ← 回分组栏。
                                    if (index < columns) up = playRequester
                                    if (colIndex == 0 && hasGroups) {
                                        left = groupRequesters[selectedKey] ?: FocusRequester.Cancel
                                    }
                                    // 最后一行 ↓ 停在频道网格，不跳到背景。
                                    if (index >= lastRowStart) down = FocusRequester.Cancel
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveGroupRow(
    group: ChannelGroup,
    selected: Boolean,
    focusRequester: FocusRequester,
    onSelect: () -> Unit,
    /** 这次获焦是否来自用户方向键导航；程序化焦点回填 / 返回恢复时为 false。 */
    allowFocusSelect: () -> Boolean,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val background = when {
        focused -> WeftColors.Accent.copy(alpha = 0.20f)
        selected -> WeftColors.Accent.copy(alpha = 0.12f)
        else -> Color.Transparent
    }
    val borderColor = when {
        focused -> WeftColors.Accent
        selected -> WeftColors.Accent.copy(alpha = 0.40f)
        else -> Color.Transparent
    }
    FocusableSurface(
        onClick = onSelect,
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(background)
            .border(1.dp, borderColor, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp),
        shape = RoundedCornerShape(10.dp),
        focusScale = 1.03f,
        glow = false,
        chrome = false,
        focusRequester = focusRequester,
        onFocused = { isFocused ->
            focused = isFocused
            // 焦点移到哪个分组就过滤哪个，不必再按确认；确认键仍可用于进入右栏。
            // 但程序化获焦（返回恢复 / 系统回填到第一项）不触发，避免覆盖用户离开时的分组；
            // 触摸点击走 onClick=onSelect，不受这道门控影响。
            if (isFocused && allowFocusSelect()) onSelect()
        },
    ) {
        Row(
            Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = group.label,
                style = WeftType.Label.copy(fontSize = 14.sp),
                color = if (focused || selected) WeftColors.TextPrimary else WeftColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = group.count.toString(),
                style = WeftType.Mono.copy(fontSize = 12.sp),
                color = WeftColors.TextDisabled,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun LiveChannelCard(
    episode: Episode,
    groupLabel: String?,
    onClick: () -> Unit,
    focusRequester: FocusRequester? = null,
    focusKey: String? = null,
    focusIndex: Int? = null,
    restoreScope: String? = null,
    modifier: Modifier = Modifier,
) {
    FocusableSurface(
        onClick = onClick,
        modifier = modifier.height(ChannelCellHeight),
        shape = RoundedCornerShape(12.dp),
        focusScale = 1.04f,
        glow = false,
        focusRequester = focusRequester,
        focusKey = focusKey,
        focusIndex = focusIndex,
        restoreScope = restoreScope,
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = episode.title,
                style = WeftType.Label.copy(fontSize = 14.sp),
                color = WeftColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!groupLabel.isNullOrBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = groupLabel,
                    style = WeftType.Label.copy(fontSize = 11.sp),
                    color = WeftColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

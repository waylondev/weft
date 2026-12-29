package dev.waylon.weft.tv.ui

import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.input.pointer.pointerInput
import dev.waylon.weft.ui.tv.GlassPanel
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.provider.SearchSort
import dev.waylon.weft.ui.tokens.LocalCompactUi
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.ButtonTone
import dev.waylon.weft.ui.tv.FocusOnReady
import dev.waylon.weft.ui.tv.KeywordChip
import dev.waylon.weft.ui.tv.MetaChip
import dev.waylon.weft.ui.tv.PosterCard
import dev.waylon.weft.ui.tv.WeftButton
import dev.waylon.weft.ui.tv.loadMoreNearEnd
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/**
 * 结果区。
 *
 * 三组筛选曾经常驻在结果上方，把结果墙压成一条缝——用户原话是「这也太难用了」。
 * 电视应用的标准做法是给一个「筛选」入口：默认只占一行，点开才展开条件，收起后结果墙独占整屏。
 * 已生效的条件会写回按钮标题（「筛选 · 番剧 · 最多播放」），用户随时知道自己看的是什么条件下的结果。
 */
@Composable
internal fun ResultsBlock(
    vm: SearchViewModel,
    state: SearchViewModel.UiState,
    onOpen: (MediaItem) -> Unit,
    gridState: androidx.compose.foundation.lazy.grid.LazyGridState,
    gridRequester: FocusRequester,
    filterRequester: FocusRequester,
    catRequester: FocusRequester,
    sortRequester: FocusRequester,
    durationRequester: FocusRequester,
    /** 工具条再按「上」回到源分段条（只有一个可搜索源时回到输入框）。 */
    onToolbarUp: () -> Unit,
) {
    // 结果墙走应用自持游标，和首页同一套。
    //
    // 起因是真机实测：系统焦点在排序行和卡片之间会自己乱跳——在「综合」上按右键，
    // 焦点没有落到旁边的「最多播放」，而是直接进了第二张卡；接着按确认打开的是视频，
    // 排序根本没换。这类"半失灵"只有把整层的按键收进一个地方才能根治：
    // 卡片不再参与系统焦点，高亮只跟着下面的 cur 走。
    var wallActive by remember { mutableStateOf(false) }
    var cur by remember { mutableIntStateOf(0) }
    // 换排序 / 换源之后焦点会被重组打回输入框。
    //
    // 那枚胶囊的选中态一变，绑在它身上的 requester 就重挂到新节点上，老节点消失，
    // 系统焦点跟着丢——用户看到的是"按了确认，光标跳回上面的搜索框"。
    // 这里只在"用户刚操作过"的时候补一次落点（首次进结果页不补，落点是结果墙）。
    var sortTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(state.filter.sort) { sortTick++ }
    FocusOnReady(requester = gridRequester, key = if (sortTick > 1) sortTick else null, intervalMs = 60)
    var focusedIndex by remember { mutableStateOf(-1) }
    var picker by remember { mutableStateOf(Picker.NONE) }

    val panelOpen = state.filterPanelOpen

    // 摘要由 UiState 统一算：结果头、空态、筛选按钮同一份，改文案不会漏。
    val summary = state.filterSummary

    // 收起只管关；焦点回「筛选」由上层 SearchScreen 统一处理（它比结果区活得久）
    fun closePanel() {
        vm.setFilterPanelOpen(false)
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            // 顶部只留一条工具条：结果数 + 两个「当前值」下拉 + 筛选。
            //
            // 之前「排序」「来源」是两排平铺的胶囊：样式和下面的卡片没区别、还各吃一行。
            // 手机横屏可用高度只有 ~300dp，两排胶囊就吃掉近三分之一屏，结果墙只剩一条缝。
            // 现在两个维度都收成「源 · 全部」「排序 · 综合」这种"标签 + 当前值"的下拉：
            // 一个是看哪个源、一个是按什么排，形状一样但文字自带标签，不会混；
            // 源以后加到十个，也只是下拉里多几项，顶栏永远一条。
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.onPreviewKeyEvent { event ->
                    // 工具条是结果墙上方最后一排：在排序/筛选上按「上」回到源分段（或输入框）。
                    if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionUp) {
                        onToolbarUp()
                        true
                    } else {
                        false
                    }
                },
            ) {
                Text(
                    text = "${state.results.size} 个结果",
                    style = WeftType.Title.copy(fontSize = 20.sp),
                    color = WeftColors.TextPrimary,
                )
                Spacer(Modifier.width(14.dp))
                WeftButton(
                    text = "排序 · ${state.filter.sort.label}",
                    tone = ButtonTone.Ghost,
                    focusRequester = sortRequester,
                    onClick = { picker = Picker.SORT },
                )
                Spacer(Modifier.weight(1f))
                if (state.loading) {
                    Text("正在刷新…", style = WeftType.Body, color = WeftColors.Accent)
                    Spacer(Modifier.width(12.dp))
                }
                WeftButton(
                    text = if (summary.isBlank()) "筛选" else "筛选 · $summary",
                    icon = Icons.Rounded.Tune,
                    tone = ButtonTone.Ghost,
                    focusRequester = filterRequester,
                    onClick = { vm.setFilterPanelOpen(true) },
                )
            }

            // 只在"筛选没说全"的时候才解释：源不认这个约束时，结果里会混进超长的，
            // 那是用户唯一需要知道的例外。全部命中就不必占一行字。
            val beyond = state.results.size - state.withinDuration
            if (state.filter.maxDurationSec != null && beyond > 0) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "「${summary}」命中 ${state.withinDuration} 条 · 另 $beyond 条超出时长（该源不按时长过滤）",
                    style = WeftType.Body,
                    color = WeftColors.TextDisabled,
                )
            }


            Spacer(Modifier.height(14.dp))
            // 滚到底自动续页：电视上让人为了"看更多"再去按一次按钮是反的，
            BoxWithConstraints(Modifier.weight(1f)) {
                val wallColumns = WallGrid.columns(maxWidth, LocalCompactUi.current)
                val last = (state.visible.size - 1).coerceAtLeast(0)
                // 游标不能停在被刷掉的位置上：结果换了一批就夹回最后一张
                LaunchedEffect(state.visible.size) { if (cur > last) cur = last }
                // 游标滚出视野才动滚动：每次按键都 scrollToItem 会让画面一跳一跳
                LaunchedEffect(cur, wallActive) {
                    if (!wallActive) return@LaunchedEffect
                    val info = gridState.layoutInfo
                    val visible = info.visibleItemsInfo.map { it.index }
                    if (cur !in visible) runCatching { gridState.scrollToItem(cur) }
                }
                // 续页跟首页一样靠滑到底自动来，不再让人停下去找按钮
                gridState.loadMoreNearEnd(enabled = state.hasMore && state.results.isNotEmpty(), onLoadMore = vm::loadMore)
                // 接近尾部就顺手续一页：自持游标下"滑到底"由我们算，不靠网格的滚动事件
                LaunchedEffect(cur, state.hasMore, state.visible.size) {
                    if (state.hasMore && cur >= state.visible.size - wallColumns * 2) vm.loadMore()
                }
                LazyVerticalGrid(
                    columns = GridCells.Fixed(wallColumns),
                    state = gridState,
                    modifier = Modifier
                        .fillMaxSize()
                        .focusRequester(gridRequester)
                        .onFocusChanged { wallActive = it.isFocused }
                        .onPreviewKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            if (!wallActive) return@onPreviewKeyEvent false
                            when (event.key) {
                                Key.DirectionLeft -> {
                                    if (cur > 0) cur--
                                    true
                                }
                                Key.DirectionRight -> {
                                    if (cur < last) cur++
                                    true
                                }
                                Key.DirectionDown -> {
                                    if (cur + wallColumns <= last) cur += wallColumns
                                    true
                                }
                                // 第一行按「上」回到结果头，而不是被左侧导航抢走；往下翻过之后逐行往回走
                                Key.DirectionUp -> {
                                    if (cur >= wallColumns) {
                                        cur -= wallColumns
                                    } else {
                                        // 先回排序行（它在结果头和卡片之间），再往上才是「筛选」
                                        wallActive = false
                                        runCatching { sortRequester.requestFocus() }
                                    }
                                    true
                                }
                                Key.DirectionCenter, Key.Enter -> {
                                    state.visible.getOrNull(cur)?.let(onOpen)
                                    true
                                }
                                else -> false
                            }
                        }
                        .focusable(),
                    // 左右各留 10dp：卡片聚焦会放大约 1.04 倍并上浮，不留余量时第一列/最后一列会被屏幕边缘裁掉
                    contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(WeftDimen.CardGap),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    gridItems(state.visible, key = { it.id.toString() }) { item ->
                        val index = state.visible.indexOf(item)
                        BoxWithConstraints {
                            PosterCard(
                                item = item,
                                onClick = {
                                    // 手指点也算：先把这个位置记成游标，再打开
                                    cur = index
                                    onOpen(item)
                                },
                                width = maxWidth,
                                // 和首页同一套尺度：16:9 封面、卡片高随格宽算。
                                // 之前这里是默认的 2:3 竖版，一屏只放得下一排半，右边还空一条，
                                // 用户的原话是"简直把屏幕浪费了"。
                                coverHeight = maxWidth * 9f / 16f,
                                onFocused = { if (it) focusedIndex = index },
                                // 高亮由 cur 决定，不靠系统焦点：系统焦点在这一层只会添乱
                                forcedFocus = wallActive && index == cur,
                                active = wallActive,
                            )
                        }
                    }
                    if (state.loadingMore) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) {
                                Text("正在加载更多…", style = WeftType.Body, color = WeftColors.TextSecondary)
                            }
                        }
                    }
                }
            }
        }

        when (picker) {
            Picker.SORT -> PickerPanel(
                title = "排序",
                options = SearchSort.entries.map { it.label to (state.filter.sort == it) },
                onPick = { index ->
                    vm.setSort(SearchSort.entries[index])
                    picker = Picker.NONE
                },
                onClose = { picker = Picker.NONE },
            )
            Picker.NONE -> Unit
        }

        if (panelOpen) {
            FilterPanel(
                state = state,
                vm = vm,
                catRequester = catRequester,
                sortRequester = sortRequester,
                durationRequester = durationRequester,
                onClose = ::closePanel,
            )
        }
    }
}

/** 顶栏下拉的展开目标（来源已改为搜索框下的常驻分段，这里只剩排序）。 */
private enum class Picker { NONE, SORT }

/**
 * 单选下拉层：来源 / 排序共用。
 *
 * 为什么不用两条常驻胶囊行：多源是这版的核心，源只会越加越多，
 * 横排胶囊迟早撑爆一行、还得横向滚动才能看见最后一个源；
 * 而排序和来源长着一样的脸并排摆着，用户没法一眼分清"哪个是换源、哪个是换排法"。
 * 改成「标签 · 当前值」的下拉后，两个维度各自成词、源再多也只是列表变长。
 *
 * 焦点：打开即落在第一项；返回键或点遮罩收起，收起后由外层的 tick 把焦点送回结果墙。
 */
@Composable
private fun PickerPanel(
    title: String,
    options: List<Pair<String, Boolean>>,
    onPick: (Int) -> Unit,
    onClose: () -> Unit,
) {
    val first = remember { FocusRequester() }
    BackHandler(enabled = true) { onClose() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(WeftColors.Void.copy(alpha = 0.74f))
            .padding(horizontal = 40.dp, vertical = 12.dp)
            // 只吃触摸：clickable 默认可获焦，遥控器确认键会落到遮罩上
            .pointerInput(Unit) { detectTapGestures { onClose() } },
        contentAlignment = Alignment.Center,
    ) {
        // 高度写死：真机上 wrap 量出来的高度会塌，内容被屏幕下沿裁掉
        GlassPanel(modifier = Modifier.width(340.dp).height(240.dp)) {
            Column(Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = WeftType.Title.copy(fontSize = 18.sp), color = WeftColors.TextPrimary)
                    Spacer(Modifier.weight(1f))
                    Text("返回键收起", style = WeftType.Body, color = WeftColors.TextDisabled)
                }
                Spacer(Modifier.height(10.dp))
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    options.forEachIndexed { index, (label, selected) ->
                        KeywordChip(
                            text = label,
                            onClick = { onPick(index) },
                            forceFocused = selected,
                            focusRequester = if (index == 0) first else null,
                        )
                    }
                }
            }
        }
        FocusOnReady(requester = first, key = Unit)
    }
}

package dev.waylon.weft.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid

import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Whatshot
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.provider.SearchFilter
import dev.waylon.weft.core.provider.SearchSort
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.ButtonTone
import dev.waylon.weft.ui.tv.EmptyPane
import dev.waylon.weft.ui.tv.ErrorPane
import dev.waylon.weft.ui.tv.FocusableSurface
import dev.waylon.weft.ui.tv.GlassPanel
import dev.waylon.weft.ui.tv.KeywordChip
import dev.waylon.weft.ui.tv.LoadingPane
import dev.waylon.weft.ui.tv.MetaChip
import dev.waylon.weft.ui.tv.PosterCard
import dev.waylon.weft.ui.tv.WeftButton

/** 时长档位与 B 站服务端一致（10 / 30 / 60 分钟），保证筛选真的能落到请求上。 */
private val DURATION_CHOICES = listOf(
    600 to "10 分钟内",
    1_800 to "30 分钟内",
    3_600 to "60 分钟内",
)

/**
 * 搜索页。
 *
 * 排版顺序是按「用户愿意付出的操作成本」排的：
 * 一屏能点的词（0 次按键）> 输入框（N 次按键）> 结果。
 * 所以空态不是一句「请输入关键词」，而是把最近搜索和热搜铺开。
 */
@Composable
fun SearchScreen(
    vm: SearchViewModel,
    onOpen: (MediaItem) -> Unit,
    /** 再点一次「搜索」= 回顶（结果墙滚到中间时尤其需要）。 */
    reselectTick: Int = 0,
    /** 「一句话片单」：不知道搜什么的时候，按场景描述让 AI 拆词。 */
    onOpenPlan: () -> Unit = {},
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val keyboard = LocalSoftwareKeyboardController.current
    var inputFocused by remember { mutableStateOf(false) }
    // 结果墙的滚动位置由 VM 持有：从详情返回时停在原处，而不是回到第一个结果
    val gridState = vm.gridState
    LaunchedEffect(reselectTick) {
        if (reselectTick > 0) runCatching { gridState.scrollToItem(0) }
    }

    // 结果页按返回先退回「最近搜索 / 热搜」空态，而不是把整个应用退掉。
    // 送回退栈的上一级由外层负责；这里只管「我在看结果，返回是想改关键词」这一层。
    androidx.activity.compose.BackHandler(enabled = state.query.isNotBlank()) { vm.clearQuery() }

    // 遥控器上的焦点链必须自己写死，不能靠系统按几何位置猜：
    // 实测从输入框按"下"会直接跳到左侧导航（几何上它比筛选条更近），结果区和筛选条永远按不到。
    val inputRequester = remember { FocusRequester() }
    val catRequester = remember { FocusRequester() }
    val sortRequester = remember { FocusRequester() }
    val durationRequester = remember { FocusRequester() }
    val gridRequester = remember { FocusRequester() }
    // 「筛选」按钮的 requester 放在这一层：结果区会随 loading 重建，放在里面会连带丢掉焦点恢复。
    val filterRequester = remember { FocusRequester() }
    var panelWasOpen by remember { mutableStateOf(false) }
    LaunchedEffect(state.filterPanelOpen, state.loading) {
        if (state.filterPanelOpen) {
            panelWasOpen = true
        } else if (panelWasOpen && !state.loading) {
            panelWasOpen = false
            kotlinx.coroutines.delay(120)
            runCatching { filterRequester.requestFocus() }
        }
    }
    // 输入框为空时按"下"应该落到发现区第一个词，而不是一个还不存在的筛选条。
    // 最近搜索和热搜是两个不同的词区，必须各用一个 requester：同一个 FocusRequester 不能同时绑两个节点。
    val recentRequester = remember { FocusRequester() }
    val hotRequester = remember { FocusRequester() }
    var focusResultsAfterSubmit by remember { mutableStateOf(false) }

    // 进页面不抢输入框：BasicTextField 一拿到焦点就弹软键盘，手机横屏直接吃掉半屏，
    // 电视上则是"还没想好搜什么，键盘先糊上来"。
    // 所以默认焦点给「一句话片单」，用户真想打字时按一次上就到输入框。
    // 交给系统按几何位置猜的话会落在左侧导航（首页图标亮着，用户以为按错了页）。
    val planRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(220)
        runCatching { planRequester.requestFocus() }
    }

    // 提交搜索后把焦点直接交给结果墙：电视端用户按完"搜索"就到选片这一步，
    // 再让他按一次方向键才进得去，等于每次搜索多一步。
    LaunchedEffect(focusResultsAfterSubmit, state.loading, state.results.size) {
        if (focusResultsAfterSubmit && !state.loading && state.results.isNotEmpty()) {
            focusResultsAfterSubmit = false
            // 结果刚进组合，首卡的 requester 还没绑上；等一帧再要焦点，否则这次请求会静默失败
            kotlinx.coroutines.delay(120)
            runCatching { gridRequester.requestFocus() }
        }
    }

    // 滑到接近底部自动续一页：翻页按钮只当自动加载失败时的兜底。
    // 手机用户不会为了"下一页"专门去点按钮，电视端更是要按十几次方向键。
    LaunchedEffect(gridState) {
        snapshotFlow {
            val info = gridState.layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: -1) to info.totalItemsCount
        }.collect { (last, total) ->
            val snapshot = vm.state.value
            if (!snapshot.loadingMore && snapshot.hasMore && last >= total - 8) vm.loadMore()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(WeftColors.Void)
            .padding(horizontal = WeftDimen.ScreenPadding),
    ) {
        // 有结果时把标题区压到最小：横屏可用高度只有 ~300dp，42sp 的大标题
        // 加两道 24dp 间隔会把结果墙挤成"只露一行"。搜索页的正文是结果，不是标题。
        val compact = state.results.isNotEmpty()
        Spacer(Modifier.height(if (compact) 14.dp else 40.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                "搜索",
                style = WeftType.Display.copy(fontSize = if (compact) 24.sp else 42.sp),
                color = WeftColors.TextPrimary,
            )
            Spacer(Modifier.width(16.dp))
            if (!compact) {
                Text(
                    "跨源同时搜索，也可以直接点下面的词",
                    style = WeftType.Body,
                    color = WeftColors.TextDisabled,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
            }
        }
        Spacer(Modifier.height(if (compact) 10.dp else 22.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (state.results.isNotEmpty()) 52.dp else 62.dp)
                .border(
                    width = if (inputFocused) 2.dp else 1.dp,
                    color = if (inputFocused) WeftColors.Accent else WeftColors.Outline,
                    shape = RoundedCornerShape(12.dp),
                )
                .background(WeftColors.Surface, RoundedCornerShape(12.dp))
                .padding(horizontal = 18.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    tint = if (inputFocused) WeftColors.Accent else WeftColors.TextSecondary,
                )
                Box(Modifier.padding(start = 12.dp).weight(1f)) {
                    if (state.query.isEmpty()) {
                        Text(
                            "输入片名，例如 三体 / big buck",
                            style = WeftType.Body.copy(fontSize = 19.sp),
                            color = WeftColors.TextDisabled,
                        )
                    }
                    BasicTextField(
                        value = state.query,
                        onValueChange = vm::onQueryChange,
                        singleLine = true,
                        textStyle = TextStyle(color = WeftColors.TextPrimary, fontSize = 20.sp),
                        cursorBrush = SolidColor(WeftColors.Accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = {
                            keyboard?.hide()
                            focusResultsAfterSubmit = true
                            vm.submitQuery()
                        }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(inputRequester)
                            .onPreviewKeyEvent { event ->
                                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                when (event.key) {
                                    // 输入框 → 筛选条 / 发现区，由我们自己握手，不让焦点跑回导航
                                    Key.DirectionDown -> {
                                        keyboard?.hide()
                                        runCatching {
                                            // 有结果就直接进结果墙（选片是下一步），没结果才落到热搜/最近搜索
                                            if (state.results.isNotEmpty()) {
                                                gridRequester.requestFocus()
                                            } else if (state.recent.isNotEmpty()) {
                                                recentRequester.requestFocus()
                                            } else {
                                                hotRequester.requestFocus()
                                            }
                                        }.isSuccess
                                    }
                                    // 焦点在右侧「清除」上时按左要能回输入框
                                    Key.DirectionRight, Key.DirectionLeft -> false
                                    else -> false
                                }
                            }
                            .onFocusChanged { inputFocused = it.isFocused },
                    )
                }
                if (state.query.isNotEmpty()) {
                    // 取消搜索比「删二十个字」便宜得多，必须给一个一按到底的出口
                    Spacer(Modifier.width(12.dp))
                    KeywordChip(text = "清除", onClick = vm::clearQuery)
                }
            }
        }

        // 一句话片单：不依赖 AI 也可以进（进去会告诉你去哪配置），
        // 因为"不知道搜什么"本身就是搜索页最常见的起点。
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            WeftButton(
                text = "一句话片单",
                icon = Icons.Rounded.AutoAwesome,
                tone = ButtonTone.Ghost,
                focusRequester = planRequester,
                entryFocus = true,
                entryPrimary = true,
                onClick = onOpenPlan,
            )
            Spacer(Modifier.width(14.dp))
            Text(
                text = "不想打关键词？说个场景，让它拆成几组检索词",
                style = WeftType.Body,
                color = WeftColors.TextDisabled,
            )
        }

        // AI 入口：只有配好了才出现。位置紧贴输入框——它是"另一种提交方式"，不是另一个页面。
        if (state.aiAvailable) {
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                WeftButton(
                    text = if (state.aiLoading) "正在理解…" else "AI 理解这句话",
                    icon = Icons.Rounded.AutoAwesome,
                    tone = ButtonTone.Ghost,
                    onClick = vm::submitWithAi,
                )
                Spacer(Modifier.width(14.dp))
                Text(
                    text = "把「给四岁孩子看二十分钟以内的动画」这类人话翻成检索",
                    style = WeftType.Body,
                    color = WeftColors.TextDisabled,
                )
            }
        }

        state.aiIntent?.let { intent ->
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                MetaChip(text = "AI 理解为「${intent.keywords}」")
                state.aiSummary?.let {
                    Spacer(Modifier.width(10.dp))
                    MetaChip(text = it)
                }
                intent.reason?.let {
                    Spacer(Modifier.width(10.dp))
                    Text(text = it, style = WeftType.Body, color = WeftColors.TextDisabled)
                }
            }
        }
        if (state.aiFallback) {
            Spacer(Modifier.height(12.dp))
            Text(
                text = "这次没理解好，已按你原话搜索",
                style = WeftType.Body,
                color = WeftColors.TextSecondary,
            )
        }

        Spacer(Modifier.height(if (state.results.isNotEmpty()) 12.dp else 24.dp))

        when {
            // 改筛选后不要把已有结果墙整块换成转圈：整块被替换会把「筛选」按钮的可聚焦节点一起
            // 销毁，焦点就落到左侧导航上（真机复现：选完分区焦点跑到"首页"图标）。
            // 有旧结果就留着，标题旁边用一行"正在刷新"提示，焦点始终留在原地。
            state.loading && state.results.isEmpty() -> LoadingPane(label = "正在搜索所有源…")

            state.error != null && state.results.isEmpty() ->
                state.error?.let { ErrorPane(message = it, onRetry = vm::submitQuery) }

            state.loading -> LoadingPane(label = "正在搜索所有源…")

            state.results.isNotEmpty() -> ResultsBlock(
                vm = vm,
                state = state,
                onOpen = onOpen,
                gridState = gridState,
                gridRequester = gridRequester,
                filterRequester = filterRequester,
                catRequester = catRequester,
                sortRequester = sortRequester,
                durationRequester = durationRequester,
            )

            state.searched -> Column {
                EmptyPane(
                    title = "没有找到「${state.effectiveQuery.ifBlank { state.query.trim() }}」",
                    hint = if (state.aiIntent != null) {
                        "AI 改写过的词可能搜不到东西：可以按你原话再搜一次。"
                    } else {
                        "换个说法试试，或到「源管理」多启用几个源——搜索会同时问遍所有已启用的源。"
                    },
                )
                if (state.aiIntent != null) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        WeftButton(text = "按我原话重搜", tone = ButtonTone.Ghost, onClick = vm::retryWithoutAi)
                    }
                }
                // 筛得一条不剩时结果头整块不渲染，用户会卡在"没有找到"这一屏，退不回条件
                if (state.filter != SearchFilter.Default) {
                    Spacer(Modifier.height(16.dp))
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        WeftButton(
                            text = "当前筛选条件下没有结果，清除筛选重搜",
                            tone = ButtonTone.Ghost,
                            onClick = {
                                vm.setCategory(null)
                                vm.setSort(SearchSort.entries.first())
                                vm.setDuration(null)
                            },
                        )
                    }
                }
            }

            else -> DiscoveryPane(
                recent = state.recent,
                hot = state.hot,
                hotLoading = state.hotLoading,
                onPick = vm::useKeyword,
                onClearRecent = vm::clearRecent,
                recentFocus = recentRequester,
                hotFocus = hotRequester,
            )
        }
    }
}

/**
 * 空态发现区：最近搜索 + 热搜。
 *
 * 两段都用 LazyRow：热词长度差很多（「原神」和「2024年最值得看的纪录片」），
 * 换行成网格会高低不齐，横向一条更整齐，也符合遥控器左右移动的方向键习惯。
 */
@Composable
private fun DiscoveryPane(
    recent: List<String>,
    hot: List<String>,
    hotLoading: Boolean,
    onPick: (String) -> Unit,
    onClearRecent: () -> Unit,
    recentFocus: FocusRequester,
    hotFocus: FocusRequester,
) {
    if (recent.isEmpty() && hot.isEmpty() && !hotLoading) {
        EmptyPane(
            title = "输入关键词开始搜索",
            hint = "支持按片名、UP 主、频道名搜索；结果是各源合并去重后的列表。搜过的词会留在这里，下次一按就到。",
        )
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        if (recent.isNotEmpty()) {
            DiscoveryHeader(title = "最近搜索", count = recent.size) {
                WeftButton(
                    text = "清空",
                    onClick = onClearRecent,
                    tone = ButtonTone.Ghost,
                )
            }
            Spacer(Modifier.height(14.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                recent.take(8).forEachIndexed { index, keyword ->
                    KeywordChip(
                        text = keyword,
                        icon = Icons.Rounded.History,
                        onClick = { onPick(keyword) },
                        focusRequester = if (index == 0) recentFocus else null,
                    )
                }
            }
            Spacer(Modifier.height(34.dp))
        }

        if (hot.isNotEmpty()) {
            DiscoveryHeader(title = "大家都在搜", count = hot.size)
            Spacer(Modifier.height(14.dp))
            // 热榜用「带名次的双列列表」而不是横向胶囊：
            // 热词长短差很多，胶囊一排排下去右边缘永远是被切断的；名次本身也是信息，
            // 双列一屏能放下前十，遥控器只需上下移动，比一直按右更好用。
            val perColumn = 5
            val columns = hot.take(perColumn * 2).chunked(perColumn)
            Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                columns.forEachIndexed { columnIndex, column ->
                    Column(Modifier.weight(1f)) {
                        column.forEachIndexed { rowIndex, keyword ->
                            val rank = columnIndex * perColumn + rowIndex + 1
                            HotKeywordRow(
                                rank = rank,
                                keyword = keyword,
                                onClick = { onPick(keyword) },
                                focusRequester = if (rank == 1) hotFocus else null,
                            )
                            if (rowIndex != column.lastIndex) Spacer(Modifier.height(6.dp))
                        }
                    }
                }
            }
        } else if (hotLoading) {
            Text("正在取热搜…", style = WeftType.Body, color = WeftColors.TextDisabled)
        }
        Spacer(Modifier.height(40.dp))
    }
}

/**
 * 发现区的小标题：和首页的 [SectionHeader] 形制一致，但多一个尾部插槽（用来放「清空」），
 * 所以单独一个函数而不是把首页那个改成可选参数——首页用不到尾巴，不该背这个参数。
 */
@Composable
private fun DiscoveryHeader(
    title: String,
    count: Int? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        // 左侧一段 3dp 的强调竖线，让分区标题在深色背景上有位置感
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(18.dp)
                .background(WeftColors.Accent, RoundedCornerShape(2.dp)),
        )
        Spacer(Modifier.width(10.dp))
        Text(title, style = WeftType.Headline.copy(fontSize = 22.sp), color = WeftColors.TextPrimary)
        if (count != null) {
            Spacer(Modifier.width(10.dp))
            MetaChip(text = "$count 条")
        }
        if (trailing != null) {
            Spacer(Modifier.weight(1f))
            trailing()
        }
    }
}

/** 热榜一行：名次 + 关键词。前三名用强调色，其余是低对比的序号。 */
@Composable
private fun HotKeywordRow(
    rank: Int,
    keyword: String,
    onClick: () -> Unit,
    focusRequester: FocusRequester? = null,
) {
    val accent = rank <= 3
    FocusableSurface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        glow = false,
        focusRequester = focusRequester,
        focusBorderColor = WeftColors.Accent,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = rank.toString().padStart(2, '0'),
                style = WeftType.Mono.copy(fontSize = 15.sp),
                color = if (accent) WeftColors.Accent else WeftColors.TextDisabled,
                modifier = Modifier.width(38.dp),
            )
            Icon(
                imageVector = Icons.Rounded.Whatshot,
                contentDescription = null,
                tint = if (accent) WeftColors.Accent.copy(alpha = 0.7f) else WeftColors.TextDisabled,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = keyword,
                style = WeftType.Body.copy(fontSize = 16.sp),
                color = WeftColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * 分区候选：只放最常用的几个，全部走 B 站 tids。
 *
 * 控制在 6 个是为了在电视上排成一行——多一行就要多 56dp，面板会顶到屏幕边。
 * 见过太多电视应用把筛选项铺成八宫格，结果是"能用但每次都要找"。
 */
private val CATEGORY_CHOICES: List<Pair<Int?, String>> = listOf(
    null to "全部分区",
    1 to "动画",
    13 to "番剧",
    4 to "游戏",
    36 to "知识",
    181 to "影视",
)

@Composable
private fun FilterRowLabel(text: String) {
    Text(
        text = text,
        style = WeftType.Mono,
        color = WeftColors.TextDisabled,
        modifier = Modifier.padding(bottom = 4.dp),
    )
}

/**
 * 结果区。
 *
 * 三组筛选曾经常驻在结果上方，把结果墙压成一条缝——用户原话是「这也太难用了」。
 * 电视应用的标准做法是给一个「筛选」入口：默认只占一行，点开才展开条件，收起后结果墙独占整屏。
 * 已生效的条件会写回按钮标题（「筛选 · 番剧 · 最多播放」），用户随时知道自己看的是什么条件下的结果。
 */
@Composable
private fun ResultsBlock(
    vm: SearchViewModel,
    state: SearchViewModel.UiState,
    onOpen: (MediaItem) -> Unit,
    gridState: androidx.compose.foundation.lazy.grid.LazyGridState,
    gridRequester: FocusRequester,
    filterRequester: FocusRequester,
    catRequester: FocusRequester,
    sortRequester: FocusRequester,
    durationRequester: FocusRequester,
) {
    var focusedIndex by remember { mutableStateOf(-1) }
    val scope = rememberCoroutineScope()
    val panelOpen = state.filterPanelOpen

    val summary = buildList {
        state.filter.categoryId?.let { id ->
            CATEGORY_CHOICES.firstOrNull { it.first == id }?.second?.let(::add)
        }
        if (state.filter.sort != SearchSort.entries.first()) add(state.filter.sort.label)
        state.filter.maxDurationSec?.let { sec ->
            DURATION_CHOICES.firstOrNull { it.first == sec }?.second?.let(::add)
        }
    }.joinToString(" · ")

    // 收起只管关；焦点回「筛选」由上层 SearchScreen 统一处理（它比结果区活得久）
    fun closePanel() {
        vm.setFilterPanelOpen(false)
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "${state.results.size} 个结果",
                    style = WeftType.Title.copy(fontSize = 20.sp),
                    color = WeftColors.TextPrimary,
                )
                Spacer(Modifier.width(12.dp))
                MetaChip(text = "来自 ${state.sourceCount} 个源")
                Spacer(Modifier.width(12.dp))
                Text(
                    text = "关键词「${state.effectiveQuery.ifBlank { state.query.trim() }}」",
                    style = WeftType.Body,
                    color = WeftColors.TextDisabled,
                )
                if (state.loading) {
                    Spacer(Modifier.width(12.dp))
                    Text("正在刷新…", style = WeftType.Body, color = WeftColors.Accent)
                }
                Spacer(Modifier.weight(1f))
                WeftButton(
                    text = if (summary.isBlank()) "筛选" else "筛选 · $summary",
                    icon = Icons.Rounded.Tune,
                    tone = ButtonTone.Ghost,
                    focusRequester = filterRequester,
                    onClick = {
                        vm.setFilterPanelOpen(true)
                        // 面板刚进组合，requester 还没绑上；等一帧再要焦点，遥控器用户不用再找一次入口
                        scope.launch {
                            kotlinx.coroutines.delay(60)
                            runCatching { catRequester.requestFocus() }
                        }
                    },
                )
            }

            // 每个源各命中多少，一眼能看出「这个源到底有没有」；只有多源时才有意义
            if (state.facets.size > 1) {
                Spacer(Modifier.height(10.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    item {
                        KeywordChip(
                            text = "全部 ${state.results.size}",
                            onClick = { vm.setSourceFilter(null) },
                            forceFocused = state.sourceFilter == null,
                        )
                    }
                    items(state.facets, key = { "facet-${it.first}" }) { (providerId, count) ->
                        KeywordChip(
                            text = "${state.sourceNames[providerId] ?: providerId} $count",
                            onClick = { vm.setSourceFilter(providerId) },
                            forceFocused = state.sourceFilter == providerId,
                        )
                    }
                }
            }

            if (state.filter.maxDurationSec != null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "本页 ${state.results.size} 条里有 ${state.withinDuration} 条满足「${state.durationLabel}」" +
                        "（上游只有 10/30/60 分钟档位，超出档位的我们会标出来但不隐藏）",
                    style = WeftType.Body,
                    color = WeftColors.TextDisabled,
                )
            }

            Spacer(Modifier.height(14.dp))
            // 滚到底自动续页：电视上让人为了"看更多"再去按一次按钮是反的，
            LazyVerticalGrid(
                columns = GridCells.Adaptive(WeftDimen.PosterWidth + 12.dp),
                state = gridState,
                modifier = Modifier
                    .weight(1f)
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        // 第一行按「上」回到结果头，而不是被左侧导航抢走；往下翻过之后应该逐行往回走
                        if (event.key == Key.DirectionUp) {
                            val info = gridState.layoutInfo
                            val rowTop = info.visibleItemsInfo.minByOrNull { it.index }?.offset?.y ?: 0
                            val columns = info.visibleItemsInfo.count { it.offset.y == rowTop }
                            if (gridState.firstVisibleItemIndex == 0 && focusedIndex in 0 until columns) {
                                runCatching { filterRequester.requestFocus() }.isSuccess
                            } else {
                                false
                            }
                        } else {
                            false
                        }
                    },
                // start 留 10dp：卡片聚焦会放大约 1.04 倍并上浮，不留余量时第一列会被屏幕左缘裁掉
                contentPadding = PaddingValues(start = 10.dp, bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(WeftDimen.CardGap),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                gridItems(state.visible, key = { it.id.toString() }) { item ->
                    val index = state.visible.indexOf(item)
                    PosterCard(
                        item = item,
                        onClick = { onOpen(item) },
                        onFocused = { if (it) focusedIndex = index },
                        focusRequester = if (index == 0) gridRequester else null,
                        entryFocus = true,
                    )
                }
                if (state.hasMore || state.loadingMore) {
                    // 跨一整行放按钮：各源条数不同步，下一页只能手动触发，不猜
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) {
                            if (state.loadingMore) {
                                Text("正在加载更多…", style = WeftType.Body, color = WeftColors.TextSecondary)
                            } else {
                                WeftButton(text = "加载更多", onClick = vm::loadMore)
                            }
                        }
                    }
                }
            }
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

/**
 * 筛选面板：分区 / 排序 / 时长三行，改一项立刻重搜。
 *
 * 方向键在这里是"行间移动"：↑ 回上一行、最后一行 ↓ 收起面板并回到「筛选」按钮。
 * 打开时焦点自动落到第一行第一项，遥控器用户不用再摸方向。
 */
@Composable
private fun FilterPanel(
    state: SearchViewModel.UiState,
    vm: SearchViewModel,
    catRequester: FocusRequester,
    sortRequester: FocusRequester,
    durationRequester: FocusRequester,
    onClose: () -> Unit,
) {
    val collapseRequester = remember { FocusRequester() }
    // 返回键先收面板，而不是直接退出搜索页
    androidx.activity.compose.BackHandler(enabled = true) { onClose() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(WeftColors.Void.copy(alpha = 0.74f))
            .padding(horizontal = 40.dp, vertical = 12.dp)
            // 只吃触摸：clickable 默认可获焦，遥控器按确认键会落到这层遮罩上把面板关掉。
            .pointerInput(Unit) { detectTapGestures { onClose() } },
        contentAlignment = Alignment.Center,
    ) {
        // 高度写死：真机上"内容自适应"量出的高度会塌成 0，内容向下溢出、被屏幕下沿裁掉
        // （手机横屏可用高度只有 ~300dp，靠 wrap 赌不赢）。给定高度 + 内部滚动最稳。
        GlassPanel(modifier = Modifier.fillMaxWidth(0.88f).height(244.dp)) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 26.dp, vertical = 14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("筛选", style = WeftType.Title.copy(fontSize = 20.sp), color = WeftColors.TextPrimary)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "改一项立刻重搜 · ↓ 收起",
                        style = WeftType.Body,
                        color = WeftColors.TextDisabled,
                    )
                    Spacer(Modifier.weight(1f))
                    KeywordChip(
                        text = "收起",
                        onClick = onClose,
                        focusRequester = collapseRequester,
                    )
                }
                Spacer(Modifier.height(8.dp))
                FilterRow(
                    label = "分区",
                    labels = CATEGORY_CHOICES.map { it.second to (state.filter.categoryId == it.first) },
                    rowRequester = catRequester,
                    onUp = collapseRequester,
                    onDown = { runCatching { sortRequester.requestFocus() } },
                    onPick = { index -> vm.setCategory(CATEGORY_CHOICES[index].first) },
                )
                Spacer(Modifier.height(6.dp))
                FilterRow(
                    label = "排序",
                    labels = SearchSort.entries.map { it.label to (state.filter.sort == it) },
                    rowRequester = sortRequester,
                    onUp = catRequester,
                    onDown = { runCatching { durationRequester.requestFocus() } },
                    onPick = { index -> vm.setSort(SearchSort.entries[index]) },
                )
                Spacer(Modifier.height(6.dp))
                FilterRow(
                    label = "时长",
                    labels = buildList {
                        add("不限时长" to (state.filter.maxDurationSec == null))
                        DURATION_CHOICES.forEach { add(it.second to (state.filter.maxDurationSec == it.first)) }
                    },
                    rowRequester = durationRequester,
                    onUp = sortRequester,
                    onDown = { onClose() },
                    onPick = { index ->
                        vm.setDuration(if (index == 0) null else DURATION_CHOICES[index - 1].first)
                    },
                )
            }
        }
    }
}

@Composable
private fun FilterRow(
    label: String,
    labels: List<Pair<String, Boolean>>,
    rowRequester: FocusRequester,
    onUp: FocusRequester?,
    onDown: (() -> Unit)?,
    onPick: (Int) -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (event.key) {
                Key.DirectionUp -> onUp?.let { runCatching { it.requestFocus() }.isSuccess } ?: false
                Key.DirectionDown -> {
                    onDown?.invoke()
                    onDown != null
                }
                else -> false
            }
        },
    ) {
        // 标签放左边而不是上方：三行筛选因此只占三个 chip 的高度，
        // 手机横屏那点垂直空间才够用（这也是电视跟手机同一套布局的代价）。
        Text(
            text = label,
            style = WeftType.Mono,
            color = WeftColors.TextDisabled,
            modifier = Modifier.width(42.dp),
        )
        // 单行横向排列：每一项固定高度，面板高度因此可预测，不会像 FlowRow 那样换行顶出屏幕。
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(labels) { index, (text, selected) ->
                KeywordChip(
                    text = text,
                    onClick = { onPick(index) },
                    focusRequester = if (index == 0) rowRequester else null,
                    forceFocused = selected,
                )
            }
        }
    }
}

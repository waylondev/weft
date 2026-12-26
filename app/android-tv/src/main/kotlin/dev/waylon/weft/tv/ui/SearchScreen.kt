package dev.waylon.weft.tv.ui
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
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
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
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
import dev.waylon.weft.ui.tv.FocusOnReady
import dev.waylon.weft.ui.tv.KeywordChip
import dev.waylon.weft.ui.tv.LoadingPane
import dev.waylon.weft.ui.tv.MetaChip
import dev.waylon.weft.ui.tv.WeftButton
import dev.waylon.weft.ui.tv.tvKeyboardGuard


/**
 * 时长档位与 B 站服务端一致（10 / 30 / 60 分钟），保证筛选真的能落到请求上。
 *
 * 标签刻意短：面板一行只有 ~750dp 放四个 chip，写成「10 分钟内」时
 * 第四个在 1080p 上会被面板右缘切掉一半（真机截图复现），看起来像坏了。
 */
internal val DURATION_CHOICES = listOf(
    600 to "10分内",
    1_800 to "30分内",
    3_600 to "60分内",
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
            // 面板收起后把焦点还给「筛选」按钮，别让遥控器落回空处
            runCatching { filterRequester.requestFocus() }
        }
    }
    // 输入框为空时按"下"应该落到发现区第一个词，而不是一个还不存在的筛选条。
    // 最近搜索和热搜是两个不同的词区，必须各用一个 requester：同一个 FocusRequester 不能同时绑两个节点。
    val recentRequester = remember { FocusRequester() }
    val hotRequester = remember { FocusRequester() }
    var focusResultsAfterSubmit by remember { mutableStateOf(false) }
    var submitFocusTick: Int by remember { mutableIntStateOf(0) }

    // 进页面不抢输入框：BasicTextField 一拿到焦点就弹软键盘，手机横屏直接吃掉半屏，
    // 电视上则是"还没想好搜什么，键盘先糊上来"。
    // 入口给「最近搜索」的第一个词，没有就给大家都在搜第一个：遥控器一进来按确认就能搜到东西。
    // 输入框不当入口——Android TV 上遥控器唤不起软键盘（模拟器 1920×1080 实测 show 全部无效），
    // 焦点落在打不了字的框里等于死路。想打字用手指或外接键盘，那条路是通的。
    FocusOnReady(requester = if (state.recent.isNotEmpty()) recentRequester else hotRequester, key = Unit)
    // 筛选面板一打开，焦点直接进入第一组条件：遥控器用户不用再找一次入口。
    FocusOnReady(requester = catRequester, key = if (state.filterPanelOpen) true else null, intervalMs = 60)
    // 提交过搜索后，焦点交给结果墙的第一张卡；没提交过就别抢。
    val gridFocusKey: Int? = if (submitFocusTick > 0) submitFocusTick else null
    FocusOnReady(requester = gridRequester, key = gridFocusKey, intervalMs = 120)

    // 提交搜索后把焦点直接交给结果墙：电视端用户按完"搜索"就到选片这一步，
    // 再让他按一次方向键才进得去，等于每次搜索多一步。
    LaunchedEffect(focusResultsAfterSubmit, state.loading, state.results.size) {
        if (focusResultsAfterSubmit && !state.loading && state.results.isNotEmpty()) {
            focusResultsAfterSubmit = false
            submitFocusTick++ // 结果墙换了一批，落点重算（见下方 FocusOnReady）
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
                            // 遥控器上别让键盘跟着焦点糊上来，按确认才弹（见 tvKeyboardGuard）
                            .tvKeyboardGuard()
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

        // AI 两个入口只在「还没搜」的空态出现：搜出结果后正文是结果墙，
        // 这两行会把头部撑掉半屏，卡片标题被挤到屏幕外（真机 6 列时实测）。
        if (!state.searched) {
            // 一句话片单：不依赖 AI 也可以进（进去会告诉你去哪配置），
            // 因为"不知道搜什么"本身就是搜索页最常见的起点。
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                WeftButton(
                    text = "一句话片单",
                    icon = Icons.Rounded.AutoAwesome,
                    tone = ButtonTone.Ghost,
                    onClick = onOpenPlan,
                )
                Spacer(Modifier.width(14.dp))
                Text(
                    text = "不想打关键词？说个场景，让它拆成几组检索词",
                    style = WeftType.Body,
                    color = WeftColors.TextDisabled,
                )
            }

            // AI 入口：配好 AI 且输入框里真的有话才出现。位置紧贴输入框——它是"另一种提交方式"，
            // 不是另一个页面；输入框空时它按下去什么也不会发生，就不该出现在那儿。
            if (state.aiAvailable && state.query.isNotBlank()) {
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

            state.searched -> EmptyPane(
                // 1080p 上非紧凑版上下留白 52dp + 72dp 图标，带按钮时会把人顶到屏幕外，
                // 用户只看到一句"没有找到"、找不到出口。结果区空态一律用紧凑版。
                compact = true,
                title = "没有找到「${state.effectiveQuery.ifBlank { state.query.trim() }}」",
                // 被筛选筛空的时候，让人「换个说法」是在帮倒忙：词没错，条件太紧。
                hint = when {
                    state.blockedByFilter -> "词没错，是「${state.filterSummary}」这个条件太紧——放宽它就能看到结果。"
                    state.aiIntent != null -> "AI 改写过的词可能搜不到东西：可以按你原话再搜一次。"
                    else -> "换个说法试试，或到「源管理」多启用几个源——搜索会同时问遍所有已启用的源。"
                },
                // 空态里的动作以前挂在 EmptyPane 外面，被 52dp 的上下留白顶到屏幕外，
                // 用户只看到一句话、找不到出口。EmptyPane 自带 action 槽位，用它。
                action = when {
                    state.blockedByFilter -> {
                        {
                            WeftButton(
                                text = "清除筛选并重搜",
                                tone = ButtonTone.Ghost,
                                onClick = {
                                    vm.setCategory(null)
                                    vm.setSort(SearchSort.entries.first())
                                    vm.setDuration(null)
                                },
                            )
                        }
                    }
                    state.aiIntent != null -> {
                        {
                            WeftButton(text = "按我原话重搜", tone = ButtonTone.Ghost, onClick = vm::retryWithoutAi)
                        }
                    }
                    else -> null
                },
            )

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

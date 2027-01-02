package dev.waylon.weft.tv.ui
import androidx.activity.compose.BackHandler
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.provider.SearchFilter
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.ButtonTone
import dev.waylon.weft.ui.tv.EmptyPane
import dev.waylon.weft.ui.tv.ErrorPane
import dev.waylon.weft.ui.tv.FocusableSurface
import dev.waylon.weft.ui.tv.FocusOnReady
import dev.waylon.weft.ui.tv.InputMode
import dev.waylon.weft.ui.tv.LoadingPane
import dev.waylon.weft.ui.tv.LocalInputMode
import dev.waylon.weft.ui.tv.RefreshProgressBar
import dev.waylon.weft.ui.tv.MetaChip
import dev.waylon.weft.ui.tv.WeftButton
import dev.waylon.weft.ui.tv.tvKeyboardGuard

/**
 * 方向键桥里的焦点请求必须推迟到本轮按键派发结束后再发：在 onPreviewKeyEvent 里同步
 * requestFocus 会「返回成功但焦点不动」，真机第一下按键无效、再按一次才动。
 * 目标尚未组合（requester 未绑定）时静默跳过，不吞按键。
 */
internal fun FocusRequester.focusAfterDispatch() {
    android.os.Handler(android.os.Looper.getMainLooper()).post {
        runCatching { requestFocus() }
    }
}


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
    /** 「一句话片单」：不知道搜什么的时候，按场景描述让 AI 拆词。 */
    onOpenPlan: () -> Unit = {},
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val submitSeq by vm.submitSeq.collectAsStateWithLifecycle()
    // 当前站点由首页左上角的全局切换器决定，搜索页只读、不再提供切换；
    // 这里只把名字放进占位提示，让用户知道这一搜是在哪个站。
    val currentSourceName = state.scopes.firstOrNull { it.id == state.sourceFilter }?.name.orEmpty()
    val keyboard = LocalSoftwareKeyboardController.current
    var boxFocused by remember { mutableStateOf(false) }
    var fieldFocused by remember { mutableStateOf(false) }
    val inputFocused = boxFocused || fieldFocused
    // 结果墙的滚动位置由 VM 持有：从详情返回时停在原处，而不是回到第一个结果
    val gridState = vm.gridState

    // 切换排序 / 筛选等于换一份结果：立刻回顶部；分页加载更多不递增，滚动位置保持。
    val filterTick by vm.filterTick.collectAsStateWithLifecycle()
    LaunchedEffect(filterTick) {
        if (filterTick > 0) runCatching { gridState.scrollToItem(0) }
    }

    // 返回键只管「回上一页」，不再兼职"清空关键词"。
    // 之前这里吞掉返回键去 clearQuery：关键词一清，结果墙还在，画面几乎没变化，
    // 用户的原话就是"搜索进来之后点返回没有反应"。要清词，框里那枚「清除」就在手边。

    // 遥控器上的焦点链必须自己写死，不能靠系统按几何位置猜：
    // 实测从输入框按"下"会直接跳到左侧导航（几何上它比筛选条更近），结果区和筛选条永远按不到。
    //
    // 输入框在遥控器上最容易变成死路：文本域自己拿焦点时系统会弹键盘、又立刻被
    // tvKeyboardGuard 收掉，方向键的几何遍历还会跳过它（真机实测"返回"按↓直接落到
    // 「一句话片单」）。所以键模式下把"搜索框"整体做成一个可聚焦的壳：
    // 焦点停在壳上、由壳自己画高亮；按确认才真的把焦点交给文本域并唤键盘。
    val context = LocalContext.current
    // 改排序 / 筛选失败：不占布局、不弹对话框，用系统 Toast 短暂说明；
    // 排序选中态已在 ViewModel 回退到上一次成功项，避免「高亮新排序、墙上旧数据」。
    LaunchedEffect(state.notice) {
        state.notice?.let {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            vm.consumeNotice()
        }
    }

    // 结果态返回分两级（墙深时先回顶/排序行，再按才回发现页），BackHandler 见
    // firstRowUpRequester 声明之后；这里只保留 keyInput 等焦点状态。
    val keyInput = LocalInputMode.current == InputMode.Key
    var typing by remember { mutableStateOf(false) }
    val inputBoxRequester = remember { FocusRequester() }
    val inputRequester = remember { FocusRequester() }
    // 排序第一枚（「综合」）：搜索框按 →、结果墙 / 空错态动作按 ↑ 落到这里。
    val filterFirstRequester = remember { FocusRequester() }
    val gridRequester = remember { FocusRequester() }
    // 搜索后无结果时，错误页「重试」/ 空态「清除筛选」等主动作按钮的焦点锚点。
    val stateActionRequester = remember { FocusRequester() }
    // 输入框为空时按"下"应该落到发现区第一个词，而不是一个还不存在的筛选条。
    // 最近搜索和热搜是两个不同的词区，必须各用一个 requester：同一个 FocusRequester 不能同时绑两个节点。
    val recentRequester = remember { FocusRequester() }
    val hotRequester = remember { FocusRequester() }
    var submitFocusTick: Int by remember { mutableIntStateOf(0) }

    val focusInput: () -> Unit = {
        (if (keyInput) inputBoxRequester else inputRequester).focusAfterDispatch()
    }
    // 搜索后无结果时，错误页「重试」或空态「清除筛选 / 按原话重搜」是否在屏上。
    // 与结果区 when 分支里按钮的有无保持一致：方向键必须能落到它们，不能在空/错态死掉。
    val hasErrorAction = state.error != null && state.results.isEmpty()
    val hasEmptyAction = state.searched && state.results.isEmpty() && state.error == null &&
        (state.blockedByFilter || state.aiIntent != null)
    val hasStateAction = hasErrorAction || hasEmptyAction

    // 任何首屏忙态（防抖等待 / 请求中 / 保留旧墙的后台刷新）都算「还没到终态」：
    // 无结果时一律加载，绝不让上一次的空态在新查询途中停留；有旧结果时用顶部细进度条反馈。
    val busy = state.loading || state.pending || state.refreshing
    val topProgress = state.results.isNotEmpty() && busy

    // 提交搜索后焦点去向：有结果直接进结果墙；空/错态先到主动作，其次排序；
    // 未搜索则进最近/热搜词区。
    val focusIntoContent: () -> Unit = {
        when {
            state.results.isNotEmpty() -> gridRequester.focusAfterDispatch()
            state.searched && hasStateAction -> stateActionRequester.focusAfterDispatch()
            state.searched && state.filterSupported -> filterFirstRequester.focusAfterDispatch()
            state.searched -> focusInput()
            state.recent.isNotEmpty() -> recentRequester.focusAfterDispatch()
            else -> hotRequester.focusAfterDispatch()
        }
    }
    // 输入框按「下」：排序是搜索框正下方的独立工具条，先到排序当前项，
    // 排序再按 ↓ 进结果墙（不支持排序的源直接进内容区）。
    val focusBelowInput: () -> Unit = {
        when {
            state.searched && state.filterSupported -> filterFirstRequester.focusAfterDispatch()
            state.results.isNotEmpty() -> gridRequester.focusAfterDispatch()
            state.searched && hasStateAction -> stateActionRequester.focusAfterDispatch()
            state.searched -> focusInput()
            state.recent.isNotEmpty() -> recentRequester.focusAfterDispatch()
            else -> hotRequester.focusAfterDispatch()
        }
    }
    // 筛选行按「下」：有结果进结果墙；空/错态去主动作按钮；没有可去的就回输入框。
    val focusFromFilterDown: () -> Unit = {
        when {
            state.results.isNotEmpty() -> gridRequester.focusAfterDispatch()
            hasStateAction -> stateActionRequester.focusAfterDispatch()
            else -> focusInput()
        }
    }
    // 空/错态动作按钮按「上」：有排序先回排序，否则回搜索框。
    val focusFromStateAction: () -> Unit = {
        if (state.filterSupported) filterFirstRequester.focusAfterDispatch()
        else focusInput()
    }
    // 结果墙第一行按「上」的声明式落点：有排序回排序首项（排序再 ↑ 回搜索框），否则回搜索框壳。
    // 由 ResultsBlock 用 focusProperties 挂到第一行卡片上，替代旧的容器 onPreviewKeyEvent 手动拦截。
    val firstRowUpRequester: FocusRequester =
        if (state.searched && state.filterSupported) filterFirstRequester
        else if (keyInput) inputBoxRequester
        else inputRequester

    // 结果墙可见时的返回层级：
    // 1) 墙滚在深处：先复位到第一页并把焦点交还排序行/搜索框，避免停在半卡位置直接离开结果；
    // 2) 已在顶部（或空/错态没有结果墙）：退回最近搜索 + 热搜发现页并保留关键词；
    // 3) 发现页（searched=false，即使输入框还留着词）再按返回，才交给 WeftRoot 回首页。
    // 不能把 query 非空也算作拦截条件：backToDiscovery 保留 query，会让第二次 BACK 被一直吞掉。
    val searchBackScope = rememberCoroutineScope()
    BackHandler(enabled = state.searched) {
        val awayFromTop = state.results.isNotEmpty() &&
            (gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 0)
        if (awayFromTop) {
            searchBackScope.launch { gridState.scrollToItem(0) }
            firstRowUpRequester.focusAfterDispatch()
        } else {
            vm.backToDiscovery()
        }
    }

    // 进页面不抢输入框：BasicTextField 一拿到焦点就弹软键盘，手机横屏直接吃掉半屏，
    // 电视上则是"还没想好搜什么，键盘先糊上来"。
    // 入口给「最近搜索」的第一个词，没有就给大家都在搜第一个：遥控器一进来按确认就能搜到东西。
    /*
     * 上面这套是触摸端的入口（词区第一个，0 次按键就能搜）。
     * 键模式改到搜索框本身：以前落在词上，方向键要把焦点送到输入框还得靠几何遍历，
     * 而那条路真机上是断的（"返回"按↓跳过输入框）。落在壳上，确认键就能直接开始打字。
     */
    FocusOnReady(
        requester = if (keyInput) inputBoxRequester else if (state.recent.isNotEmpty()) recentRequester else hotRequester,
        key = Unit,
    )
    // 词区是异步回来的：首落点常常赶在 chips 挂上之前，一次不成就等数据到位再补一次。
    FocusOnReady(
        requester = if (keyInput) inputBoxRequester else null,
        key = if (keyInput) state.recent.size * 31 + state.hot.size else null,
        intervalMs = 120,
    )
    // 提交过搜索后，焦点交给结果墙的第一张卡；没提交过就别抢。
    val gridFocusKey: Int? = if (submitFocusTick > 0) submitFocusTick else null
    FocusOnReady(requester = gridRequester, key = gridFocusKey, intervalMs = 120)

    // 从详情返回结果墙：焦点恢复统一走 FocusMemory（卡片按 focusKey/focusIndex 认领），
    // 滚动位置由 VM 持有的 gridState 保留，这里不再需要私有的 restoreTick 信号。
    // 结果态 BACK 回发现页（searched 由 true 变 false）：焦点回到搜索框，方便改词重搜。
    // 首次进页 searched 初始就是 false，不能抢入口焦点（入口落点由 FocusOnReady 负责）。
    var prevSearched by remember { mutableStateOf(false) }
    LaunchedEffect(state.searched) {
        if (prevSearched && !state.searched) focusInput()
        prevSearched = state.searched
    }

    // 显式提交（回车 / 最近词 / 热搜 / AI）后，等本次加载与 AI 解析都结束，把焦点送到结果墙。
    // 用 submitSeq 而不是本地布尔：最近词 / 热搜入口在 ViewModel 里，本地标志覆盖不到，
    // 旧版从这些入口搜索后词区被卸载、焦点掉到左上角「返回」。
    // 只在 submitSeq 变化时跑一次，用 snapshotFlow 等加载结束；分页 loadMore 改 results.size
    // 不会重启本 effect，也就不会把焦点反复抢回第一卡。
    LaunchedEffect(submitSeq) {
        if (submitSeq == 0) return@LaunchedEffect
        snapshotFlow {
            state.loading || state.pending || state.refreshing || state.aiLoading
        }.first { anyBusy -> !anyBusy }
        if (state.results.isNotEmpty()) {
            submitFocusTick++ // 结果墙换了一批，FocusOnReady 重算落点
        } else {
            // 空结果 / 失败时墙不存在：焦点别留在已卸载的词区，落到筛选行 / 主动作 / 搜索框。
            focusIntoContent()
        }
    }

    // 进入打字态：BasicTextField 的 canFocus 要等 typing 触发重组才放开，
    // 在按键回调里同步 requestFocus 会撞上旧的 canFocus=false 而静默失败（第一次按确定没反应）。
    LaunchedEffect(typing) {
        if (typing) {
            runCatching { inputRequester.requestFocus() }
            keyboard?.show()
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
        // 整块标题都不画：这一页的正文是"输入框 + 词 + 结果"。
        // 42sp 的「搜索」加一句说明在横屏上要吃掉近 100dp——正好是一整排卡片；
        // 关键词已经写在输入框里、结果头也重复写了关键词，标题没有任何新增信息。
        // 用户原话是"把屏幕浪费了"。真正的层级靠输入框本身（它是页面上最宽的一条）来表达。
        val compact = state.results.isNotEmpty()
        Spacer(Modifier.height(if (compact) 8.dp else 12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .height(if (state.results.isNotEmpty()) 46.dp else 58.dp)
                .border(
                    width = if (inputFocused) 2.dp else 1.dp,
                    color = if (inputFocused) WeftColors.Accent else WeftColors.Outline,
                    shape = RoundedCornerShape(12.dp),
                )
                .background(WeftColors.Surface, RoundedCornerShape(12.dp))
                .padding(horizontal = 18.dp)
                .then(
                    if (!keyInput) {
                        Modifier
                    } else {
                        Modifier
                            .focusRequester(inputBoxRequester)
                            .onFocusChanged { boxFocused = it.isFocused }
                            .onPreviewKeyEvent { event ->
                                // 打字态整段让给文本域：它要收字符和左右移动光标。
                                if (typing) return@onPreviewKeyEvent false
                                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                when (event.key) {
                                    Key.DirectionCenter, Key.Enter -> {
                                        // 确认 = 开始打字：typing 放开 canFocus，由 LaunchedEffect 聚焦并弹键盘
                                        typing = true
                                        true
                                    }
                                    Key.DirectionDown -> {
                                        keyboard?.hide()
                                        focusBelowInput()
                                        true
                                    }
                                    // 排序与搜索框同行：右键直接落到排序首项（仅排序可见时）。
                                    Key.DirectionRight -> {
                                        if (state.searched && state.filterSupported) {
                                            filterFirstRequester.focusAfterDispatch()
                                            true
                                        } else {
                                            false
                                        }
                                    }
                                    else -> false
                                }
                            }
                            .focusable()
                    },
                ),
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
                            if (currentSourceName.isBlank()) "搜索片名、UP 主或频道"
                            else "在$currentSourceName 搜索，例如 三体",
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
                            vm.submitQuery()
                        }),
                        modifier = Modifier
                            .fillMaxWidth()
                            // 键模式下文本域平时不参与焦点：焦点摆在上面那个壳上，
                            // 只有按过确认（typing）才把它放进来收字符。
                            .focusProperties { canFocus = !keyInput || typing }
                            // 遥控器上别让键盘跟着焦点糊上来，按确认才弹（见 tvKeyboardGuard）
                            .tvKeyboardGuard(keepKeyboard = typing)
                            .focusRequester(inputRequester)
                            .onPreviewKeyEvent { event ->
                                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                when (event.key) {
                                    // 输入框 → 结果墙 / 发现区，由我们自己握手，不让焦点跑回导航
                                    Key.DirectionDown -> {
                                        keyboard?.hide()
                                        typing = false
                                        focusBelowInput()
                                        true
                                    }
                                    // 外接键盘/遥控器确认：文本域的 IME 动作在硬件键上不一定触发，
                                    // 这里直接提交一次，保证"打完字按确认"永远能搜。
                                    Key.DirectionCenter, Key.Enter -> {
                                        keyboard?.hide()
                                        typing = false
                                        vm.submitQuery()
                                        true
                                    }
                                    // 焦点在右侧「清除」上时按左要能回输入框
                                    Key.DirectionRight, Key.DirectionLeft -> false
                                    else -> false
                                }
                            }
                            .onFocusChanged { fieldFocused = it.isFocused },
                    )
                }
                if (state.query.isNotEmpty()) {
                    // 取消搜索比「删二十个字」便宜得多，必须给一个一按到底的出口。
                    // 用 34dp 纯图标圆钮而不是文字胶囊：它在搜索框内部，不能和右侧排序抢宽度。
                    var clearFocused by remember { mutableStateOf(false) }
                    Spacer(Modifier.width(8.dp))
                    FocusableSurface(
                        onClick = vm::clearQuery,
                        shape = RoundedCornerShape(50),
                        focusScale = 1.05f,
                        glow = false,
                        chrome = false,
                        onFocused = { clearFocused = it },
                        modifier = Modifier
                            .size(34.dp)
                            .then(
                                if (clearFocused) {
                                    Modifier.border(2.dp, WeftColors.Accent, RoundedCornerShape(50))
                                } else {
                                    Modifier
                                },
                            )
                            .background(
                                if (clearFocused) {
                                    WeftColors.Accent.copy(alpha = 0.16f)
                                } else {
                                    WeftColors.TextSecondary.copy(alpha = 0.12f)
                                },
                                RoundedCornerShape(50),
                            ),
                    ) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "清除搜索内容",
                                tint = if (clearFocused) WeftColors.Accent else WeftColors.TextSecondary,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                    }
                }
            }
        }

        }

        // 排序工具条：搜索框正下方独立一行（紧凑：青色竖条 + 13sp 组名 + 30dp 小 chip）。
        // 只在当前源支持服务端排序（如哔哩哔哩）且搜过后出现；A站这类不支持的源不显示，
        // 也不摆点了没反应的选项。整行高度约 38dp，不做 48dp 大胶囊。
        if (state.searched && state.filterSupported) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .width(3.dp)
                        .height(14.dp)
                        .background(WeftColors.Accent, RoundedCornerShape(2.dp)),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "排序",
                    style = WeftType.Label.copy(fontSize = 13.sp),
                    color = WeftColors.TextSecondary,
                )
                Spacer(Modifier.width(12.dp))
                SortSegmented(
                    state = state,
                    vm = vm,
                    firstRequester = filterFirstRequester,
                    onUp = focusInput,
                    onDown = focusFromFilterDown,
                    onLeftBoundary = focusInput,
                )
            }
        }

        // AI 入口只在「已配置并启用 AI」且「还没搜」的空态出现：未配置时根本用不了，
        // 不显示按钮，也不让用户点进去再看「去配置」。搜出结果后正文是结果墙，同样不占头部。
        if (!state.searched && state.aiAvailable) {
            // 一句话片单：不知道搜什么时，按场景让 AI 拆词。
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
                    text = "说个场景，自动拆成搜索词",
                    style = WeftType.Body,
                    color = WeftColors.TextDisabled,
                )
            }

            // 输入了内容时，额外给出「AI 理解这句话」作为另一种提交方式；输入框为空时不显示。
            if (state.query.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                WeftButton(
                    text = if (state.aiLoading) "正在理解…" else "AI 理解这句话",
                    icon = Icons.Rounded.AutoAwesome,
                    tone = ButtonTone.Ghost,
                    onClick = vm::submitWithAi,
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
                text = "AI 没听懂，已按原话搜索",
                style = WeftType.Body,
                color = WeftColors.TextSecondary,
            )
        }

        Spacer(Modifier.height(if (state.results.isNotEmpty()) 12.dp else 16.dp))

        // 有旧结果时的防抖等待 / 后台刷新：顶部 3dp 细进度条，不拆墙、不抢焦点。
        // 固定高度槽位，避免进度条出现 / 消失时结果墙上下跳动。
        Box(Modifier.fillMaxWidth().height(3.dp)) {
            if (topProgress) {
                RefreshProgressBar(Modifier.fillMaxWidth())
            }
        }

        // 错误 / 空态的主动作按钮按「上」回到筛选行或源分段，避免焦点停在页面中部出不来。
        val actionUpModifier = Modifier.onPreviewKeyEvent { event ->
            if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionUp) {
                focusFromStateAction()
                true
            } else {
                false
            }
        }

        // 头部（输入框 / 站点 / 筛选两行 / AI 行）高度固定，结果区吃掉剩余高度。
        // 错误 / 空 / 加载态在这个有界区域内居中；内容超高时可滚动，绝不把文案和按钮压成一条线。
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                // 失败且没有旧结果、当前也没有在途新查询：整页错误 + 重试。
                // 有旧结果时不进这里（墙上继续看，错误走 Toast/筛选行）；改词后的 pending 期间先显示加载。
                state.error != null && state.results.isEmpty() && !busy ->
                    StateCenterScroll(actionUpModifier) {
                        ErrorPane(
                            message = state.error.orEmpty(),
                            onRetry = vm::submitQuery,
                            actionFocusRequester = stateActionRequester,
                            compact = true,
                            title = "搜索失败",
                        )
                    }

                // 首次搜索 / 换词 / 切源 / 防抖等待：结果为空时整页加载，
                // 不把上一次的「没有找到」空态在新查询途中闪出来。
                busy && state.results.isEmpty() -> LoadingPane(
                    label = "正在搜索「${state.scopes.firstOrNull { it.id == state.sourceFilter }?.name.orEmpty()}」…",
                )

                // 有结果（含防抖 / 改筛选后台刷新中、刷新失败但保留旧结果）：结果墙常驻，焦点不丢；
                // 顶部细进度条由上方固定槽位渲染。
                state.results.isNotEmpty() -> ResultsBlock(
                    vm = vm,
                    state = state,
                    onOpen = { item, _ -> onOpen(item) },
                    gridState = gridState,
                    firstCardRequester = gridRequester,
                    firstRowUpRequester = firstRowUpRequester,
                )

                state.searched && !busy -> StateCenterScroll(actionUpModifier) {
                    EmptyPane(
                        // 1080p 上非紧凑版上下留白 52dp + 72dp 图标，带按钮时会把人顶到屏幕外，
                        // 用户只看到一句"没有找到"、找不到出口。结果区空态一律用紧凑版。
                        compact = true,
                        title = "没有找到「${state.effectiveQuery.ifBlank { state.query.trim() }}」",
                        // 被筛选筛空的时候，让人「换个说法」是在帮倒忙：词没错，条件太紧。
                        hint = when {
                            state.blockedByFilter -> "筛选条件太紧，放宽后再试。"
                            state.aiIntent != null -> "AI 改写的词没搜到，可按原话重搜。"
                            else -> "换个关键词试试。"
                        },
                        // 空态里的动作以前挂在 EmptyPane 外面，被 52dp 的上下留白顶到屏幕外，
                        // 用户只看到一句话、找不到出口。EmptyPane 自带 action 槽位，用它。
                        action = when {
                            state.blockedByFilter -> {
                                {
                                    WeftButton(
                                        text = "清除筛选",
                                        tone = ButtonTone.Ghost,
                                        onClick = vm::resetFilters,
                                        focusRequester = stateActionRequester,
                                    )
                                }
                            }
                            state.aiIntent != null -> {
                                {
                                    WeftButton(
                                        text = "按我原话重搜",
                                        tone = ButtonTone.Ghost,
                                        onClick = vm::retryWithoutAi,
                                        focusRequester = stateActionRequester,
                                    )
                                }
                            }
                            else -> null
                        },
                    )
                }

                else -> DiscoveryPane(
                    recent = state.recent,
                    hot = state.hot,
                    hotLoading = state.hotLoading,
                    onPick = vm::useKeyword,
                    onClearRecent = vm::clearRecent,
                    onRemoveRecent = vm::removeRecent,
                    recentFocus = recentRequester,
                    hotFocus = hotRequester,
                    onUpToInput = focusInput,
                )
            }
        }
    }
}

/**
 * 结果区里的错误 / 空态容器：在有界高度内居中；内容（图标 + 文案 + 按钮）超高时整列可滚动，
 * 而不是被父约束压成 0 高度——横屏电视高度有限，紧凑筛选条出现后剩余空间尤其紧。
 * [modifier] 用来挂方向键焦点桥（上键回到筛选行 / 搜索框）。
 */
@Composable
private fun StateCenterScroll(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        content()
    }
}

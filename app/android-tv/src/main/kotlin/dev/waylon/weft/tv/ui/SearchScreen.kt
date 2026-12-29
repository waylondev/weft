package dev.waylon.weft.tv.ui
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.provider.SearchFilter
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.ButtonTone
import dev.waylon.weft.ui.tv.EmptyPane
import dev.waylon.weft.ui.tv.ErrorPane
import dev.waylon.weft.ui.tv.FocusOnReady
import dev.waylon.weft.ui.tv.InputMode
import dev.waylon.weft.ui.tv.KeywordChip
import dev.waylon.weft.ui.tv.LoadingPane
import dev.waylon.weft.ui.tv.LocalInputMode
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
    val submitSeq by vm.submitSeq.collectAsStateWithLifecycle()
    val keyboard = LocalSoftwareKeyboardController.current
    var boxFocused by remember { mutableStateOf(false) }
    var fieldFocused by remember { mutableStateOf(false) }
    val inputFocused = boxFocused || fieldFocused
    // 结果墙的滚动位置由 VM 持有：从详情返回时停在原处，而不是回到第一个结果
    val gridState = vm.gridState
    LaunchedEffect(reselectTick) {
        if (reselectTick > 0) runCatching { gridState.scrollToItem(0) }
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
    val keyInput = LocalInputMode.current == InputMode.Key
    var typing by remember { mutableStateOf(false) }
    val inputBoxRequester = remember { FocusRequester() }
    val inputRequester = remember { FocusRequester() }
    // 筛选行第一枚 chip（排序「综合」）：源分段 ↓、结果墙 ↑ 的共同落点。
    val filterFirstRequester = remember { FocusRequester() }
    val gridRequester = remember { FocusRequester() }
    // 搜索后无结果时，错误页「重试」/ 空态「清除筛选」等主动作按钮的焦点锚点。
    val stateActionRequester = remember { FocusRequester() }
    // 输入框为空时按"下"应该落到发现区第一个词，而不是一个还不存在的筛选条。
    // 最近搜索和热搜是两个不同的词区，必须各用一个 requester：同一个 FocusRequester 不能同时绑两个节点。
    val recentRequester = remember { FocusRequester() }
    val hotRequester = remember { FocusRequester() }
    // 源范围分段：第一个是「全部源」，其后每个可搜索源一枚，requester 与选项一一对齐。
    val scopeRequesters = remember(state.scopes.size) {
        List(state.scopes.size + 1) { FocusRequester() }
    }
    val scopeOptions = remember(state.scopes) { listOf<String?>(null) + state.scopes.map { it.id } }
    val selectedScopeIndex = scopeOptions.indexOf(state.sourceFilter).coerceAtLeast(0)
    var submitFocusTick: Int by remember { mutableIntStateOf(0) }

    val focusInput: () -> Unit = {
        (if (keyInput) inputBoxRequester else inputRequester).focusAfterDispatch()
    }
    val focusSelectedScope: () -> Unit = {
        scopeRequesters.getOrNull(selectedScopeIndex)?.focusAfterDispatch()
    }
    // 搜索后无结果时，错误页「重试」或空态「清除筛选 / 按原话重搜」是否在屏上。
    // 与结果区 when 分支里按钮的有无保持一致：方向键必须能落到它们，不能在空/错态死掉。
    val hasErrorAction = state.error != null && state.results.isEmpty()
    val hasEmptyAction = state.searched && state.results.isEmpty() && state.error == null &&
        (state.blockedByFilter || state.aiIntent != null)
    val hasStateAction = hasErrorAction || hasEmptyAction

    // 从源分段（或单源时从输入框）进入内容区的统一落点：
    // 常驻筛选行 → 结果墙 → 空/错态主动作 → 未搜索的最近/热搜；都没有就回输入框改词。
    val focusIntoContent: () -> Unit = {
        when {
            state.searched && state.filterSupported -> filterFirstRequester.focusAfterDispatch()
            state.results.isNotEmpty() -> gridRequester.focusAfterDispatch()
            state.searched && hasStateAction -> stateActionRequester.focusAfterDispatch()
            state.searched -> focusInput()
            state.recent.isNotEmpty() -> recentRequester.focusAfterDispatch()
            else -> hotRequester.focusAfterDispatch()
        }
    }
    // 输入框按「下」：先进源分段（最外层的范围选择）；只有一个源时直接进内容区。
    val focusBelowInput: () -> Unit = {
        if (state.scopes.size > 1) focusSelectedScope() else focusIntoContent()
    }
    // 源分段按「下」：进入内容区（筛选行 / 结果墙 / 空错态动作 / 词区）。
    val focusFromScopeDown: () -> Unit = focusIntoContent
    // 筛选行按「下」：有结果进结果墙；空/错态去主动作按钮；没有可去的就回输入框。
    val focusFromFilterDown: () -> Unit = {
        when {
            state.results.isNotEmpty() -> gridRequester.focusAfterDispatch()
            hasStateAction -> stateActionRequester.focusAfterDispatch()
            else -> focusInput()
        }
    }
    // 空/错态动作按钮按「上」：先回筛选行（若有），再回源分段，单源则回输入框。
    val focusFromStateAction: () -> Unit = {
        when {
            state.filterSupported -> filterFirstRequester.focusAfterDispatch()
            state.scopes.size > 1 -> focusSelectedScope()
            else -> focusInput()
        }
    }
    // 结果墙第一行按「上」：有筛选行（单源可筛选）先回筛选行，否则回源分段；只有一个源时回输入框。
    val focusFromGridUp: () -> Unit = {
        when {
            state.results.isNotEmpty() && state.filterSupported -> filterFirstRequester.focusAfterDispatch()
            state.scopes.size > 1 -> focusSelectedScope()
            else -> focusInput()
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

    // 显式提交（回车 / 最近词 / 热搜 / AI）后，等本次加载与 AI 解析都结束，把焦点送到结果墙。
    // 用 submitSeq 而不是本地布尔：最近词 / 热搜入口在 ViewModel 里，本地标志覆盖不到，
    // 旧版从这些入口搜索后词区被卸载、焦点掉到左上角「返回」。
    // 只在 submitSeq 变化时跑一次，用 snapshotFlow 等加载结束；分页 loadMore 改 results.size
    // 不会重启本 effect，也就不会把焦点反复抢回第一卡。
    LaunchedEffect(submitSeq) {
        if (submitSeq == 0) return@LaunchedEffect
        snapshotFlow { state.loading to state.aiLoading }
            .first { (loading, aiLoading) -> !loading && !aiLoading }
        if (state.results.isNotEmpty()) {
            submitFocusTick++ // 结果墙换了一批，FocusOnReady 重算落点
        } else {
            // 空结果 / 失败时墙不存在：焦点别留在已卸载的词区，回到源分段这一可控行。
            focusSelectedScope()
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

        Box(
            modifier = Modifier
                .fillMaxWidth()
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
                                    // 输入框 → 筛选条 / 发现区，由我们自己握手，不让焦点跑回导航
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
                    // 取消搜索比「删二十个字」便宜得多，必须给一个一按到底的出口
                    Spacer(Modifier.width(12.dp))
                    KeywordChip(text = "清除", onClick = vm::clearQuery)
                }
            }
        }

        // 搜索范围放在最外层：搜索前就能选「全部 / 某个源」。选单源是该源真搜索、独立分页，
        // 不是在混合结果里本地过滤。只有一个可搜索源时这行是噪音，隐藏。
        if (state.scopes.size > 1) {
            Spacer(Modifier.height(10.dp))
            ScopeSegmentBar(
                scopes = state.scopes,
                selectedId = state.sourceFilter,
                requesters = scopeRequesters,
                counts = state.sourceCounts,
                total = state.results.size,
                onSelect = vm::setScope,
                onUp = focusInput,
                onDown = focusFromScopeDown,
            )
        }

        // 排序 / 时长只在「单一可筛选源」（如哔哩哔哩）搜过后常驻一行，改一项立即重搜。
        // 多源聚合、以及 A站这类不支持服务端筛选的单源不显示：避免同一结果流里只有一个源被筛，
        // 也避免摆出点了没反应的分区 / 排序。
        if (state.searched && state.filterSupported) {
            Spacer(Modifier.height(8.dp))
            SearchFilterBar(
                state = state,
                vm = vm,
                firstRequester = filterFirstRequester,
                onUpToScope = {
                    if (state.scopes.size > 1) focusSelectedScope() else focusInput()
                },
                onDown = focusFromFilterDown,
            )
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

        // 错误 / 空态的主动作按钮按「上」回到筛选行或源分段，避免焦点停在页面中部出不来。
        val actionUpModifier = Modifier.onPreviewKeyEvent { event ->
            if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionUp) {
                focusFromStateAction()
                true
            } else {
                false
            }
        }

        when {
            // 失败且没有旧结果：整页错误 + 重试。有旧结果时不进这里，墙上继续看，错误条在筛选行。
            state.error != null && state.results.isEmpty() ->
                Box(actionUpModifier) {
                    ErrorPane(
                        message = state.error.orEmpty(),
                        onRetry = vm::submitQuery,
                        actionFocusRequester = stateActionRequester,
                    )
                }

            // 首次搜索 / 换词 / 切源：结果已清空，整页加载。改筛选走 refreshing，结果墙不卸载。
            state.loading && state.results.isEmpty() -> LoadingPane(
                label = if (state.sourceFilter == null) {
                    "正在搜索所有源…"
                } else {
                    "正在搜索「${state.scopes.firstOrNull { it.id == state.sourceFilter }?.name ?: ""}」…"
                },
            )

            // 有结果（含改筛选后台刷新中、刷新失败但保留旧结果）：结果墙常驻，焦点不丢。
            state.results.isNotEmpty() -> ResultsBlock(
                vm = vm,
                state = state,
                onOpen = onOpen,
                gridState = gridState,
                gridRequester = gridRequester,
                onGridUp = focusFromGridUp,
            )

            state.searched -> Box(actionUpModifier) {
                EmptyPane(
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
                recentFocus = recentRequester,
                hotFocus = hotRequester,
            )
        }
    }
}

/**
 * 搜索框下的常驻范围分段：全部源 + 每个可搜索源。
 *
 * 搜索前就能选；选中单源后走该源独立搜索与分页，而不是在跨源聚合结果里本地过滤。
 * 上下键在分段与输入框、结果墙/词区之间闭环，左右交给 LazyRow 自身的焦点遍历。
 */
@Composable
private fun ScopeSegmentBar(
    scopes: List<SearchScopeOption>,
    selectedId: String?,
    requesters: List<FocusRequester>,
    /** 当前已加载结果里各源条数；单源模式只有当前源有值。 */
    counts: Map<String, Int>,
    /** 全部模式下的结果总数，显示在「全部源」上。 */
    total: Int,
    onSelect: (String?) -> Unit,
    onUp: () -> Unit,
    onDown: () -> Unit,
) {
    val options = remember(scopes) { listOf<String?>(null) + scopes.map { it.id } }
    val selectedIndex = options.indexOf(selectedId).coerceAtLeast(0)
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionUp -> {
                        onUp()
                        true
                    }
                    Key.DirectionDown -> {
                        onDown()
                        true
                    }
                    else -> false
                }
            },
    ) {
        itemsIndexed(options) { index, id ->
            val base = if (id == null) "全部源" else scopes.first { it.id == id }.name
            // 全部源只在全部模式标总数；各源标当前已加载条数（0 不显示，避免"0 条"误导）。
            val count = when {
                id == null -> if (selectedId == null && total > 0) total else null
                else -> counts[id]?.takeIf { it > 0 }
            }
            KeywordChip(
                text = if (count != null) "$base $count" else base,
                forceFocused = index == selectedIndex,
                focusRequester = requesters.getOrNull(index),
                onClick = { onSelect(id) },
            )
        }
    }
}

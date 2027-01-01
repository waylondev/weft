package dev.waylon.weft.tv.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import dev.waylon.weft.core.model.ContentState
import dev.waylon.weft.core.model.ContentFailures
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.model.PagedState
import dev.waylon.weft.core.model.StateAction
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.AmbientBackdrop
import dev.waylon.weft.ui.tv.FocusMemory
import dev.waylon.weft.ui.tv.FocusOnReady

@Composable
fun HomeScreen(
    vm: HomeViewModel,
    onOpen: (MediaItem) -> Unit,
    onResume: (MediaItem) -> Unit,
    /** 点「搜索」：跳到搜索页。首页不自己渲染输入框。 */
    onSearch: () -> Unit = {},
    /** 右上角的功能入口。「我的」「设置」和「搜索」一样是动作，不是页签。 */
    onMine: () -> Unit = {},
    onSettings: () -> Unit = {},
    /** 再点一次「首页」= 回顶。 */
    reselectTick: Int = 0,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val wallState by vm.wallState.collectAsStateWithLifecycle()
    val mineLoggedIn by vm.accountLoggedIn.collectAsStateWithLifecycle()
    /** 「更多 N」展开的类别面板：纯界面状态，不进 VM，退出首页自然收起。 */
    var categoriesOpen by remember { mutableStateOf(false) }
    /** 面板里的遥控器游标。放在这里而不是面板内部：状态跟着"面板是否打开"走才不会被重组重建。 */
    var categoryCursor by remember { mutableIntStateOf(0) }

    // 注意：首屏/慢源加载绝不能整屏 return 替换掉顶栏——源切换、搜索、设置和返回键必须
    // 始终可用（真机复现：PeerTube/Archive 超时的十几秒里整屏骨架，用户无法切源也无法返回）。
    // 加载态只占内容墙区域，由 HomeContent 内的 StateHost 统一承接，不遮挡顶栏与分区行。

    // chip 与分区永远按"骨架"画：还没取到内容的分区也得在，否则用户会以为它没了。
    val sections = remember(state.tabs, state.sections) {
        if (state.tabs.isNotEmpty()) state.tabs else state.sections
    }
    // 分区按源切开：B 站分区与 A 站频道是两套类目，混成一张表用户没法挑（见 HomeTabs.groupBySource）。
    val groups = remember(sections) { HomeTabs.groupBySource(sections) }
    // 选中的 key 决定"现在该看哪一区"：没选过就取第一区（默认打开就有内容）。
    val chosenKey = state.hotKey.ifBlank { sections.firstOrNull()?.key.orEmpty() }
    // 当前站点以 VM 与搜索共享的 activeProvider 为准；它尚未就绪时，用选中分区所属源兜底。
    val activeSource = state.activeProvider
        // 用“所有启用源”判断，而不是已加载分区：整页型源切过去后分区还在 home() 路上，
        // 若用 groups 会被立刻回退成 B 站，导致 chip 行/内容与选中源错位。
        .takeIf { id -> state.sourceList.any { it.first == id } }
        ?: remember(sections, chosenKey) {
            sections.firstOrNull { it.key == chosenKey }?.let(HomeTabs::sourceOf)
                ?: groups.firstOrNull()?.first.orEmpty()
        }
    val sourceSections = remember(groups, activeSource) {
        groups.firstOrNull { it.first == activeSource }?.second.orEmpty()
    }
    val gridState = vm.gridState(chosenKey)
    // 墙是否停在第一页顶部：决定分区行 DOWN 的显式焦点桥指向首卡，还是交给几何导航。
    // 深滚动时 index=0 首卡已被 LazyGrid 回收，再把 down 固定指向它会得到悬空目标。
    val wallAtTop = gridState.firstVisibleItemIndex == 0 &&
        gridState.firstVisibleItemScrollOffset == 0

    // 「分区行 DOWN 进墙」的位置恢复不再用索引 Map：FocusMemory 已按 key+index 记录最后聚焦卡，
    // ChipRow 按 DOWN 时发 requestRestore()，由目标卡自己要回焦点（与详情返回同一条真机验证过的
    // 链路）。gridState 也按 chosenKey 独立保存滚动位置，BACK 墙→chip 不重置滚动。

    // 当前墙的统一状态（加载 / 错误 / 空 / 内容）与墙尾分页状态，全部来自 VM 派生，
    // 页面不再自己拼 loading / error / empty 布尔。
    val hasWallContent = wallState is ContentState.Success || wallState is ContentState.Refreshing
    val pagedState = when {
        chosenKey in state.loadMoreError -> PagedState.Error(ContentFailures.unavailable())
        chosenKey in state.loadingMore -> PagedState.Loading
        else -> PagedState.Idle
    }
    val loadingLabel = if (state.loadingProvider != null) "正在连接内容源…" else "正在加载这个分区…"

    // 再点一次「首页」= 回顶（外部导航触发）。
    LaunchedEffect(reselectTick) {
        if (reselectTick > 0) runCatching { gridState.scrollToItem(0) }
    }

    // 手机横屏只有 ~390dp 高，电视约 540dp：顶部留白按视口给，别把第一排挤出去。
    val shortViewport = LocalConfiguration.current.screenHeightDp < 500

    // 三行焦点入口：顶栏当前源 / 搜索动作 / 分区当前 chip / 内容墙首卡。
    val sourceRequester = remember { FocusRequester() }
    val searchRequester = remember { FocusRequester() }
    val chipRequester = remember { FocusRequester() }
    val firstCardRequester = remember { FocusRequester() }
    /** 错误 / 空态主按钮（重试 / 去配置）的焦点入口，分区行 DOWN 在无卡片时落到它。 */
    val wallActionRequester = remember { FocusRequester() }
    // 分区行 DOWN「进入内容墙」信号：慢加载 / 错误 / 空态下目标尚未挂载，先记一次请求，
    // 由 HomeContent / StateHost 在首卡或主按钮就绪后用公共 FocusOnReady 重试落焦。
    // 信号只在「内容墙首卡真正落焦」（HomeContent 的 onEntryLanded 回调）或切分区 / 切源
    // （chosenKey 变化）时清零：错误/空态先落到「重试」按钮只是中间态，不能提前清零，
    // 否则用户点重试、内容墙切到 Success 后首卡挂载时已没有进入信号，会出现零焦点。
    var entrySignal by remember { mutableIntStateOf(0) }
    LaunchedEffect(chosenKey) { entrySignal = 0 }

    // 退出确认浮层：首页是根目的地，墙在顶部时第一次 BACK 即给出明确提示，2 秒内再按退出。
    var exitHintVisible by remember { mutableStateOf(false) }
    LaunchedEffect(exitHintVisible) {
        if (exitHintVisible) {
            delay(2000)
            exitHintVisible = false
        }
    }

    // 分区左右移动即切（防抖）：焦点在 chip 间移动会连续回调，快速横扫只在停下 180ms 后发最后一次。
    val switchScope = rememberCoroutineScope()
    var chipSwitchJob by remember { mutableStateOf<Job?>(null) }
    // 真正切换分区的唯一入口：换分区是新的浏览上下文，先清掉上一分区的焦点恢复点，
    // 避免新列表 DOWN 时按旧 index 误恢复到深处；随后才请求该分区数据。
    fun selectSection(key: String) {
        if (key.isBlank() || key == chosenKey) return
        FocusMemory.clearSpot()
        vm.selectHotKey(key)
    }

    fun onChipFocus(key: String) {
        // 程序化把焦点放回当前选中 chip（从墙/顶栏返回）时不重复请求加载。
        if (key.isBlank() || key == chosenKey) return
        chipSwitchJob?.cancel()
        chipSwitchJob = switchScope.launch {
            delay(180)
            selectSection(key)
        }
    }

    // 首页是根目的地。墙还滚在深处时，第一下 BACK 先平滑复位到顶部、把焦点交还当前分区
    // chip，避免在深层浏览位置误退出；墙已在顶部时，第一次 BACK 直接弹出居中退出确认浮层，
    // 2 秒内再按才 finish。电视上系统 Toast 常被弱化或落到屏外，真机表现为"没提示就退了"，
    // 所以这里用应用内浮层，且不抢焦点、不改变焦点链。
    val context = LocalContext.current
    val backScope = rememberCoroutineScope()
    var lastBackAt by remember { mutableLongStateOf(0L) }
    BackHandler(enabled = !categoriesOpen) {
        // 网格是否停在第一页顶部：客观滚动状态，触摸滑动不移动 Compose 焦点也能准确判断。
        val awayFromTop = gridState.firstVisibleItemIndex > 0 ||
            gridState.firstVisibleItemScrollOffset > 0
        if (awayFromTop) {
            exitHintVisible = false
            backScope.launch { gridState.scrollToItem(0) }
            FocusMemory.clearSpot()
            chipRequester.requestFocus()
            return@BackHandler
        }
        val now = System.currentTimeMillis()
        val act = context.findActivity()
        if (exitHintVisible && now - lastBackAt < 2000L) {
            exitHintVisible = false
            act?.finish()
        } else {
            lastBackAt = now
            exitHintVisible = true
        }
    }

    AmbientBackdrop(modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            HomeTopBar(
                onSearch = onSearch,
                onMine = onMine,
                onSettings = onSettings,
                compact = shortViewport,
                mineLoggedIn = mineLoggedIn,
                // 左上角站点切换器常驻：列出所有已启用源（含分区尚未加载的整页型源），
                // 哪怕只启用一个源也显示当前站点品牌徽标。
                sources = state.sourceList,
                activeSource = activeSource,
                onSelectSource = vm::selectProvider,
                sourceRequester = sourceRequester,
                searchRequester = searchRequester,
                chipRequester = chipRequester,
                onZone = { exitHintVisible = false },
            )
            if (sourceSections.isNotEmpty()) {
                ChipRow(
                    sections = sourceSections,
                    selectedKey = chosenKey,
                    onSelect = ::selectSection,
                    // 打开面板时把游标落在当前分区上：一眼看到"我原来在哪"，一次按键换到隔壁。
                    onMore = {
                        categoryCursor = sourceSections.indexOfFirst { it.key == chosenKey }.coerceAtLeast(0)
                        categoriesOpen = true
                    },
                    compact = shortViewport,
                    chipRequester = chipRequester,
                    firstCardRequester = firstCardRequester,
                    wallActionRequester = wallActionRequester,
                    wallHasContent = hasWallContent,
                    wallAtTop = wallAtTop,
                    onRequestEnterWall = { entrySignal += 1 },
                    sourceRequester = sourceRequester,
                    onChipFocus = ::onChipFocus,
                    onZone = { exitHintVisible = false },
                )
            } else {
                // 分区目录还没回来（整页型源 home() 路上、或首屏分类尚未发布）：占住与 ChipRow
                // 等高的位置（chip 34dp + 上下各 2dp），避免分区行消失让内容墙上下跳动、焦点行丢失。
                Spacer(Modifier.height(38.dp))
            }
            // 冷启动入口：分区行挂好后把真实系统焦点落到当前 chip（简单行节点，比懒加载首卡
            // 更易在真机拿到焦点）。key 取首个分区，列表就绪/切源后触发；详情返回时 key 不变
            // 且 restorePending=true，FocusOnReady 内部直接让位给"恢复原卡"，不会抢焦。
            FocusOnReady(
                requester = chipRequester,
                key = sourceSections.firstOrNull()?.key,
                isFocused = { FocusMemory.hasContentFocus() },
            )
            HomeContent(
                wall = wallState,
                onOpen = onOpen,
                gridState = gridState,
                firstCardRequester = firstCardRequester,
                firstRowUpRequester = chipRequester,
                actionFocusRequester = wallActionRequester,
                onZone = { exitHintVisible = false },
                pagedState = pagedState,
                onRetryLoadMore = { if (chosenKey.isNotBlank()) vm.loadMore(chosenKey) },
                onLoadMore = { if (chosenKey.isNotBlank()) vm.loadMore(chosenKey) },
                loadingLabel = loadingLabel,
                // 固定榜单/必刷是一次性全量，滚到末尾给一句真实条数；真分页源到底只说一句。
                endHint = if (chosenKey in state.endedKeys) "已经到底了" else null,
                failedSources = if (state.loading) emptyList() else state.failedSources,
                // 错误 / 空态的「重试」只重取当前这一屏（整页型源走 home()，目录型源重取分区），
                // 不接整页 refresh——否则在别的分区点重试，画面只抓推荐区、一动不动（真机复现）。
                onRetry = vm::retryCurrentSection,
                onAction = { action ->
                    when (action.key) {
                        StateAction.CONFIGURE -> onSettings()
                        StateAction.BACK -> chipRequester.requestFocus()
                    }
                },
                onBack = { chipRequester.requestFocus() },
                compact = shortViewport,
                entrySignal = entrySignal,
                onEntryLanded = { entrySignal = 0 },
                modifier = Modifier.weight(1f),
            )
        }
        // 全部分区：盖在首页上，选完即收起。放这一层是为了不打断内容墙的滚动位置。
        if (categoriesOpen) {
            CategoryPanel(
                sections = sourceSections,
                sourceName = state.sourceNames[activeSource] ?: activeSource,
                selectedKey = chosenKey,
                cursor = categoryCursor,
                onCursor = { categoryCursor = it },
                onPick = {
                    selectSection(it)
                    categoriesOpen = false
                },
                onClose = { categoriesOpen = false },
            )
        }

        // 退出确认浮层：叠在最上层，不抢焦点；2 秒自动消失，焦点移动也会收起。
        ExitConfirmHint(visible = exitHintVisible)
    }
}

/**
 * 首页退出确认浮层：比系统 Toast 更显眼（电视上 Toast 常被弱化或落到屏外，真机表现为
 * 「没提示就退出了」），但不是模态对话框——不抢焦点、不锁按键，2 秒自动收起，
 * 焦点移动（用户按方向键继续浏览）时由 onZone 回调提前取消。
 */
@Composable
private fun ExitConfirmHint(visible: Boolean) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(160)) + scaleIn(initialScale = 0.94f),
        exit = fadeOut(tween(120)) + scaleOut(targetScale = 0.97f),
    ) {
        Box(
            Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(WeftColors.SurfaceHigh)
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    Modifier
                        .width(4.dp)
                        .height(34.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(WeftColors.Accent),
                )
                Column {
                    Text(
                        text = "再按一次返回键退出应用",
                        style = WeftType.Title.copy(fontSize = 17.sp),
                        color = WeftColors.TextPrimary,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "2 秒内再按返回确认，按方向键继续浏览",
                        style = WeftType.Label.copy(fontSize = 12.sp),
                        color = WeftColors.TextSecondary,
                    )
                }
            }
        }
    }
}

/** 首页焦点所在的横向层级：由顶栏 / 分区行 / 内容墙在获焦时通过 onZone 上报。 */
internal enum class HomeZone { Wall, Chip, Chrome }

/** 从 Compose LocalContext 向上找到真正的 Activity（可能被 ContextThemeWrapper 包裹）。 */
private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

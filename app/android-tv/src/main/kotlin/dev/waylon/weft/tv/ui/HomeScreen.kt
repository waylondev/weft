package dev.waylon.weft.tv.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.ui.tv.AmbientBackdrop
import dev.waylon.weft.ui.tv.FocusOnReady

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
    /** 「更多 N」展开的类别面板：纯界面状态，不进 VM，退出首页自然收起。 */
    var categoriesOpen by remember { mutableStateOf(false) }
    /** 面板里的遥控器游标。放在这里而不是面板内部：状态跟着"面板是否打开"走才不会被重组重建。 */
    var categoryCursor by remember { mutableIntStateOf(0) }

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
    // 热门分区按源切开：B 站分区与 A 站频道是两套类目，混成一张表用户没法挑（见 HomeTabs.groupBySource）。
    val groups = remember(hot) { HomeTabs.groupBySource(hot) }
    val hotKey = state.hotKey.ifBlank { hot.firstOrNull()?.key.orEmpty() }
    // 当前源不单独存一份状态：它就是"选中的那一区属于哪个源"。少一份状态就少一处不同步。
    val activeSource = remember(hot, hotKey) {
        hot.firstOrNull { it.key == hotKey }?.let(HomeTabs::sourceOf)
            ?: groups.firstOrNull()?.first.orEmpty()
    }
    val sourceSections = remember(groups, activeSource) {
        groups.firstOrNull { it.first == activeSource }?.second.orEmpty()
    }
    val showHot = state.topTab == 1
    // 选中的 key 决定"现在该看哪一区"；内容按 key 去 sections 里取，取不到就是还没回来。
    val chosenKey = if (showHot) hotKey else recommendKey.orEmpty()
    val section = state.sections.firstOrNull { it.key == chosenKey }
    // 只看"这一区的第一页是不是真的在路上"。
    // 原来还叠了一个 `section == null && !loading` 的兜底：那一页如果失败/超时，section 永远是 null，
    // 这个兜底就让页面永远停在「正在加载…」——真机实测推荐流超时后，用户看到的就是一块永远转圈的
    // 空地，既没有说明也没有重试入口。
    val sectionLoading = chosenKey.isNotEmpty() && chosenKey in state.loadingSections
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
    val entryRequester = remember { FocusRequester() }
    val wallRequester = remember { FocusRequester() }
    // 顶部三行的焦点入口：页签 → 源行 → 分区行 → 内容墙首卡。
    // 每一行都是独立的懒列表，Compose 的几何焦点搜索跨不过去（真机上从源行按 ↓ 会
    // 在两枚源胶囊之间横跳，永远下不到分区行），所以下行一律显式接。
    val sourceRequester = remember { FocusRequester() }
    val chipRequester = remember { FocusRequester() }
    val topRequester = remember { FocusRequester() }
    val showContinue = !showHot && state.continueWatching.isNotEmpty()
    // 源行只在接了不止一个源时出现：出现与否只在这里判断一次，渲染和按键路由都用它。
    val hasSourceRow = showHot && groups.size >= 2
    val hasChipRow = showHot && sourceSections.isNotEmpty()

    // 冷启动焦点：落在这一屏的第一张卡上，按确定就开始看。
    // 停在顶部页签的话，用户得先摸方向键才能开始，这是"打开就能用"和"打开还要找"的区别。
    // 数据是异步回来的、卡片也才刚进组合，一次性 request 常打在"还没绑上"的空档里，
    // 而且失败会被静默吞掉——所以重试几次，谁先成功谁算。
    FocusOnReady(
        requester = entryRequester,
        key = if (section != null || showContinue) chosenKey else null,
        attempts = 6,
        intervalMs = 300,
    )

    AmbientBackdrop(modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            HomeTopBar(
                topTab = state.topTab,
                onTab = vm::selectTopTab,
                onSearch = onSearch,
                compact = shortViewport,
                onExitDown = {
                    when {
                        hasSourceRow -> moveFocusTo(sourceRequester)
                        hasChipRow -> moveFocusTo(chipRequester)
                        else -> false
                    }
                },
                requester = topRequester,
                // 源选择并进这一行：页签、源都是"看哪个"这一级
                sources = if (hasSourceRow) groups.map { (id, _) -> id to (state.sourceNames[id] ?: id) } else emptyList(),
                activeSource = activeSource,
                // 换源 = 选这个源的第一区：源本身不是"一屏内容"，选完总得落到某一区上。
                onSelectSource = { id ->
                    groups.firstOrNull { it.first == id }?.second?.firstOrNull()?.let { vm.selectHotKey(it.key) }
                },
                sourceRequester = sourceRequester,
                sourceOnExitUp = { moveFocusTo(topRequester) },
                sourceOnExitDown = if (hasChipRow) ({ moveFocusTo(chipRequester) }) else null,
            )
            if (hasChipRow) {
                ChipRow(
                    sections = sourceSections,
                    selectedKey = chosenKey,
                    onSelect = vm::selectHotKey,
                    // 打开面板时把游标落在当前分区上：一眼看到"我原来在哪"，一次按键换到隔壁。
                    onMore = {
                        categoryCursor = sourceSections.indexOfFirst { it.key == chosenKey }.coerceAtLeast(0)
                        categoriesOpen = true
                    },
                    compact = shortViewport,
                    requester = chipRequester,
                    onExitUp = {
                        if (hasSourceRow) moveFocusTo(sourceRequester) else moveFocusTo(topRequester)
                    },
                    onExitDown = { moveFocusTo(wallRequester) },
                )
            }
            HomeContent(
                section = section,
                continueItems = state.continueWatching,
                showContinue = showContinue,
                onResume = onResume,
                onOpen = onOpen,
                gridState = gridState,
                entryRequester = entryRequester,
                wallRequester = wallRequester,
                // 首页首卡/「继续观看」首卡往上：热门页回分区行，推荐页回当前页签（几何搜索会落到「热门」）。
                headerExitUp = if (hasChipRow) ({ moveFocusTo(chipRequester) }) else ({ moveFocusTo(topRequester) }),
                loadingMore = chosenKey in state.loadingMore,
                loadingSection = sectionLoading,
                emptyHint = when {
                    !showHot && recommendKey == null -> "这个源没有推荐流，去「热门」按分区看"
                    chosenKey in state.emptyKeys -> "这个分区暂时没有内容"
                    else -> "没取到这个分区，检查网络后重试"
                },
                onLoadMore = { section?.let { vm.loadMore(it.key) } },
                error = state.error,
                // 空态的「重试」只该重取这一区：接整页刷新时它只抓推荐区，
                // 在别的分区按下去画面一动不动（真机复现），看起来就是按钮坏了。
                onRetry = {
                    if (state.error != null || chosenKey.isBlank()) vm.refresh() else vm.retrySection(chosenKey)
                },
                failedSources = if (state.loading) emptyList() else state.failedSources,
                compact = shortViewport,
                modifier = Modifier.weight(1f),
            )
        }
        // 全部分区：盖在首页上，选完即收起。放这一层是为了不打断内容墙的滚动位置。
        if (categoriesOpen && showHot) {
            CategoryPanel(
                sections = sourceSections,
                sourceName = state.sourceNames[activeSource] ?: activeSource,
                selectedKey = chosenKey,
                cursor = categoryCursor,
                onCursor = { categoryCursor = it },
                onPick = {
                    vm.selectHotKey(it)
                    categoriesOpen = false
                },
                onClose = { categoriesOpen = false },
            )
        }
    }
}

/**
 * 顶部：两个一级页签 + 搜索。
 *
 * 页签用选中态而不是下划线：电视上离得远，一块有底色的胶囊比 1px 线更容易认。
 */

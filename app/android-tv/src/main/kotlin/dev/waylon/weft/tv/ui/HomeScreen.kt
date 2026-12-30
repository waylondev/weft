package dev.waylon.weft.tv.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import android.widget.Toast
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import dev.waylon.weft.core.model.FeedKeys
import dev.waylon.weft.core.model.FeedSection
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.ui.tv.AmbientBackdrop
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.DisposableEffect
import dev.waylon.weft.tv.player.TvKeyBus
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
    val mineLoggedIn by vm.accountLoggedIn.collectAsStateWithLifecycle()
    /** 「更多 N」展开的类别面板：纯界面状态，不进 VM，退出首页自然收起。 */
    var categoriesOpen by remember { mutableStateOf(false) }
    /** 面板里的遥控器游标。放在这里而不是面板内部：状态跟着"面板是否打开"走才不会被重组重建。 */
    var categoryCursor by remember { mutableIntStateOf(0) }

    if (state.loading && state.sections.isEmpty()) {
        AmbientBackdrop(Modifier.fillMaxSize()) { HomeSkeleton() }
        return
    }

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
        .takeIf { id -> groups.any { it.first == id } }
        ?: remember(sections, chosenKey) {
            sections.firstOrNull { it.key == chosenKey }?.let(HomeTabs::sourceOf)
                ?: groups.firstOrNull()?.first.orEmpty()
        }
    val sourceSections = remember(groups, activeSource) {
        groups.firstOrNull { it.first == activeSource }?.second.orEmpty()
    }
    val section = state.sections.firstOrNull { it.key == chosenKey }
    // 只看"这一区的第一页是不是真的在路上"。
    // 原来还叠了一个 `section == null && !loading` 的兜底：那一页如果失败/超时，section 永远是 null，
    // 这个兜底就让页面永远停在「正在加载…」——真机实测推荐流超时后，用户看到的就是一块永远转圈的
    // 空地，既没有说明也没有重试入口。
    val sectionLoading = chosenKey.isNotEmpty() && chosenKey in state.loadingSections
    val gridState = vm.gridState(chosenKey)

    // 换分区要回顶：用户选「动画」是来看动画的，不该继承上一段的滚动位置。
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
    // 内容墙是否接管遥控器（自持游标）。默认接管：进页面就有高亮，按方向键就能走。
    var wallActive by remember { mutableStateOf(true) }
    // ---- 上面那一层：应用自持游标 ----
    // 墙放开按键之后，"源/图标行"和"分区行"同属上面这一层，用 topLevel 区分谁在接键。
    // 之所以不让它们靠 Compose 焦点：真机上 requestFocus 对胶囊常常"返回成功但不给焦点"，
    // 用户往上按就卡在分区行，右上角「搜索/我的/设置」永远进不去（用户原话"点不动"）。
    // 现在高亮照游标画，按键由一个 handler 统一分派——同一时刻只有一个持有者。
    var topLevel by remember { mutableStateOf(TopLevel.Chip) }
    var chromeCursor by remember { mutableIntStateOf(0) }
    var chipCursor by remember { mutableIntStateOf(0) }
    // 分区"左右移动即切"的防抖：快速横扫只在停下 180ms 后发最后一次请求。
    val switchScope = rememberCoroutineScope()
    var chipSwitchJob by remember { mutableStateOf<Job?>(null) }
    // 从分区行按 ↓ 主动进墙时递增：让内容墙回到第一排第一张（详情返回的位置恢复不受影响）。
    var wallEntryTick by remember { mutableIntStateOf(0) }
    // 顶层再按一次返回才退出：第一次只提示，2 秒内第二次才 finish。
    var exitArmed by remember { mutableStateOf(false) }
    var exitArmedAt by remember { mutableStateOf(0L) }
    val context = LocalContext.current
    // 顶部两行的焦点入口：源行 → 分区行 → 内容墙首卡。
    // 每一行都是独立的懒列表，Compose 的几何焦点搜索跨不过去（真机上从源行按 ↓ 会
    // 在两枚源胶囊之间横跳，永远下不到分区行），所以下行一律显式接。
    val sourceRequester = remember { FocusRequester() }
    val chipRequester = remember { FocusRequester() }
    val searchRequester = remember { FocusRequester() }
    // ---- 分区：左右移动即切（防抖），程序化定位不触发 ----
    // 只在用户主动按 ←/→ 移动游标时调度切换；从内容墙 ↑ 回分区行、源行 ↓ 进分区行都是
    // 把游标程序化定位到"当前选中项"，不走左右键，因此不会误切。早先"焦点即切"被诟病，
    // 是因为系统几何焦点残留把光标丢到最近胶囊、onFocus 回调误触发；现在只认用户的左右键。
    // ---- 切分区时不清空列表 ----
    // 新内容回来之前继续显示上一屏（顶部一条细进度），否则每次换分区都是"先白一下再出图"。
    var lastSection by remember { mutableStateOf<FeedSection?>(null) }
    LaunchedEffect(section) {
        if (section != null && section.items.isNotEmpty()) lastSection = section
    }
    val shownSection = section ?: if (sectionLoading) lastSection else null
    // 左上角站点切换器常驻：哪怕只启用一个源，也显示当前站点的品牌徽标，
    // 它是「我现在在哪个站、搜索会搜哪个站」的唯一可见答案，也是最外层切换入口。
    val hasSourceRow = groups.isNotEmpty()
    val hasChipRow = sourceSections.isNotEmpty()

    // 顶栏这一行有哪些东西：站点徽标（每个启用源一枚）+ 右侧三个动作。
    val sourceList = remember(groups, state.sourceNames) {
        groups.map { (id, _) -> id to (state.sourceNames[id] ?: id) }
    }
    val chromeCount = sourceList.size + 3
    // 分区行摆出来的就是这七枚（选中项被顶进去也在这里面），行末再钉一枚「更多」。
    // 按键路由必须和渲染同源：拿全量分区列表按下标去切，光标停在「更多」上会切到
    // 某个屏幕上没显示的分区——用户原话"点完分区还是那几条内容"。
    val chipList = remember(sourceSections, chosenKey) { chipSlots(sourceSections, chosenKey) }
    val chipCount = chipList.size + 1
    // 左右移动即切的实际调度：行末「更多」不是分区（getOrNull 为 null），不触发。
    fun scheduleChipSwitch(index: Int) {
        val key = chipList.getOrNull(index)?.key ?: return
        chipSwitchJob?.cancel()
        chipSwitchJob = switchScope.launch {
            delay(180)
            vm.selectHotKey(key)
        }
    }
    // 换源/换分区后条目数会变：游标夹回合法范围，别指到已经不存在的格子上。
    LaunchedEffect(chromeCount, chipCount) {
        chromeCursor = chromeCursor.coerceIn(0, (chromeCount - 1).coerceAtLeast(0))
        chipCursor = chipCursor.coerceIn(0, (chipCount - 1).coerceAtLeast(0))
    }
    // 上面那一层（源/图标行 + 分区行）的按键入口。
    val topKey by rememberUpdatedState<(Int) -> Boolean> { keyCode ->
        val ok = keyCode == android.view.KeyEvent.KEYCODE_ENTER ||
            keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER ||
            keyCode == android.view.KeyEvent.KEYCODE_NUMPAD_ENTER
        // 返回键逐级原路返回：分区行 → 源行；源行已是最顶层，再按一次才退出（防误触）。
        if (keyCode == android.view.KeyEvent.KEYCODE_BACK) {
            when (topLevel) {
                TopLevel.Chip -> {
                    topLevel = TopLevel.Chrome
                    chromeCursor = sourceList.indexOfFirst { it.first == activeSource }.coerceAtLeast(0)
                }
                TopLevel.Chrome -> {
                    val now = System.currentTimeMillis()
                    if (exitArmed && now - exitArmedAt < 2000L) {
                        (context as? android.app.Activity)?.finish()
                    } else {
                        exitArmed = true
                        exitArmedAt = now
                        Toast.makeText(context, "再按一次返回键退出", Toast.LENGTH_SHORT).show()
                        switchScope.launch {
                            delay(2000)
                            exitArmed = false
                        }
                    }
                }
            }
            return@rememberUpdatedState true
        }
        // 任意方向/确认操作都取消"再按一次退出"的待发状态。
        exitArmed = false
        when (topLevel) {
            TopLevel.Chrome -> when {
                keyCode == android.view.KeyEvent.KEYCODE_DPAD_LEFT -> {
                    chromeCursor = (chromeCursor - 1).coerceAtLeast(0)
                    true
                }
                keyCode == android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    chromeCursor = (chromeCursor + 1).coerceAtMost(chromeCount - 1)
                    true
                }
                // 往下 = 分区行：写清"这一下是去看内容的"，不是又一个顶栏格子。
                keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN -> {
                    topLevel = TopLevel.Chip
                    chipCursor = chipList.indexOfFirst { it.key == chosenKey }.coerceAtLeast(0)
                    true
                }
                // 顶栏已经是最上面：往上没有东西，吃掉这一下，别让焦点飘走。
                keyCode == android.view.KeyEvent.KEYCODE_DPAD_UP -> true
                ok -> {
                    when {
                        chromeCursor in sourceList.indices -> {
                            vm.selectProvider(sourceList[chromeCursor].first)
                        }
                        chromeCursor == sourceList.size -> onSearch()
                        chromeCursor == sourceList.size + 1 -> onMine()
                        else -> onSettings()
                    }
                    true
                }
                else -> false
            }
            TopLevel.Chip -> when {
                keyCode == android.view.KeyEvent.KEYCODE_DPAD_LEFT -> {
                    chipCursor = (chipCursor - 1).coerceAtLeast(0)
                    scheduleChipSwitch(chipCursor)
                    true
                }
                keyCode == android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    chipCursor = (chipCursor + 1).coerceAtMost(chipCount - 1)
                    scheduleChipSwitch(chipCursor)
                    true
                }
                // 往上 = 顶栏（有源就是当前源那枚，没源就是「搜索」）。
                keyCode == android.view.KeyEvent.KEYCODE_DPAD_UP -> {
                    topLevel = TopLevel.Chrome
                    chromeCursor = sourceList.indexOfFirst { it.first == activeSource }.coerceAtLeast(0)
                    true
                }
                // 往下 = 进内容墙，并回到第一排第一张（避免停在上次逛到的第二排）。
                keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN -> {
                    wallActive = true
                    wallEntryTick += 1
                    true
                }
                ok -> {
                    chipSwitchJob?.cancel()
                    val picked = chipList.getOrNull(chipCursor)
                    if (picked != null) {
                        vm.selectHotKey(picked.key)
                    } else {
                        // 末尾那枚是「更多」：打开全部分区面板。
                        categoryCursor = sourceSections.indexOfFirst { it.key == chosenKey }.coerceAtLeast(0)
                        categoriesOpen = true
                    }
                    true
                }
                else -> false
            }
        }
    }
    val wallHolds by rememberUpdatedState(wallActive)
    DisposableEffect(Unit) {
        val handler: (Int, Int) -> Boolean = handler@{ keyCode, action ->
            if (action != android.view.KeyEvent.ACTION_DOWN) return@handler false
            // 墙在位时一律不接：内容墙有自己的 handler，本层只负责"墙把遥控器放开之后"。
            if (wallHolds) return@handler false
            val r = topKey(keyCode)
            android.util.Log.i("WeftKey", "top key=$keyCode level=$topLevel taken=$r")
            r
        }
        TvKeyBus.push(handler)
        onDispose { TvKeyBus.remove(handler) }
    }
    // 首卡往上 / 第一排往上：两条路都要回到分区行，且都是"写游标"而不是要系统焦点。
    val leaveWall: () -> Boolean = {
        android.util.Log.i("WeftKey", "leaveWall")
        if (hasChipRow) {
            topLevel = TopLevel.Chip
            chipCursor = chipList.indexOfFirst { it.key == chosenKey }.coerceAtLeast(0)
        } else {
            // 没有分区行的源（整页渲染老路径）：墙往上/返回直接回顶栏，别停在不可见的分区层。
            topLevel = TopLevel.Chrome
            chromeCursor = sourceList.indexOfFirst { it.first == activeSource }.coerceAtLeast(0)
        }
        wallActive = false
        true
    }

    // 冷启动焦点：落在这一屏的第一张卡上，按确定就开始看。
    // 停在顶栏的话，用户得先摸方向键才能开始，这是"打开就能用"和"打开还要找"的区别。
    // 数据是异步回来的、卡片也才刚进组合，一次性 request 常打在"还没绑上"的空档里，
    // 而且失败会被静默吞掉——所以重试几次，谁先成功谁算。
    FocusOnReady(
        requester = entryRequester,
        key = if (section != null) chosenKey else null,
        attempts = 6,
        intervalMs = 300,
    )

    AmbientBackdrop(modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            HomeTopBar(
                onSearch = onSearch,
                onMine = onMine,
                onSettings = onSettings,
                compact = shortViewport,
                mineLoggedIn = mineLoggedIn,
                // 顶栏内部的上下左右全由上面的 topKey 分派，不再挂几何桥。
                onExitDown = null,
                // 源选择：顶栏左侧唯一的"看哪家"，与右侧动作分成两簇。
                sources = sourceList,
                activeSource = activeSource,
                // 换站点 = 选这个源的第一区，并写入与搜索共享的当前站点。
                onSelectSource = vm::selectProvider,
                sourceRequester = sourceRequester,
                searchRequester = searchRequester,
                // 顶栏内部的左右不再用 requestFocus 造桥：那套在真机上"调用成功但不给焦点"，
                // 表现就是用户按 → 到右上角的搜索/我的/设置上完全没反应（"点不动"）。
                // 同一行内的空间导航交给系统几何搜索，它在这一层是可靠的。
                sourceOnExitRight = null,
                sourceOnExitLeft = null,
                sourceOnExitUp = null,
                sourceOnExitDown = null,
                onChromeFocus = {
                    // 系统焦点一旦落到顶栏，就把按键权从内容墙收回来，避免 ↓ 被墙吞掉、跳过分区行。
                    wallActive = false
                    topLevel = TopLevel.Chrome
                },
                chromeActive = !wallActive && topLevel == TopLevel.Chrome,
                cursor = if (!wallActive && topLevel == TopLevel.Chrome) chromeCursor else -1,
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
                    requester = null,
                    // 上下左右同样由 topKey 分派：分区行往上才是顶栏、往下才是内容墙。
                    onExitUp = null,
                    onExitDown = null,
                    onChromeFocus = {
                        wallActive = false
                        topLevel = TopLevel.Chip
                    },
                    chromeActive = !wallActive && topLevel == TopLevel.Chip,
                    cursor = if (!wallActive && topLevel == TopLevel.Chip) chipCursor else -1,
                )
            }
            if (sectionLoading && shownSection != null && shownSection !== section) {
                // 细进度条：告诉用户"正在换，上一屏先留着"，而不是整片变空。
                SwitchProgressBar()
            }
            HomeContent(
                section = shownSection,
                onOpen = onOpen,
                gridState = gridState,
                entryRequester = entryRequester,
                wallRequester = wallRequester,
                // 首卡往上：回分区行（几何搜索跨不出 LazyGrid，必须显式接）。
                headerExitUp = if (hasChipRow) ({ leaveWall() }) else null,
                wallActive = wallActive,
                entryTick = wallEntryTick,
                // 第一排再往上：把遥控器交回分区行，并放开游标。
                onWallExit = { leaveWall() },
                loadingMore = chosenKey in state.loadingMore,
                // 固定榜单/必刷是一次性全量，滚到末尾给一句真实条数；真分页源到底只说一句。
                // 所有列表到底统一一句话：用户不关心榜单具体多少条，也保证 B站 / A站表现一致。
                endHint = if (chosenKey in state.endedKeys) "已经到底了" else null,
                loadingSection = sectionLoading,
                emptyHint = when {
                    chosenKey in state.emptyKeys -> "这个分区暂时没有内容"
                    else -> "没取到这个分区，检查网络后重试"
                },
                // 直接用稳定的 chosenKey，不捕获可能在切分区加载窗口里为 null 的 section。
                onLoadMore = { if (chosenKey.isNotBlank()) vm.loadMore(chosenKey) },
                loadMoreError = chosenKey in state.loadMoreError,
                onRetryLoadMore = { if (chosenKey.isNotBlank()) vm.loadMore(chosenKey) },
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
        if (categoriesOpen) {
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

/**
 * 上面那一层现在是谁在接键。
 *
 * 只有两个值：顶栏那一行（源 + 搜索/我的/设置）和分区行。
 * 内容墙不进这个枚举——它由 [wallActive] 单独表示，因为墙一旦在位，
 * 上下左右连同确认全都归它，不再和上面这层协商。
 */
internal enum class TopLevel { Chrome, Chip }

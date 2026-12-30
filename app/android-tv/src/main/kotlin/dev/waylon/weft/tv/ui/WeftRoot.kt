package dev.waylon.weft.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.model.composeTitle
import dev.waylon.weft.core.model.isGenericEpisodeTitle
import dev.waylon.weft.core.provider.ProviderHub
import dev.waylon.weft.tv.di.PlayerEpisode
import dev.waylon.weft.tv.di.PlayerRequest
import dev.waylon.weft.tv.di.koinGet
import dev.waylon.weft.tv.nav.Destination
import dev.waylon.weft.tv.player.PlayerScreen
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tv.ButtonTone
import dev.waylon.weft.ui.tv.FocusMemory
import dev.waylon.weft.ui.tv.WeftButton
import dev.waylon.weft.ui.tv.FocusRecovery
import kotlinx.coroutines.delay
import dev.waylon.weft.tv.diag.Diag
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.FocusableSurface

@Composable
fun WeftRoot(
    initial: List<Destination> = listOf(Destination.Home),
    /** 变化即重建返回栈：外部直达（am start）在热启动下也能重新定位。 */
    reloadKey: Any? = Unit,
) {
    // 返回栈由调用方给定：外部直达（DeepLink）会把上级页面一起压进来，
    // 这样「返回」行为和手动点进去完全一致。
    val backStack: SnapshotStateList<Destination> = remember(reloadKey, initial) {
        mutableStateListOf<Destination>().apply { addAll(initial.ifEmpty { listOf(Destination.Home) }) }
    }
    val current = backStack.last()

    // 「我的」的滚动位置挂在根上：进详情/播放会把页面整棵移出组合，
    // 状态留在页面内部的话，返回后永远回到顶部，看到第 8 行再往回走等于重来一遍。
    // 首页的滚动位置改由 HomeViewModel 按分区持有（首页现在一个分区一片内容墙）。
    val mineScrollState = rememberScrollState()
    // 进入详情前的来源卡片：收藏要落结构化的播放量/日期/时长，而 MediaDetail 只有格式化 metrics。
    // 按 MediaId 存；DeepLink 直达的 id 不在表里就降级为仅作者/年份，不会串到上一个视频。
    val detailSources = remember { mutableStateMapOf<MediaId, MediaItem>() }
    // 再点一次当前导航项 = 回顶（电视与手机端都是肌肉记忆级的期待）
    var mineReselectTick by remember { mutableIntStateOf(0) }
    // 已经在这一页又按了一次导航项：页面不变，但焦点必须交回内容区，
    // 否则确认键只是在反复"重选导航项"，页内按钮永远按不动。
    var navReselectTick by remember { mutableIntStateOf(0) }
    /** 这一次换页是"返回"，焦点要还给原卡片，不要再补入口落点。 */
    var skipEntryOnce by remember { mutableStateOf(false) }
    /** 返回次数：每次返回都重新发起一轮"把焦点还给原卡片"的追问。 */
    var restoreTick by remember { mutableIntStateOf(0) }
    /** 换页时要把焦点从导航栏收回来，这里需要独立的 FocusManager。 */
    val focusManager = LocalFocusManager.current
    // 搜索 VM 提升到根、首页搜索入口与搜索页共用同一实例。
    // 不能在 Search 分支里各自 viewModel() 后再用 LaunchedEffect 重放"清查询"：
    // 从详情返回时 Search 会重新进入组合，effect 重放会把刚搜的结果误清空。
    val searchVm: SearchViewModel = viewModel(
        factory = viewModelFactory {
            initializer { SearchViewModel(hub = koinGet(), store = koinGet(), ai = koinGet()) }
        },
    )
    fun push(destination: Destination) {
        backStack.add(destination)
        Diag.log("nav", "push ${destination::class.simpleName} -> stack=${backStack.size}")
    }

    /**
     * 换页之后给新页面一个可见落点。
     *
     * 电视上的肌肉记忆是「进页面，先看见一块高亮」；进「我的」「我的库」「设置」这类
     * 以按钮为主的页面时，如果焦点空着，用户按确认键什么都不会发生——真机上表现为
     * 「这个按钮点不动 / 按了跳回首页」。
     * 延迟一拍等 `AnimatedContent` 把旧页面从树上摘掉，否则旧页面的入口节点会抢走这次落点。
     */
    LaunchedEffect(current) {
        if (skipEntryOnce) {
            skipEntryOnce = false
            return@LaunchedEffect
        }
        // 先快后稳：动画一开始就给一次落点（页面内容可能是本地缓存，立刻可见），
        // 动画结束再检查一次——页面切换时 Compose 会把入场前的焦点清掉，
        // 只发一次的话高亮会"闪一下又消失"，下一按确认键又石沉大海。
        // 导航栏是常驻的：从导航栏按确认键换页后，焦点还挂在那个导航项上，
        // 新页面的入口就永远认领不到焦点——按确认键等于把导航项又点了一次
        // （同页=回顶、别的页=再跳一次），用户看到的就是"菜单在乱跳、页内按钮点不动"。
        // 换页成功要先把焦点交出来，再让新页面接住。
        // 强制轮次：清焦点之后 Compose 往往把焦点回填给导航栏第一项，
        // 这时"已经有焦点"不能成为拒绝落点的理由，否则页内永远是空的。
        //
        // 节奏和放弃条件都在 FocusRecovery 里，不再是一串裸 delay + repeat：
        // 拿到落点立刻收手，1.83s 还没拿到就把选择权还给用户。
        val result = FocusRecovery.PageChange.recover(
            pause = { delay(it) },
            demand = {
                focusManager.clearFocus(force = true)
                FocusMemory.requestEntry(force = true)
            },
            hasContentFocus = { FocusMemory.hasContentFocus() },
            hasEntry = { FocusMemory.hasEntry() },
        )
        Diag.log("nav", "at ${current::class.simpleName} stack=${backStack.size} focus=${result.stop} asks=${result.asks}")
    }

    LaunchedEffect(restoreTick) {
        if (restoreTick == 0) return@LaunchedEffect
        FocusRecovery.Restore.recover(
            pause = { delay(it) },
            demand = { FocusMemory.requestRestore() },
            hasContentFocus = { !FocusMemory.restorePending },
        )
        // 原卡片不在了（看过过滤把它藏掉、换了源）：别让页面停在"没有高亮"，
        // 交回入口逻辑，由新页面的第一张卡接住。
        if (FocusMemory.restorePending) {
            FocusMemory.cancelRestore()
            FocusMemory.requestEntry()
        }
    }

    fun back() {
        if (backStack.size > 1) {
            // 返回时焦点由 FocusMemory 还给"刚才那张卡"，这里不要再发入口落点去抢它
            skipEntryOnce = true
            val popped = backStack.last()
            backStack.removeAt(backStack.lastIndex)
            // 从搜索结果进详情再返回：搜索墙是自持游标，FocusMemory 管不到，
            // 显式通知 SearchViewModel 按原下标恢复游标与焦点（保留滚动位置）。
            if (popped is Destination.Detail && backStack.lastOrNull() is Destination.Search) {
                searchVm.requestRestore()
            }
            // 返回后焦点要落回刚才那张卡：留在详情页那层已经销毁，不主动要回来，
            // 遥控器用户回到列表时没有任何高亮，按方向键会跳到别的行。
            //
            // 发一次信号不够：新页面刚组合的那一帧，卡片可能还没被懒列表摆出来，
            // requestFocus 会"成功但不给焦点"（真机：从分区列表进详情再退出来，
            // 焦点落在顶部页签上，得再按一次方向键才回到原卡片）。所以这里交给
            // FocusRecovery.Restore 在预算内追问几次，落到就停。
            FocusMemory.requestRestore()
            restoreTick += 1
        } else if (backStack.lastOrNull() !is Destination.Home) {
            // 一级页（搜索/我的/设置）是"清栈进页"的，栈里只剩它自己。
            // 以前这里什么都不做 → 页面左上那枚「返回」按下去没反应，用户以为按钮坏了。
            // 一级页的返回就是回首页，跟遥控器返回键一致。
            skipEntryOnce = false
            backStack.clear()
            backStack.add(Destination.Home)
            Diag.log("nav", "back to home from single-page stack")
        }
    }

    fun openDetail(item: MediaItem) {
        detailSources[item.id] = item
        push(Destination.Detail(item.id))
    }

    fun play(request: PlayerRequest) {
        push(Destination.Player(request))
    }

    /**
     * 播放页内换视频：替换栈顶 Player，不叠层。
     *
     * 两种「换」要区别对待：
     * - 同一部作品换分集（[onPlayNext]，mediaId 不变）：栈下的 Detail 仍是这部作品，保留。
     * - 相关推荐 / 上下键换的是**另一个视频**（[onSwitch]，mediaId 变了）：
     *   栈下若还压着旧视频 A 的 Detail，BACK 就会回到陈旧的 A 详情（真机反馈：A→B→C
     *   连播后在 C 返回，却落到最早的 A）。这里把 Player 下方最近的 Detail 同步成新视频，
     *   返回时就是当前这条的详情，再返回才回列表。从列表直接播放（下方没有 Detail）时不造层。
     */
    fun replacePlayer(next: Destination.Player, syncDetailId: MediaId? = null) {
        val top = backStack.lastIndex
        backStack[top] = next
        if (syncDetailId == null) return
        for (i in top - 1 downTo 0) {
            val below = backStack[i]
            if (below is Destination.Detail) {
                if (below.mediaId != syncDetailId) {
                    backStack[i] = Destination.Detail(syncDetailId)
                }
                break
            }
            // Player 与 Detail 之间不应再有别的全屏页；遇到另一个 Player 说明栈异常，停止。
            if (below is Destination.Player) break
        }
    }

    /**
     * 列表项 → 播放请求。连播与上下换视频共用这一份映射，
     * 免得两处各写一遍、字段慢慢漂移（以前「继续观看」和详情页就是这么分叉的）。
     */
    fun requestOf(item: MediaItem): PlayerRequest = PlayerRequest(
        mediaId = item.id,
        episodeId = item.episodeId,
        title = composeTitle(cleanMediaTitle(item.title), item.subtitle),
        mediaTitle = cleanMediaTitle(item.title),
        episodeTitle = item.subtitle?.takeIf { !isGenericEpisodeTitle(it) },
        coverUrl = item.backdropUrl ?: item.posterUrl,
        positionMs = ((item.durationMs ?: 0L) * (item.progress ?: 0f)).toLong(),
    )

    // 返回语义：有上级页面就退一级；已经在「搜索/我的/设置」这些一级页时回首页，
    // 而不是把应用直接退掉。手机上从结果页按返回被踢回桌面，是最容易被当成「应用崩了」的行为。
    val atHomeTab = current is Destination.Home
    BackHandler(enabled = backStack.size > 1 || !atHomeTab) {
        if (backStack.size > 1) {
            back()
        } else {
            backStack.clear()
            backStack.add(Destination.Home)
        }
    }

    if (current is Destination.Player) {
        FullBleedPage {
            PlayerScreen(
                request = current.request,
                onExit = { back() },
                onPlayNext = { next ->
                    // 同一作品换分集：只换 Player，栈下 Detail 保留（返回仍是这部作品详情）。
                    replacePlayer(Destination.Player(next))
                },
                onSwitch = { item ->
                    // 相关推荐 / 上下键换的是另一个视频：替换 Player，并把栈下 Detail 同步成它，
                    // 否则在 C 按返回会露出最早 A 的陈旧详情。
                    replacePlayer(Destination.Player(requestOf(item)), syncDetailId = item.id)
                },
            )
        }
        return
    }

    // 详情页也走全屏：侧边导航栏压在海报上会把"电影感"打碎。
    // 返回靠系统返回键/ActionBar 里的圆钮，栈里还有上一页时 BackHandler 已就位。
    if (current is Destination.Detail) {
        val mediaId = current.mediaId
        val vm: DetailViewModel = viewModel(
            key = "detail-$mediaId",
            factory = viewModelFactory {
                initializer {
                    DetailViewModel(hub = koinGet(), store = koinGet(), mediaId = mediaId)
                }
            },
        )
        FullBleedPage {
            DetailScreen(
                vm = vm,
                sourceItem = detailSources[mediaId],
                onOpenComments = { title -> push(Destination.Comments(mediaId, title)) },
                onOpenRelated = { item ->
                    detailSources[item.id] = item
                    backStack[backStack.lastIndex] = Destination.Detail(item.id)
                },
                onPlay = { episode ->
                    val detail = vm.state.value.detail
                    play(
                        PlayerRequest(
                            mediaId = mediaId,
                            episodeId = episode?.id,
                            // 单片视频的分集标题就是「正片」，拼到标题里只会变成「… · 正片」
                            title = composeTitle(detail?.title, episode?.title),
                            mediaTitle = detail?.title ?: composeTitle(detail?.title, episode?.title),
                            episodeTitle = episode?.title?.trim()?.takeIf { !isGenericEpisodeTitle(it) },
                            coverUrl = detail?.backdropUrl ?: detail?.posterUrl,
                            positionMs = vm.state.value.resumeMs,
                            episodes = detail?.episodes.orEmpty().map {
                                PlayerEpisode(id = it.id, title = it.title)
                            },
                        ),
                    )
                },
            )
        }
        return
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(WeftColors.Void)
            // 根上的兜底不依赖 Compose 焦点：
            //
            // 1) 页面里一个焦点都没有时，确认键直接交给「本页入口」（进「我的」= 打开我的库、
            //    进「设置」= 第一项）。FocusRequester 在真机上对这种"刚进页面的节点"
            //    会成功返回却不给焦点，所以这里不用 FocusRequester 而用 FocusMemory 的入口约定。
            // 2) 主操作页在拿住焦点之前，上下键先吃掉：否则几何推导会把人送到屏幕外面的空处，
            //    用户看到的是"第一下没反应"。吃掉之后同帧补发落点。
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter ->
                        !FocusMemory.hasFocus() && FocusMemory.invokeEntry()

                    Key.DirectionUp, Key.DirectionDown ->
                        if (!FocusMemory.hasFocus() && FocusMemory.hasPrimaryEntry) {
                            FocusMemory.requestEntry(force = true)
                            true
                        } else {
                            false
                        }

                    else -> false
                }
            },
    ) {
        // 页面切换：淡入 + 极轻的缩放，让「换页」有连贯感而不是硬切
        AnimatedContent(
            targetState = current,
            transitionSpec = {
                (fadeIn(tween(240)) + scaleIn(tween(240), initialScale = 0.985f)) togetherWith
                    (fadeOut(tween(140)) + scaleOut(tween(140), targetScale = 1.01f))
            },
            label = "destination",
        ) { dest ->
            val page: @Composable () -> Unit = {
                when (dest) {
                    Destination.Home -> {
                        val vm: HomeViewModel = viewModel(
                            factory = viewModelFactory {
                                initializer { HomeViewModel(hub = koinGet(), store = koinGet()) }
                            },
                        )
                        LaunchedEffect(Unit) { vm.ensureHome() }
                        HomeScreen(
                            vm = vm,
                            reselectTick = 0,
                            // 首页顶部的「搜索」是入口动作：跳到搜索页（和点导航栏同一个目标）
                            onSearch = {
                                // 从首页主动进搜索 = 一次新搜索：清空上轮结果与关键词、结果墙回顶。
                                // 从详情返回搜索不走这里，结果与滚动位置由共享 SearchViewModel 保留。
                                searchVm.openFreshSearch()
                                backStack.clear()
                                backStack.add(Destination.Search)
                            },
                            // 「我的」「设置」是入口动作，必须真的接上导航。
                            // 之前只传了 onSearch，另两个参数用的是默认空实现：
                            // 遥控器能把焦点移到那两枚图标上、按确认却什么都不发生——
                            // 用户看到的就是"右上角用户、设置点不动"。
                            onMine = { push(Destination.Mine) },
                            onSettings = { push(Destination.Settings) },
                            onOpen = { openDetail(it) },
                            onResume = { item -> play(requestOf(item)) },
                        )
                    }
    
                    Destination.Search -> {
                        SearchScreen(
                            vm = searchVm,
                            onOpen = { openDetail(it) },
                            onOpenPlan = { push(Destination.Plan) },
                        )
                    }
    
                    Destination.Plan -> {
                        val vm: PlanViewModel = viewModel(
                            factory = viewModelFactory {
                                initializer { PlanViewModel(hub = koinGet(), curator = koinGet()) }
                            },
                        )
                        PlanScreen(
                            vm = vm,
                            onOpen = { openDetail(it) },
                        )
                    }
    
                    Destination.Mine -> {
                        val vm: MineViewModel = viewModel(
                            factory = viewModelFactory {
                                initializer { MineViewModel(store = koinGet(), hub = koinGet()) }
                            },
                        )
                        MineScreen(
                            vm = vm,
                            scrollState = mineScrollState,
                            reselectTick = mineReselectTick,
                            onOpenAccount = { providerId -> push(Destination.Account(providerId)) },
                            onOpenLibrary = { push(Destination.Library) },
                            onOpen = { openDetail(it) },
                            onResume = { item -> play(requestOf(item)) },
                        )
                    }
    
                    Destination.Library -> {
                        val vm: LibraryViewModel = viewModel(
                            factory = viewModelFactory { initializer { LibraryViewModel(hub = koinGet()) } },
                        )
                        LibraryScreen(
                            vm = vm,
                            onOpen = { openDetail(it) },
                            onResume = { item -> play(requestOf(item)) },
                            onLogin = {
                                // 登录页挂在设置下：这里直接把整条链路压栈，返回时回到库
                                push(Destination.Account())
                            },
                        )
                    }
    
                    Destination.Sources -> {
                        val vm: SourcesViewModel = viewModel(
                            factory = viewModelFactory {
                                initializer { SourcesViewModel(hub = koinGet(), store = koinGet()) }
                            },
                        )
                        SourcesScreen(vm = vm)
                    }
    
                    Destination.Settings -> {
                        val vm: SettingsViewModel = viewModel(
                            factory = viewModelFactory {
                                initializer { SettingsViewModel(store = koinGet()) }
                            },
                        )
                        SettingsScreen(
                            vm = vm,
                            onOpenAi = { push(Destination.Ai) },
                            onOpenSources = { push(Destination.Sources) },
                        )
                    }
    
                    is Destination.Account -> {
                        val accountHub = koinGet<ProviderHub>()
                        // 优先打开指定源；旧入口 / 深链没带 id 时回退第一个支持登录的源；都没有则 null（页面给空态）。
                        val accountPair = accountHub.accounts()
                            .firstOrNull { (id, _) -> id == dest.providerId }
                            ?: accountHub.accounts().firstOrNull()
                        val account = accountPair?.second
                        val providerName = accountPair?.first?.let { id ->
                            accountHub.provider(id)?.displayName ?: id
                        } ?: "视频源"
                        val vm: AccountViewModel = viewModel(
                            factory = viewModelFactory {
                                initializer {
                                    AccountViewModel(
                                        store = koinGet(),
                                        account = account,
                                        providerName = providerName,
                                    )
                                }
                            },
                        )
                        AccountScreen(vm = vm)
                    }
    
                    Destination.Ai -> {
                        val vm: AiViewModel = viewModel(
                            factory = viewModelFactory {
                                initializer { AiViewModel(store = koinGet(), parser = koinGet()) }
                            },
                        )
                        AiScreen(vm = vm, onBack = { back() })
                    }
    
                    Destination.Diagnostics -> DiagnosticsScreen()
    
                    is Destination.Comments -> {
                        val mediaId = dest.mediaId
                        val vm: CommentsViewModel = viewModel(
                            key = "comments-$mediaId",
                            factory = viewModelFactory {
                                initializer { CommentsViewModel(hub = koinGet(), mediaId = mediaId) }
                            },
                        )
                        CommentsScreen(vm = vm, title = dest.title)
                    }
    
                    // 详情与播放是全屏页，在这之前就已经整块返回并交给 FullBleedPage，
                    // 永远不会走到这里——分支只为穷尽性存在，不在这里再写一份。
                    is Destination.Detail, is Destination.Player -> Unit
                }
            }
            // 全站不在屏幕上放返回钮：电视靠遥控器返回键、手机靠系统返回手势，
            // 返回栈（一级页回首页、二级页退栈、详情回列表）由上方 BackHandler 统一处理。
            page()
        }
    }
}

/**
 * 全屏页（详情、播放）的容器：整块盖住内容区。
 *
 * 存在的理由只有一个：这两页以前各自 return、各自裸渲染，背景和尺寸全靠页面自己保证；
 * 收成一处以后，"全屏页长什么样"只有一个答案。
 *
 * 注意这里不接任何按键：全屏页没有焦点时确认键归谁，统一由 `MainActivity.dispatchKeyEvent`
 * 那一道补（Compose 在没有任何控件聚焦时走不到页面的 onPreviewKeyEvent）。两处各写一份兜底，
 * 就会出现"同一个确认键被两层同时认领"的老问题。
 */
@Composable
private fun FullBleedPage(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(WeftColors.Void),
    ) {
        content()
    }
}

package dev.waylon.weft.tv.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import dev.waylon.weft.core.analytics.WeftAnalytics
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.model.composeTitle
import dev.waylon.weft.core.model.isGenericEpisodeTitle
import dev.waylon.weft.core.provider.ProviderHub
import dev.waylon.weft.core.store.WeftStore
import dev.waylon.weft.tv.di.PlayerEpisode
import dev.waylon.weft.tv.di.PlayerRequest
import dev.waylon.weft.tv.di.koinGet
import dev.waylon.weft.tv.nav.Destination
import dev.waylon.weft.tv.nav.PlayerRequestBus
import dev.waylon.weft.tv.nav.Routes
import dev.waylon.weft.tv.player.PlayerScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tv.FocusMemory
import dev.waylon.weft.ui.tv.FocusRecovery
import kotlinx.coroutines.delay
import dev.waylon.weft.tv.diag.Diag

@SuppressLint("RestrictedApi") // navigation-compose 2.10 的 currentBackStack 是公开 StateFlow；lint 对其 JVM getter 的受限注解判定为误报
@Composable
fun WeftRoot(
    initial: List<Destination> = listOf(Destination.Home),
    /** 变化即重建返回栈：外部直达（am start）在热启动下也能重新定位。 */
    reloadKey: Any? = Unit,
) {
    val context = LocalContext.current
    val navController = rememberNavController()

    // 统一屏幕浏览采集：整个 app 只挂这一个导航监听，各页面/各视频源都无需埋点。
    DisposableEffect(navController) {
        val listener = NavController.OnDestinationChangedListener { _, destination, arguments ->
            val route = destination.route ?: return@OnDestinationChangedListener
            // 路由参数可能是 String/Int 等，统一 toString；非 String 也不会触发强转异常。
            val args = arguments?.keySet()?.mapNotNull { key ->
                // Bundle.get(String) 在 API 33 废弃；这里只需把任意类型参数转成字符串做埋点，
                // 类型安全的 getSerializable(key, clazz) 在低版本不可用，跨版本取任意值没有替代 API。
                @Suppress("DEPRECATION")
                arguments.get(key)?.let { key to it.toString() }
            }?.toMap().orEmpty()
            WeftAnalytics.onScreen(route, args)
        }
        navController.addOnDestinationChangedListener(listener)
        onDispose { navController.removeOnDestinationChangedListener(listener) }
    }

    // 「我的」的滚动位置挂在根上：进详情/播放会把页面整棵移出组合，
    // 状态留在页面内部的话，返回后永远回到顶部，看到第 8 行再往回走等于重来一遍。
    // 首页的滚动位置改由 HomeViewModel 按分区持有（首页现在一个分区一片内容墙）。
    val mineScrollState = rememberScrollState()
    // 进入详情前的来源卡片：收藏要落结构化的播放量/日期/时长，而 MediaDetail 只有格式化 metrics。
    // 按 MediaId 存；DeepLink 直达的 id 不在表里就降级为仅作者/年份，不会串到上一个视频。
    val detailSources = remember { mutableStateMapOf<MediaId, MediaItem>() }
    // 播放页那一整包瞬态参数（标题/封面/进度/分集）走总线，路由只带 mediaId。
    val playerBus = remember { PlayerRequestBus() }

    // 搜索 VM 提升到根：从详情返回时 Search 不重建，结果与滚动位置保留。
    val searchVm: SearchViewModel = viewModel(
        factory = viewModelFactory {
            initializer { SearchViewModel(hub = koinGet(), store = koinGet(), ai = koinGet()) }
        },
    )

    /** 返回次数：每次返回都重新发起一轮"把焦点还给原卡片"的追问。 */
    var restoreTick by remember { mutableIntStateOf(0) }
    val focusManager = LocalFocusManager.current

    val currentEntry by navController.currentBackStackEntryAsState()
    val currentRoute = currentEntry?.destination?.route

    // 外部直达 / 热启动：先回根，再按深链栈依次压入，保证返回路径与手动进入完全一致。
    LaunchedEffect(reloadKey) {
        navController.popBackStack(Routes.HOME, inclusive = false)
        initial.filter { it !is Destination.Home }.forEach { dest ->
            if (dest is Destination.Player) playerBus.set(dest.request)
            navController.navigate(Routes.routeOf(dest))
        }
    }

    // 路由变化时的焦点策略：前进给新页一个入口落点；返回把焦点还给原卡片。
    // 阶段 A 仍复用 FocusMemory/FocusRecovery；焦点全面迁到 Compose 原生后这一层会删除。
    var lastStackSize by remember { mutableIntStateOf(1) }
    LaunchedEffect(currentRoute) {
        val route = currentRoute ?: return@LaunchedEffect
        val size = navController.currentBackStack.value.size
        val isPop = size < lastStackSize
        if (isPop) {
            // 返回：FocusMemory 让离开时那张真实焦点卡按 key/位置要回焦点（卡片已参与系统焦点）。
            FocusMemory.requestRestore()
            restoreTick += 1
        } else {
            val result = FocusRecovery.PageChange.recover(
                pause = { delay(it) },
                demand = {
                    focusManager.clearFocus(force = true)
                    FocusMemory.requestEntry(force = true)
                },
                hasContentFocus = { FocusMemory.hasContentFocus() },
                hasEntry = { FocusMemory.hasEntry() },
            )
            Diag.log("nav", "at $route stack=$size focus=${result.stop} asks=${result.asks}")
        }
        lastStackSize = size
    }

    LaunchedEffect(restoreTick) {
        if (restoreTick == 0) return@LaunchedEffect
        FocusRecovery.Restore.recover(
            pause = { delay(it) },
            demand = { FocusMemory.requestRestore() },
            hasContentFocus = { !FocusMemory.restorePending },
        )
        // 原卡片不在了（看过过滤把它藏掉、换了源），或异步 requestFocus 在真机上“假成功”、
        // 重试耗尽仍没落焦：别让页面停在“没有高亮”。这里必须连同 spot 一起清掉——只 cancelRestore
        // 会留下 lastKey/lastIndex，分区行下一次 DOWN 仍判定 canRestoreSpot=true 而重复消费按键、
        // 反复走注定失败的恢复（真机表现为 DOWN 没反应、要再按 BACK 重置焦点）。清掉后交回入口逻辑；
        // 深滚动时首卡尚未挂载、入口也会落空，随后分区行 DOWN 由几何导航落到视口内可见卡片。
        if (FocusMemory.restorePending) {
            FocusMemory.clearSpot()
            FocusMemory.requestEntry()
        }
    }

    fun openDetail(item: MediaItem) {
        detailSources[item.id] = item
        navController.navigate(Routes.detail(item.id))
    }

    fun play(request: PlayerRequest) {
        // 与 switchPlayer 同一事实源：列表 / 缓存 / 详情的快捷播放入口都以本地历史续播，
        // 不依赖卡片快照里的 progress——缓存卡完成态曾不带观看进度，点进去就从头播。
        val resumeMs = koinGet<WeftStore>()
            .history.value
            .firstOrNull { it.key == request.mediaId.toString() }
            ?.resumePosition()
            ?: request.positionMs
        playerBus.set(request.copy(positionMs = resumeMs))
        navController.navigate(Routes.player(request.mediaId))
    }

    /**
     * 播放页内换视频（相关推荐 / 上下键切到另一个视频 / 播完连播）。
     *
     * 用 popUpTo 把当前 Detail 及其上的 Player 作为一个子树原子替换成「新 Detail + 新 Player」，
     * 这样在 C 按返回回到的是 C 的详情，而不是最早的 A（A→B→C 连播返回错位的根因）。
     * 同一作品换分集走 [playNext]，只更新播放参数、不换栈。
     *
     * [queue]/[queueIndex] 是当前会话的连播序列，随请求带给新播放页：重建 VM 后 UP 仍能
     * 退回上一个、DOWN 继续前进，而不是被新视频自己的相关推荐重置成「只能前进」。
     */
    fun switchPlayer(
        item: MediaItem,
        queue: List<MediaItem> = emptyList(),
        queueIndex: Int = 0,
    ) {
        // 同一详情内的频道 / 分集换台（如直播播单的整份频道表）：只更新播放总线，
        // PlayerScreen 以 mediaId+episodeId 为 key 重建播放态，导航栈与详情页（分组、滚动、
        // 焦点）原样保留，BACK 直接回到频道列表。不能走下面的 popUpTo 替换，否则播单两栏
        // 详情会被最后播放的单频道详情顶替，返回时丢分组与位置。
        val currentRequest = playerBus.request.value
        if (currentRequest?.inPlaceEpisodes == true) {
            playerBus.update(
                currentRequest.copy(
                    episodeId = item.episodeId,
                    title = item.title,
                    episodeTitle = item.title.takeIf { !isGenericEpisodeTitle(it) },
                    positionMs = 0L,
                    queue = queue,
                    queueIndex = queueIndex,
                    startControlsVisible = false,
                    showKeyHint = false,
                ),
            )
            return
        }
        // 上下键换台发生在「控制条收起」的看片态：新播放页必须沿用收起态、不弹按键说明，
        // 否则控制条默认展开会让下一次上键从「切回上一个」变成「进入控制条」。
        //
        // 起播位置以本地历史为唯一事实源：队列里的 MediaItem 只带进入时的旧 progress，
        // 直接用会让「DOWN 切走、再 UP 切回」从头播。切走前 PlayerController 已强制把当前
        // 视频进度同步进内存历史；历史缺失（如首次进入的相关推荐）才回退卡片快照进度。
        val base = requestOf(item)
        val resumeMs = koinGet<WeftStore>()
            .history.value
            .firstOrNull { it.key == item.id.toString() }
            ?.resumePosition()
            ?: base.positionMs
        playerBus.set(
            base.copy(
                positionMs = resumeMs,
                queue = queue,
                queueIndex = queueIndex,
                startControlsVisible = false,
                showKeyHint = false,
            ),
        )
        navController.navigate(Routes.detail(item.id)) {
            popUpTo(Routes.DETAIL) { inclusive = true }
        }
        navController.navigate(Routes.player(item.id))
    }

    fun playNext(next: PlayerRequest) {
        playerBus.update(next)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(WeftColors.Void)
            // 根上的兜底不依赖 Compose 焦点：页面里一个焦点都没有时，确认键交给「本页入口」。
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter ->
                        !FocusMemory.hasFocus() && FocusMemory.invokeEntry()

                    Key.DirectionUp, Key.DirectionDown -> {
                        val consume = if (!FocusMemory.hasFocus() && FocusMemory.hasPrimaryEntry) {
                            FocusMemory.requestEntry(force = true)
                            true
                        } else {
                            false
                        }
                        consume
                    }

                    else -> false
                }
            },
    ) {
        NavHost(
            navController = navController,
            startDestination = Routes.HOME,
            modifier = Modifier.fillMaxSize(),
            enterTransition = { fadeIn(tween(240)) + scaleIn(tween(240), initialScale = 0.985f) },
            exitTransition = { fadeOut(tween(140)) + scaleOut(tween(140), targetScale = 1.01f) },
            popEnterTransition = { fadeIn(tween(240)) + scaleIn(tween(240), initialScale = 0.985f) },
            popExitTransition = { fadeOut(tween(140)) + scaleOut(tween(140), targetScale = 1.01f) },
        ) {
            composable(Routes.HOME) {
                val vm: HomeViewModel = viewModel(
                    factory = viewModelFactory {
                        initializer { HomeViewModel(hub = koinGet(), store = koinGet()) }
                    },
                )
                LaunchedEffect(Unit) { vm.ensureHome() }
                HomeScreen(
                    vm = vm,
                    reselectTick = 0,
                    onSearch = {
                        // 从首页主动进搜索 = 一次新搜索：清空上轮结果与关键词、结果墙回顶。
                        searchVm.openFreshSearch()
                        navController.navigate(Routes.SEARCH)
                    },
                    onMine = { navController.navigate(Routes.MINE) },
                    onSettings = { navController.navigate(Routes.SETTINGS) },
                    onOpen = { openDetail(it) },
                    onResume = { item -> play(requestOf(item)) },
                )
                // 首页返回栈（墙→分区→源→双击退出）在 HomeScreen 内部按真实焦点区域处理。
            }

            composable(Routes.SEARCH) {
                SearchScreen(
                    vm = searchVm,
                    onOpen = { openDetail(it) },
                    onOpenPlan = { navController.navigate(Routes.PLAN) },
                )
            }

            composable(Routes.PLAN) {
                val vm: PlanViewModel = viewModel(
                    factory = viewModelFactory {
                        initializer { PlanViewModel(hub = koinGet(), curator = koinGet()) }
                    },
                )
                PlanScreen(vm = vm, onOpen = { openDetail(it) })
            }

            composable(Routes.MINE) {
                val vm: MineViewModel = viewModel(
                    factory = viewModelFactory {
                        initializer { MineViewModel(store = koinGet(), hub = koinGet()) }
                    },
                )
                MineScreen(
                    vm = vm,
                    scrollState = mineScrollState,
                    reselectTick = 0,
                    onOpenAccount = { providerId -> navController.navigate(Routes.account(providerId)) },
                    onOpenLibrary = { navController.navigate(Routes.LIBRARY) },
                    onOpen = { openDetail(it) },
                    onResume = { item -> play(requestOf(item)) },
                )
            }

            composable(Routes.LIBRARY) {
                val vm: LibraryViewModel = viewModel(
                    factory = viewModelFactory { initializer { LibraryViewModel(hub = koinGet()) } },
                )
                LibraryScreen(
                    vm = vm,
                    onOpen = { openDetail(it) },
                    onResume = { item -> play(requestOf(item)) },
                    onLogin = { navController.navigate(Routes.account(null)) },
                )
            }

            composable(Routes.SOURCES) {
                val vm: SourcesViewModel = viewModel(
                    factory = viewModelFactory {
                        initializer { SourcesViewModel(hub = koinGet(), store = koinGet()) }
                    },
                )
                SourcesScreen(vm = vm)
            }

            composable(Routes.SETTINGS) {
                val vm: SettingsViewModel = viewModel(
                    factory = viewModelFactory {
                        initializer { SettingsViewModel(store = koinGet()) }
                    },
                )
                SettingsScreen(
                    vm = vm,
                    onOpenAi = { navController.navigate(Routes.AI) },
                    onOpenSources = { navController.navigate(Routes.SOURCES) },
                    onOpenAnalytics = { navController.navigate(Routes.ANALYTICS) },
                )
            }

            composable(Routes.ANALYTICS) {
                AnalyticsScreen()
            }

            composable(
                Routes.ACCOUNT,
                arguments = listOf(
                    navArgument("providerId") {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    },
                ),
            ) { entry ->
                val providerId = entry.arguments?.getString("providerId")
                val accountHub = koinGet<ProviderHub>()
                // 优先打开指定源；旧入口 / 深链没带 id 时回退第一个支持登录的源；都没有则 null（页面给空态）。
                val accountPair = accountHub.accounts()
                    .firstOrNull { (id, _) -> id == providerId }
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

            composable(Routes.AI) {
                val vm: AiViewModel = viewModel(
                    factory = viewModelFactory {
                        initializer { AiViewModel(store = koinGet(), parser = koinGet()) }
                    },
                )
                AiScreen(vm = vm, onBack = { navController.popBackStack() })
            }

            composable(Routes.DIAGNOSTICS) {
                DiagnosticsScreen()
            }

            composable(
                Routes.COMMENTS,
                arguments = listOf(
                    navArgument("mediaId") { type = NavType.StringType },
                    navArgument("title") { type = NavType.StringType },
                ),
            ) { entry ->
                val mediaId = Routes.parseMediaId(entry.arguments?.getString("mediaId"))
                val title = entry.arguments?.getString("title") ?: "评论"
                val vm: CommentsViewModel = viewModel(
                    key = "comments-$mediaId",
                    factory = viewModelFactory {
                        initializer { CommentsViewModel(hub = koinGet(), mediaId = mediaId) }
                    },
                )
                CommentsScreen(vm = vm, title = title)
            }

            composable(
                Routes.COLLECTION,
                arguments = listOf(
                    navArgument("providerId") { type = NavType.StringType },
                    navArgument("collectionId") { type = NavType.StringType },
                    navArgument("title") {
                        type = NavType.StringType
                        defaultValue = "合集"
                    },
                ),
            ) { entry ->
                val providerId = entry.arguments?.getString("providerId").orEmpty()
                val collectionId = entry.arguments?.getString("collectionId").orEmpty()
                val title = entry.arguments?.getString("title") ?: "合集"
                val vm: CollectionViewModel = viewModel(
                    key = "collection-$providerId-$collectionId",
                    factory = viewModelFactory {
                        initializer {
                            CollectionViewModel(
                                hub = koinGet(),
                                providerId = providerId,
                                collectionId = collectionId,
                                title = title,
                            )
                        }
                    },
                )
                CollectionScreen(
                    vm = vm,
                    title = title,
                    onBack = { navController.popBackStack() },
                    onOpen = { item ->
                        detailSources[item.id] = item
                        // 压栈进详情：从详情返回时回到合集并保留滚动位置（VM 与网格状态随返回栈保存）。
                        navController.navigate(Routes.detail(item.id))
                    },
                    // 合集页兜底：从某个合集顺手看该 UP 的全部合集 / 系列。合集 id 含 mid，可反解；
                    // 这里没有作者名，标题留空（作者页副标题不显示），不拿合集名冒充作者名。
                    // 能力位驱动：不支持作者合集的源不显示入口，避免点进去是空页。
                    onOpenAuthor = if (vm.authorCollectionSupported) {
                        vm.authorId?.let { authorId ->
                            { navController.navigate(Routes.authorCollections(providerId, authorId, "")) }
                        }
                    } else {
                        null
                    },
                )
            }

            composable(
                Routes.AUTHOR_COLLECTIONS,
                arguments = listOf(
                    navArgument("providerId") { type = NavType.StringType },
                    navArgument("authorId") { type = NavType.StringType },
                    navArgument("title") {
                        type = NavType.StringType
                        defaultValue = ""
                    },
                ),
            ) { entry ->
                val providerId = entry.arguments?.getString("providerId").orEmpty()
                val authorId = entry.arguments?.getString("authorId").orEmpty()
                val authorName = entry.arguments?.getString("title").orEmpty()
                val vm: AuthorCollectionsViewModel = viewModel(
                    key = "author-collections-$providerId-$authorId",
                    factory = viewModelFactory {
                        initializer {
                            AuthorCollectionsViewModel(
                                hub = koinGet(),
                                providerId = providerId,
                                authorId = authorId,
                                title = authorName,
                            )
                        }
                    },
                )
                AuthorCollectionsScreen(
                    vm = vm,
                    authorName = authorName,
                    onBack = { navController.popBackStack() },
                    onOpen = { item ->
                        detailSources[item.id] = item
                        // 合集 / 系列卡片 → 现有合集分集页；season 走 seasons_archives_list，
                        // series 走 x/series/archives，由 BiliProvider.collectionPage 按 id 前缀路由。
                        navController.navigate(
                            Routes.collection(item.id.providerId, item.id.value, item.title),
                        )
                    },
                )
            }

            composable(
                Routes.DETAIL,
                arguments = listOf(navArgument("mediaId") { type = NavType.StringType }),
            ) { entry ->
                val mediaId = Routes.parseMediaId(entry.arguments?.getString("mediaId"))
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
                        onLogin = { navController.navigate(Routes.account(null)) },
                        onOpenComments = { title ->
                            navController.navigate(Routes.comments(mediaId, title))
                        },
                        onOpenCollection = { info ->
                            navController.navigate(
                                Routes.collection(mediaId.providerId, info.id, info.title),
                            )
                        },
                        onOpenAuthorCollections = { authorId, authorName ->
                            navController.navigate(
                                Routes.authorCollections(mediaId.providerId, authorId, authorName),
                            )
                        },
                        onOpenRelated = { item ->
                            detailSources[item.id] = item
                            // 替换当前详情（不压层）：返回直接回列表，而不是叠一层旧详情。
                            navController.navigate(Routes.detail(item.id)) {
                                popUpTo(Routes.DETAIL) { inclusive = true }
                            }
                        },
                        onPlay = { episode ->
                            val detail = vm.state.value.detail
                            // 直播多频道：频道表是同一播单详情的 episodes，换台在播放页内完成、
                            // 不替换详情栈（见 PlayerRequest.inPlaceEpisodes）。
                            val inPlaceLive = detail?.isLive == true && detail.episodes.size > 1
                            val episodeTitle = episode?.title?.trim()
                            PlayerRequest(
                                mediaId = mediaId,
                                episodeId = episode?.id,
                                // 直播播放页顶栏直接显示频道名；点播仍用「作品 · 分集」组合标题。
                                title = if (inPlaceLive) {
                                    // inPlaceLive 成立时 detail 必非空（见上方判定）。
                                    episodeTitle?.takeIf { it.isNotBlank() } ?: detail.title
                                } else {
                                    composeTitle(detail?.title, episode?.title)
                                },
                                mediaTitle = detail?.title ?: composeTitle(detail?.title, episode?.title),
                                episodeTitle = episodeTitle?.takeIf { !isGenericEpisodeTitle(it) },
                                coverUrl = detail?.backdropUrl ?: detail?.posterUrl,
                                positionMs = vm.state.value.resumeMs,
                                episodes = detail?.episodes.orEmpty().map {
                                    PlayerEpisode(id = it.id, title = it.title)
                                },
                                inPlaceEpisodes = inPlaceLive,
                            ).let(::play)
                        },
                    )
                }
            }

            composable(
                Routes.PLAYER,
                arguments = listOf(navArgument("mediaId") { type = NavType.StringType }),
            ) {
                val request by playerBus.request.collectAsStateWithLifecycle()
                FullBleedPage {
                    request?.let { req ->
                        PlayerScreen(
                            request = req,
                            onExit = { navController.popBackStack() },
                            onPlayNext = { next -> playNext(next) },
                            onSwitch = { item, queue, index -> switchPlayer(item, queue, index) },
                            onLogin = { navController.navigate(Routes.account(null)) },
                        )
                    }
                }
            }
        }
    }
}

/**
 * 全屏页（详情、播放）的容器：整块盖住内容区。
 *
 * 这里不接按键：全屏页没有焦点时确认键归谁，由 `MainActivity.dispatchKeyEvent` 那一道补。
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

/**
 * 列表项 → 播放请求。连播与上下换视频共用这一份映射，
 * 免得两处各写一遍、字段慢慢漂移。无页面状态捕获，放文件级避免局部函数前向引用。
 */
private fun requestOf(item: MediaItem): PlayerRequest = PlayerRequest(
    mediaId = item.id,
    episodeId = item.episodeId,
    title = composeTitle(cleanMediaTitle(item.title), item.subtitle),
    mediaTitle = cleanMediaTitle(item.title),
    episodeTitle = item.subtitle?.takeIf { !isGenericEpisodeTitle(it) },
    coverUrl = item.backdropUrl ?: item.posterUrl,
    positionMs = ((item.durationMs ?: 0L) * (item.progress ?: 0f)).toLong(),
)

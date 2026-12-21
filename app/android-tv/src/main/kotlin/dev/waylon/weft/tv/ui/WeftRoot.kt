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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.model.composeTitle
import dev.waylon.weft.core.model.isGenericEpisodeTitle
import dev.waylon.weft.tv.di.PlayerEpisode
import dev.waylon.weft.tv.di.PlayerRequest
import dev.waylon.weft.provider.bilibili.BiliProvider
import dev.waylon.weft.tv.di.koinGet
import dev.waylon.weft.tv.nav.Destination
import dev.waylon.weft.tv.player.PlayerScreen
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tv.FocusMemory
import dev.waylon.weft.ui.tv.NavItem
import dev.waylon.weft.ui.tv.NavRail
import kotlinx.coroutines.delay

private val NAV_ITEMS = listOf(
    NavItem("home", "首页", Icons.Rounded.Home),
    NavItem("search", "搜索", Icons.Rounded.Search),
    NavItem("mine", "我的", Icons.Rounded.Favorite),
    NavItem("sources", "源管理", Icons.Rounded.Tune),
    NavItem("settings", "设置", Icons.Rounded.Settings),
)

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

    // 首页与「我的」的滚动位置挂在根上：进详情/播放会把这两个页面整棵移出组合，
    // 状态留在页面内部的话，返回后永远回到顶部，看到第 8 行再往回走等于重来一遍。
    val homeListState = rememberLazyListState()
    val mineScrollState = rememberScrollState()
    // 再点一次当前导航项 = 回顶（电视与手机端都是肌肉记忆级的期待）
    var homeReselectTick by remember { mutableIntStateOf(0) }
    var mineReselectTick by remember { mutableIntStateOf(0) }
    var searchReselectTick by remember { mutableIntStateOf(0) }
    /** 这一次换页是"返回"，焦点要还给原卡片，不要再补入口落点。 */
    var skipEntryOnce by remember { mutableStateOf(false) }

    fun push(destination: Destination) {
        backStack.add(destination)
        Log.i("WeftNav", "push ${destination::class.simpleName} -> stack=${backStack.size}")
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
        delay(90)
        FocusMemory.requestEntry()
        delay(380)
        if (!FocusMemory.hasFocus()) FocusMemory.requestEntry()
        Log.i("WeftNav", "at ${current::class.simpleName} stack=${backStack.size}")
    }

    fun back() {
        if (backStack.size > 1) {
            // 返回时焦点由 FocusMemory 还给"刚才那张卡"，这里不要再发入口落点去抢它
            skipEntryOnce = true
            backStack.removeAt(backStack.lastIndex)
            // 返回后焦点要落回刚才那张卡：留在详情页那层已经销毁，不主动要回来，
            // 遥控器用户回到列表时没有任何高亮，按方向键会跳到别的行。
            FocusMemory.requestRestore()
        }
    }

    fun openDetail(item: MediaItem) {
        push(Destination.Detail(item.id))
    }

    fun play(request: PlayerRequest) {
        push(Destination.Player(request))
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
        PlayerScreen(
            request = current.request,
            onExit = { back() },
            onPlayNext = { next ->
                // 连播是"换一集"而不是"再开一层"：直接替换栈顶，返回键仍然回到详情页
                backStack[backStack.lastIndex] = Destination.Player(next)
            },
            onSwitch = { item ->
                // 上下键换视频同理：替换栈顶，不叠层
                backStack[backStack.lastIndex] = Destination.Player(requestOf(item))
            },
        )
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
        DetailScreen(
            vm = vm,
            onBack = { back() },
            onOpenComments = { title -> push(Destination.Comments(mediaId, title)) },
            onOpenRelated = { item ->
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
        return
    }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(WeftColors.Void),
    ) {
        val selectedRailKey = when {
            current.dimsRail -> null
            current.railKey != null -> current.railKey
            else -> backStack.dropLast(1).lastOrNull()?.railKey
        }
        NavRail(
            items = NAV_ITEMS,
            selected = selectedRailKey,
            onSelect = { key ->
                val root = destinationOf(key)
                if (current != root) {
                    // 在二级页点导航 = 回该段首页（不是再压一层）
                    backStack.clear()
                    backStack.add(root)
                } else {
                    // 已经在这一段首页：再点一次回顶，而不是什么都不发生
                    when (key) {
                        "home" -> homeReselectTick += 1
                        "mine" -> mineReselectTick += 1
                        "search" -> searchReselectTick += 1
                    }
                }
            },
        )

        Box(Modifier.weight(1f)) {
            // 页面切换：淡入 + 极轻的缩放，让「换页」有连贯感而不是硬切
            AnimatedContent(
                targetState = current,
                transitionSpec = {
                    (fadeIn(tween(240)) + scaleIn(tween(240), initialScale = 0.985f)) togetherWith
                        (fadeOut(tween(140)) + scaleOut(tween(140), targetScale = 1.01f))
                },
                label = "destination",
            ) { dest ->
            when (dest) {
                Destination.Home -> {
                    val vm: HomeViewModel = viewModel(
                        factory = viewModelFactory {
                            initializer { HomeViewModel(hub = koinGet(), store = koinGet()) }
                        },
                    )
                    LaunchedEffect(Unit) { vm.refresh() }
                    HomeScreen(
                        vm = vm,
                        listState = homeListState,
                        reselectTick = homeReselectTick,
                        onOpen = { openDetail(it) },
                        onResume = { item ->
                            val position = ((item.durationMs ?: 0L) * (item.progress ?: 0f)).toLong()
                            play(
                                PlayerRequest(
                                    mediaId = item.id,
                                    episodeId = item.episodeId,
                                    title = composeTitle(cleanMediaTitle(item.title), item.subtitle),
                                    mediaTitle = cleanMediaTitle(item.title),
                                    episodeTitle = item.subtitle?.takeIf { !isGenericEpisodeTitle(it) },
                                    coverUrl = item.backdropUrl ?: item.posterUrl,
                                    positionMs = position,
                                ),
                            )
                        },
                    )
                }

                Destination.Search -> {
                    val vm: SearchViewModel = viewModel(
                        factory = viewModelFactory { initializer {
                            SearchViewModel(hub = koinGet(), store = koinGet(), ai = koinGet())
                        } },
                    )
                    SearchScreen(
                        vm = vm,
                        onOpen = { openDetail(it) },
                        reselectTick = searchReselectTick,
                    )
                }

                Destination.Mine -> {
                    val vm: MineViewModel = viewModel(
                        factory = viewModelFactory { initializer { MineViewModel(store = koinGet()) } },
                    )
                    MineScreen(
                        vm = vm,
                        scrollState = mineScrollState,
                        reselectTick = mineReselectTick,
                        onOpenLibrary = { push(Destination.Library) },
                        onOpen = { openDetail(it) },
                        onResume = { item ->
                            val position = ((item.durationMs ?: 0L) * (item.progress ?: 0f)).toLong()
                            play(
                                PlayerRequest(
                                    mediaId = item.id,
                                    episodeId = item.episodeId,
                                    title = composeTitle(cleanMediaTitle(item.title), item.subtitle),
                                    mediaTitle = cleanMediaTitle(item.title),
                                    episodeTitle = item.subtitle?.takeIf { !isGenericEpisodeTitle(it) },
                                    coverUrl = item.backdropUrl ?: item.posterUrl,
                                    positionMs = position,
                                ),
                            )
                        },
                    )
                }

                Destination.Library -> {
                    val vm: LibraryViewModel = viewModel(
                        factory = viewModelFactory { initializer { LibraryViewModel(hub = koinGet()) } },
                    )
                    LibraryScreen(
                        vm = vm,
                        onOpen = { openDetail(it) },
                        onResume = { item ->
                            // 带进度的卡片直接续播：历史/稍后再看点一下就接着上次的位置
                            val position = ((item.durationMs ?: 0L) * (item.progress ?: 0f)).toLong()
                            play(
                                PlayerRequest(
                                    mediaId = item.id,
                                    episodeId = item.episodeId,
                                    title = composeTitle(cleanMediaTitle(item.title), item.subtitle),
                                    mediaTitle = cleanMediaTitle(item.title),
                                    episodeTitle = item.subtitle?.takeIf { !isGenericEpisodeTitle(it) },
                                    coverUrl = item.backdropUrl ?: item.posterUrl,
                                    positionMs = position,
                                ),
                            )
                        },
                        onLogin = {
                            // 登录页挂在设置下：这里直接把整条链路压栈，返回时回到库
                            push(Destination.Account)
                        },
                        onBack = { back() },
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
                        factory = viewModelFactory { initializer { SettingsViewModel(store = koinGet()) } },
                    )
                    SettingsScreen(
                        vm = vm,
                        onOpenAccount = { push(Destination.Account) },
                        onOpenDiagnostics = { push(Destination.Diagnostics) },
                        onOpenAi = { push(Destination.Ai) },
                    )
                }

                Destination.Account -> {
                    val vm: AccountViewModel = viewModel(
                        factory = viewModelFactory {
                            initializer { AccountViewModel(store = koinGet(), bili = koinGet()) }
                        },
                    )
                    AccountScreen(vm = vm, onBack = { back() })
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
                    CommentsScreen(vm = vm, title = dest.title, onBack = { back() })
                }

                is Destination.Detail -> {
                    val mediaId = dest.mediaId
                    val vm: DetailViewModel = viewModel(
                        key = "detail-$mediaId",
                        factory = viewModelFactory {
                            initializer {
                                DetailViewModel(hub = koinGet(), store = koinGet(), mediaId = mediaId)
                            }
                        },
                    )
                    DetailScreen(
                        vm = vm,
                        onOpenComments = { title -> push(Destination.Comments(mediaId, title)) },
                        // 相关推荐是「往下看看」：直接替换栈顶，返回键仍然回到来源页，不会越点越深
                        onOpenRelated = { item ->
                            backStack[backStack.lastIndex] = Destination.Detail(item.id)
                        },
                        onPlay = { episode ->
                            val detail = vm.state.value.detail
                            play(
                                PlayerRequest(
                                    mediaId = mediaId,
                                    episodeId = episode?.id,
                                    title = composeTitle(detail?.title, episode?.title),
                                    mediaTitle = detail?.title ?: composeTitle(detail?.title, episode?.title),
                                    episodeTitle = episode?.title?.trim()?.takeIf { !isGenericEpisodeTitle(it) },
                                    coverUrl = detail?.backdropUrl ?: detail?.posterUrl,
                                    positionMs = vm.state.value.resumeMs,
                                    // 单集内容也带上（只 1 条即视为没有下一集），逻辑统一
                                    episodes = detail?.episodes.orEmpty().map {
                                        PlayerEpisode(id = it.id, title = it.title)
                                    },
                                ),
                            )
                        },
                    )
                }

                is Destination.Player -> Unit
            }
            }
        }
    }
}

private fun destinationOf(key: String): Destination = when (key) {
    "search" -> Destination.Search
    "mine" -> Destination.Mine
    "sources" -> Destination.Sources
    "settings" -> Destination.Settings
    else -> Destination.Home
}

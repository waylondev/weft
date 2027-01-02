// media3 的 UnstableApi 在 Kotlin 里要声明 androidx.annotation.OptIn（lint 只认这个），
// kotlin.OptIn 不被识别——这也是这个文件之前一直飘着 30 多个 lint error 的原因。
@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package dev.waylon.weft.tv.player

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.waylon.weft.core.model.StateAction
import dev.waylon.weft.tv.di.PlayerRequest
import dev.waylon.weft.tv.di.koinGet
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tv.BufferingIndicator
import dev.waylon.weft.ui.tv.ErrorPane
import dev.waylon.weft.ui.tv.InputMode
import dev.waylon.weft.ui.tv.LoadingPane
import dev.waylon.weft.ui.tv.LocalInputMode
import kotlinx.coroutines.delay

/**
 * 播放页。这个文件只做两件事：**排版**、**把外设接上**。
 *
 * 具体分在几个文件里，改某一类问题不用再通读一千行：
 * - [PlayerController]：页面状态与命令（遥控器、HUD、进度落盘、换集）——"按一下会发生什么"全在那儿
 * - [PlayerEngine]：ExoPlayer 装配与生命周期（media3 全在那儿）
 * - [PlayerKeyRouter]：遥控器按键判定（纯函数，有单测）
 * - [PlayerChrome] / [PlayerTopBar] / [PlayerPanels]：底栏、顶栏、右侧面板的样式
 * - [PlayerActions]：按钮表与面板条目
 * - [rememberPlayerGestures]：手机上的点、双击、横划、竖划、长按
 * - [PlayerOverlays] / [PlayerSurface]：HUD、结束落点、弹幕层、视频表面
 */
/**
 * 播放器重建键，必须包含「当前正在播哪一条流」。
 *
 * 只放 (index, attempt, loading) 时，直播换台的新 VM 若命中本地 M3U 缓存、resolve 极快，
 * loading 的 true→false 可能在首帧组合前就被合并，换台前后三元组完全相同，
 * [PlayerEngine] 的 `DisposableEffect(restartKey)` 不会重建 ExoPlayer——表现为标题/HUD
 * 已切到新频道，画面仍是上一台。把频道/分集 id 与实际流地址放进 key，任何换台、
 * 换候选、重试都必定释放旧播放器并按新地址起播。
 */
internal fun playerRestartKey(
    mediaId: String,
    episodeId: String?,
    index: Int,
    attempt: Int,
    loading: Boolean,
    candidateUrl: String?,
): List<Any?> = listOf(mediaId, episodeId, candidateUrl, index, attempt, loading)

@Composable
fun PlayerScreen(
    request: PlayerRequest,
    onExit: () -> Unit,
    onPlayNext: (PlayerRequest) -> Unit = {},
    /** 换一个视频（上一个/下一个/连播）：外层把 MediaItem 与会话队列组装成新的播放请求。 */
    onSwitch: (dev.waylon.weft.core.model.MediaItem, List<dev.waylon.weft.core.model.MediaItem>, Int) -> Unit =
        { _, _, _ -> },
    /** 需登录才能解析的错误：外层导航到 B 站扫码账号页。 */
    onLogin: () -> Unit = {},
) {
    val vm: PlayerViewModel = viewModel(
        key = "player-${request.mediaId}-${request.episodeId}",
        factory = viewModelFactory {
            initializer {
                PlayerViewModel(
                    hub = koinGet(),
                    store = koinGet(),
                    request = request,
                )
            }
        },
    )
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // 暂停回调在非组合上下文执行：先在组合作用域取最新输入模式，updatedState 保证引擎记住旧 lambda 也读最新值。
    val inputMode by rememberUpdatedState(LocalInputMode.current)

    // 页面状态与命令都住在 controller 里；这里只把「回哪去 / 切到哪」这类外层回调挂上，
    // 每次重组刷新，避免 controller 里留下上一次的返回栈闭包
    val page = remember(vm) { PlayerController(vm, request, context) }
    // 连播 / 上下换视频会换 vm、重建 controller，但下方 DisposableEffect(Unit) 不会重跑、
    // TvKeyBus 注册的 handler 会一直捕获第一个 page。用 updatedState 让总线永远转发给当前
    // controller，否则换视频后遥控器上下 / 快进仍作用在已废弃的旧控制器上。
    val latestPage by rememberUpdatedState(page)
    SideEffect {
        page.onExit = onExit
        page.onSwitch = onSwitch
        page.onPlayNext = onPlayNext
    }

    DisposableEffect(Unit) {
        onDispose { context.findActivityOrNull()?.restoreSystemBrightness() }
    }

    // 换集/重试时重新回到"还没画面"的状态
    LaunchedEffect(state.index, state.attempt) { page.hasFrame = false }

    // 直播等不可变速内容解析完成后，把记忆倍速拉回 1x（槽位隐藏 + 命令层拦截之外的响应式兜底）。
    LaunchedEffect(state.seekable) {
        if (!state.seekable) page.enforceNormalRate()
    }

    PlayerEngine(
        candidate = state.candidate,
        loading = state.loading,
        subtitles = state.subtitles,
        startPositionMs = state.startPositionMs,
        isLive = state.isLive,
        title = request.title,
        restartKey = playerRestartKey(
            mediaId = request.mediaId.value,
            episodeId = request.episodeId,
            index = state.index,
            attempt = state.attempt,
            loading = state.loading,
            candidateUrl = state.candidate?.url,
        ),
        endedState = { page.ended },
        onPlayer = { exo -> page.attachPlayer(exo) },
        onTick = page::onTick,
        onPlaybackState = page::onPlaybackState,
        onPausedWhileReady = {
            page.controlsVisible = true
            // 媒体键/耳机等非 OK 键暂停也统一收口到按钮行：遥控器模式下暂停即可用左右选控件；
            // 触摸暂停不强制焦点描边（拇指操作直接点按钮，避免一块假高亮）。
            if (inputMode == InputMode.Key) {
                page.onBar = true
                page.controlIndex = 0
            }
        },
        onFirstFrame = { page.hasFrame = true },
        onError = vm::onFailure,
        onEnded = page::onEnded,
    )

    // 离开播放页时把进度再落一次：onTick 每 10 秒才写，退出前那几秒不能丢。
    // key 用 vm：连播换视频时旧 vm 被替换，先把旧视频进度存盘，再为新视频建 effect。
    DisposableEffect(vm) {
        onDispose { vm.saveProgress(page.positionForSave(), page.durationForSave()) }
    }

    // 按 Home / 切到后台（ON_STOP）立即落盘，避免进程随后被回收丢掉最后几秒；
    // 同时让看门狗在后台不累计卡顿时间。
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) page.onBackground()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // 遥控器统一入口：所有按键先过这里，不依赖任何 Compose 焦点节点。
    // handler 只注册一次，但内部走 latestPage，保证连播换 vm 后按键不发给旧 controller。
    DisposableEffect(Unit) {
        val handler: (Int, Int) -> Boolean = handler@{ keyCode, action ->
            latestPage.handleKey(keyCode, action)
        }
        TvKeyBus.push(handler)
        onDispose {
            TvKeyBus.remove(handler)
            TvKeyBus.focusPassthrough = false
        }
    }

    // 全屏播放错误页（下架 / 网络失败）：方向键与确认键交还 Compose 焦点树，
    // 让「重试 / 返回」像普通按钮一样选焦、确认；总线不拦截，也不穿透到下层首页。
    LaunchedEffect(state.error) {
        TvKeyBus.focusPassthrough = state.error != null
    }

    // 只在「正在播放 + 没有面板 + 5 秒无操作」时自动收起控制条；判定在 ControlsAutoHide 里（可测）
    // lastInteraction 也进 key：每按一次遥控器就重新起算，否则"控制条亮着、正在按左右键"时
    // 计时不会重置，到点照样收——手还在动，条自己消失，用户只能说"按钮不跟手"。
    LaunchedEffect(page.controlsVisible, page.playWhenReady, page.panel, page.lastInteraction) {
        if (!page.controlsVisible || page.panel != null || !page.playWhenReady) return@LaunchedEffect
        delay(ControlsAutoHide.IDLE_MS)
        if (
            ControlsAutoHide.shouldHide(
                nowMs = System.currentTimeMillis(),
                lastInteractionMs = page.lastInteraction,
                controlsVisible = page.controlsVisible,
                panelOpen = page.panel != null,
                playing = page.playWhenReady,
            )
        ) {
            page.controlsVisible = false
            page.onBar = false
        }
    }

    LaunchedEffect(state.title, request.title) {
        val next = state.title.ifBlank { request.title }
        if (next.isNotBlank()) page.shownTitle = next
    }

    // 快进/音量提示 1.4s 后一律收掉。以前只在播放中才收：暂停着拖一次进度，
    // 那枚「+11 秒」会一直钉在画面中央，真机上看起来像卡死了。
    LaunchedEffect(page.hudKey) {
        if (page.hudText != null) {
            delay(1400)
            page.hudText = null
        }
    }

    // 进播放页先给一次按键说明：电视上没有任何教程，按键就是唯一入口。
    // 换台重建（showKeyHint=false）时不弹，否则会盖掉 switchVideo 刚打出的「上一个/下一个」标题。
    LaunchedEffect(Unit) {
        if (request.showKeyHint) {
            page.showHud("← → 快退 / 快进 · 确认 暂停 / 选按钮", "按钮行 ↑↓ 移动焦点 · 控制条收起后 ↑↓ 换视频")
        }
    }

    // 面板一打开就把选中项对齐到当前值（倍速 1.5x、字幕「开」），否则光标总停在第一项
    LaunchedEffect(page.panel) {
        if (page.panel != null) {
            val picked = page.panelEntries(state).indexOfFirst { it.selected }
            page.panelIndex = if (picked >= 0) picked else 0
        }
    }

    val actions = page.actions(state)
    // 面板没开就不构建条目：它要遍历清晰度轨道，每 500ms 的播放节拍都白算一次
    val panelEntries = if (page.panel != null) page.panelEntries(state) else emptyList()

    // 返回键：面板开着 → 关面板；否则 → 直接退出播放。
    // 以前"控制条可见"时只是把控制条收起来，用户按了返回画面还在放，观感就是"返回键没反应"。
    BackHandler {
        if (page.panel != null) page.closePanel() else page.saveAndExit()
    }

    val gestureModifier = rememberPlayerGestures(
        GestureHost(
            player = { page.player },
            positionMs = { page.positionMs },
            durationMs = { page.durationMs },
            speed = { page.speed },
            seekable = { state.seekable },
            controlsVisible = { page.controlsVisible },
            onControlsVisible = { page.controlsVisible = it },
            onInteraction = { page.touch() },
            onSeekBy = { page.seekBy(it) },
            onSeekTo = { page.seekTo(it) },
            onTogglePlay = {
                page.togglePlay()
                // 触摸点画面暂停不进入遥控器按钮选择态：底栏不应出现强制焦点描边。
                page.onBar = false
            },
            onExit = { page.saveAndExit() },
            onHud = { headline, detail, delta -> page.showHud(headline, detail, delta) },
            onHudClear = { page.hudText = null },
        ),
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        PlayerSurface(
            player = page.player,
            aspectIndex = page.aspectIndex,
            videoAspect = if (page.renderedHeight > 0) {
                page.renderedWidth.toFloat() / page.renderedHeight
            } else {
                0f
            },
            modifier = Modifier.fillMaxSize(),
        )

        // 手势层：单击唤控制条、双击快进/暂停、横划拖进度、竖划调亮度音量、长按 2 倍速。
        // 必须单独铺一层空 Box（而不是给视频表面加手势）：画面是真实 View，事件先到它那一层。
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(gestureModifier),
        )

        val customSubtitle = state.subtitleDocuments.getOrNull(page.customSubtitleIndex)
        if (customSubtitle != null && state.error == null) {
            SubtitleLayer(
                document = customSubtitle,
                positionProvider = { page.player?.currentPosition ?: 0L },
            )
        }

        if (state.danmakuEnabled && state.danmaku.isNotEmpty() && state.error == null) {
            DanmakuOverlay(
                comments = state.danmaku,
                positionProvider = { page.player?.currentPosition ?: 0L },
                fontScale = state.danmakuFontScale,
                opacity = state.danmakuOpacity,
                areaRatio = state.danmakuAreaRatio,
                videoWidth = page.renderedWidth,
                videoHeight = page.renderedHeight,
                fit = page.aspectIndex == 0,
            )
        }

        if (state.loading) LoadingPane(label = "正在解析播放地址…")

        // 首帧之前：居中转圈（这时候确实什么都没有）。首帧之后：缩成左下一枚小胶囊，
        // 只在真的等数据时出现，既不挡画面也不制造"卡死"错觉。
        if (page.buffering && !state.loading && state.error == null && page.hudText == null) {
            if (!page.hasFrame) {
                LoadingPane(label = BufferingHint.firstFrameLabel(page.firstFrameWaitMs))
            } else {
                BufferingIndicator(
                    Modifier
                        .align(Alignment.BottomStart)
                        // 108dp 时正好压在进度条左侧的时间码上；210dp 落在底栏之上、画面之内
                        .padding(start = 48.dp, bottom = 210.dp),
                )
            }
        }

        if (page.ended && state.error == null) {
            EndedOverlay(
                isLive = state.isLive,
                onReplay = {
                    page.ended = false
                    if (state.isLive) {
                        // 直播地址是一次性的，必须重新 resolve，不能复用旧 url
                        vm.load()
                    } else {
                        page.seekTo(0)
                        page.player?.play()
                    }
                },
                onExit = { page.saveAndExit() },
            )
        }

        state.failure?.let { failure ->
            Box(
                Modifier
                    .fillMaxSize()
                    .background(WeftColors.Void)
                    // 错误层盖过 HUD / 面板等所有播放叠加层，避免残留控件浮在错误文案上。
                    .zIndex(10f),
            ) {
                ErrorPane(
                    message = failure.message,
                    kind = failure.kind,
                    onRetry = if (failure.retryable) vm::load else null,
                    modifier = Modifier.fillMaxSize(),
                    fullscreen = true,
                    // 错误层盖住播放 HUD，始终保留可见返回出口。
                    ensureBack = true,
                    actions = failure.actions,
                    onAction = { action ->
                        when (action.key) {
                            StateAction.LOGIN -> onLogin()
                            StateAction.RETRY -> vm.load()
                            StateAction.BACK -> onExit()
                        }
                    },
                )
            }
        }

        // 顶部信息条与底部控制条各自锚定上下边缘：以前是 Column + Spacer(weight)，
        // 内容一旦超出视口底栏就被整体推出屏幕；现在两者互不影响。
        AnimatedVisibility(
            visible = page.controlsVisible && state.error == null,
            modifier = Modifier.align(Alignment.TopStart),
            enter = fadeIn() + slideInVertically { -it / 4 },
            exit = fadeOut() + slideOutVertically { -it / 4 },
        ) {
            TopBar(
                title = page.shownTitle,
                qualityLabel = page.qualityText(state),
                isLive = state.isLive,
            )
        }

        // 控制条收着的时候，底边这条细线是唯一的"放到哪了"的反馈。
        AnimatedVisibility(
            visible = !page.controlsVisible && state.error == null && !state.isLive,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                SeekHairline(
                    positionMs = page.positionMs,
                    durationMs = page.durationMs,
                    bufferedMs = page.bufferedMs,
                    accent = WeftColors.Accent,
                )
            }
        }

        AnimatedVisibility(
            visible = page.controlsVisible && state.error == null,
            modifier = Modifier.align(Alignment.BottomStart),
            enter = fadeIn() + slideInVertically { it / 4 },
            exit = fadeOut() + slideOutVertically { it / 4 },
        ) {
            BottomBar(
                actions = actions,
                // 没进选择态时不高亮任何按钮：高亮本身就是"左右键归这里"的承诺，
                // 亮着却按不动画面，用户会以为遥控器坏了。
                selectedIndex = if (page.onBar) page.controlIndex else -1,
                selectedHotIndex = if (page.onHotRow) page.hotIndex else -1,
                positionMs = page.positionMs,
                durationMs = page.durationMs,
                bufferedMs = page.bufferedMs,
                live = state.isLive,
                hotMoments = state.hotMoments,
                onJumpTo = { target ->
                    val count = state.hotMoments.firstOrNull { it.startMs == target }?.count
                    page.jumpHot(target, count)
                    page.touch()
                },
                onSeek = { target ->
                    page.seekTo(target)
                    page.touch()
                },
            )
        }

        // 播放页不放常驻返回胶囊：遥控器/系统的返回键就是退出，触屏用户点画面唤控制条、
        // 底栏最后一格也是「退出」。左上角那枚圆钮在手机上会和状态栏、弹幕挤在一起。
        PlayerHud(
            headline = page.hudHeadline,
            detail = page.hudLastText,
            delta = page.hudDelta,
            visible = page.hudText != null && state.error == null,
            modifier = Modifier
                .align(Alignment.Center)
                .offset(y = (-28).dp),
        )

        page.panel?.let { current ->
            PanelOverlay(
                panel = current,
                entries = panelEntries,
                selectedIndex = page.panelIndex,
                touch = LocalInputMode.current == InputMode.Touch,
                onDismiss = { page.closePanel() },
            )
        }
    }
}

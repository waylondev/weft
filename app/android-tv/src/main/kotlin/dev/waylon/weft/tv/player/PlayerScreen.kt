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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import dev.waylon.weft.core.playback.PlayerMath
import dev.waylon.weft.tv.di.PlayerRequest
import dev.waylon.weft.tv.di.koinGet
import dev.waylon.weft.ui.tv.ErrorPane
import dev.waylon.weft.ui.tv.InputMode
import dev.waylon.weft.ui.tv.LoadingPane
import dev.waylon.weft.ui.tv.LocalInputMode
import kotlinx.coroutines.delay

/**
 * 播放页。这个文件只做三件事：**持有 UI 状态、把状态翻译成控件、把按键/触摸翻译成命令**。
 *
 * 具体实现分在几个文件里，改某一类问题不用再通读一千行：
 * - [PlayerEngine]：ExoPlayer 装配与生命周期（media3 全在那儿）
 * - [PlayerKeyRouter]：遥控器按键判定（纯函数，有单测）
 * - [PlayerChrome]：顶栏 / 底栏 / 进度条 / 面板的样式
 * - [PlayerActions]：按钮表与面板条目
 * - [rememberPlayerGestures]：手机上的点、双击、横划、竖划、长按
 * - [PlayerOverlays] / [PlayerSurface]：HUD、结束落点、弹幕层、视频表面
 */
@Composable
fun PlayerScreen(
    request: PlayerRequest,
    onExit: () -> Unit,
    onPlayNext: (PlayerRequest) -> Unit = {},
    /** 换一个视频（上一个/下一个）：由外层把 MediaItem 组装成新的播放请求。 */
    onSwitch: (dev.waylon.weft.core.model.MediaItem) -> Unit = {},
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

    // ——— 播放器与进度 ———
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    var positionMs by remember { mutableLongStateOf(state.startPositionMs) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var bufferedMs by remember { mutableLongStateOf(0L) }
    var playWhenReady by remember { mutableStateOf(true) }
    var buffering by remember { mutableStateOf(false) }
    var renderedHeight by remember { mutableIntStateOf(0) }
    var renderedWidth by remember { mutableIntStateOf(0) }

    // ——— 控制层 ———
    var controlsVisible by remember { mutableStateOf(true) }
    var lastInteraction by remember { mutableLongStateOf(0L) }
    var panel by remember { mutableStateOf<Panel?>(null) }
    var controlIndex by remember { mutableIntStateOf(0) }
    var panelIndex by remember { mutableIntStateOf(0) }
    var speed by remember { mutableStateOf(1f) }
    var aspectIndex by remember { mutableIntStateOf(0) }
    // 进度条上方那行「高能」：遥控器上键爬上去之后，左右选、确认跳。
    var hotIndex by remember { mutableIntStateOf(0) }
    var onHotRow by remember { mutableStateOf(false) }

    // ——— 字幕 ———
    var subtitleEnabled by remember { mutableStateOf(true) }
    // -1 = 自绘字幕关闭；>=0 = 选中第几份 SubtitleDocument
    var customSubtitleIndex by remember { mutableIntStateOf(-1) }
    // 锁定的内置字幕轨语言。多语言轨的片子必须记住选了哪条，否则面板里会同时好几个勾
    var embeddedSubtitleLanguage by remember { mutableStateOf<String?>(null) }

    // ——— HUD ———
    // 快进/快退时中央浮出的进度提示，1.4s 后自动消失
    var hudText by remember { mutableStateOf<String?>(null) }
    // 提示左侧那行大字：快进时是「+15 秒」，调亮度/音量时是百分比——
    // 早先固定写死成「±N 秒」，竖划调音量就会冒出「+0 秒 / 68%」这种自相矛盾的提示。
    var hudHeadline by remember { mutableStateOf("") }
    var hudLastText by remember { mutableStateOf("--:--") }
    var hudDelta by remember { mutableIntStateOf(0) }
    var hudKey by remember { mutableIntStateOf(0) }

    // 播完且没有下一集时给一个明确的落点，而不是黑屏停在那儿
    var ended by remember { mutableStateOf(false) }
    // 已经出过画面：之后偶尔的缓冲不该再弹居中的大转圈，否则"明明在放却在转圈"
    // 注意不能用 videoFormat.height 判断——轨道一就绪就有高度，但解码器可能还没吐出第一帧，
    // 那段时间屏幕是全黑的，必须继续显示居中进度，而不是角落里一枚小胶囊。
    var hasFrame by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose { context.findActivityOrNull()?.restoreSystemBrightness() }
    }

    /** 统一的 HUD 出口：改文案 + 自增 key（key 变了才重新计时消失）。 */
    fun showHud(headline: String, detail: String, delta: Int = 0) {
        hudHeadline = headline
        hudLastText = detail
        hudDelta = delta
        hudText = detail
        hudKey++
    }

    fun touch() {
        lastInteraction = System.currentTimeMillis()
    }

    fun togglePlay() {
        if (playWhenReady) player?.pause() else player?.play()
        controlsVisible = true
        touch()
    }

    fun openPanel(target: Panel) {
        panel = target
        panelIndex = 0
        controlsVisible = true
        touch()
    }

    /**
     * 换视频：队列里取上/下一个，切完把结果打到 HUD 上。
     * 用户按了上下键必须立刻见到反馈（片名 + 正在解析），否则会以为按键没生效又连按好几下。
     */
    fun switchVideo(delta: Int) {
        val target = vm.switchTarget(delta)
        if (target == null) {
            showHud(
                headline = if (delta > 0) "队列已经到底了" else "已经是第一个",
                detail = "换一个方向试试",
            )
            return
        }
        // HUD 是「大字 + 右侧小字」两段：切换的标题放左边，方向放右边，
        // 少写右侧小字就会留下上一帧的 "--:--"，看着像数据没加载。
        showHud(headline = target.title, detail = if (delta > 0) "下一个" else "上一个")
        onSwitch(target)
    }

    fun saveAndExit() {
        vm.saveProgress(positionMs, durationMs)
        // 手势调过亮度的话，离开播放页要交还给系统，否则整个 App 会带着手调的亮度
        context.findActivityOrNull()?.restoreSystemBrightness()
        onExit()
    }

    fun seekTo(target: Long) {
        player?.seekTo(target)
        positionMs = target
    }

    fun seekBy(deltaMs: Long) {
        seekTo(PlayerMath.seekTarget(positionMs, deltaMs, durationMs))
        val seconds = (deltaMs / 1000).toInt()
        showHud(
            headline = "${if (seconds >= 0) "+" else ""}$seconds 秒",
            detail = "${formatTime(positionMs)}  /  ${if (durationMs > 0) formatTime(durationMs) else "--:--"}",
            delta = seconds,
        )
        // 快进/快退只打 HUD，不亮控制条。
        // 亮起来的话，第一次左右键是快进、第二次左右键就变成了"在按钮间移动"，
        // 同一个键在连按时换含义，遥控器上根本预判不到下一步会怎样。
        touch()
    }

    /**
     * @param language 关掉字幕时忽略；开启时非空则让播放器优先选这个语言的文本轨。
     *   Media3 里没有"直接指定第 N 条文本轨"的公开入口，语言偏好是唯一稳的做法
     *   （同语言多轨会取第一条，可以接受）。
     */
    fun toggleSubtitle(enabled: Boolean, language: String? = null) {
        subtitleEnabled = enabled
        if (!enabled) embeddedSubtitleLanguage = null
        player?.let { exo ->
            var params = exo.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !enabled)
            if (enabled && !language.isNullOrBlank()) {
                params = params.setPreferredTextLanguage(language)
                embeddedSubtitleLanguage = language
            }
            exo.trackSelectionParameters = params.build()
        }
    }

    // 控制条上的文字：清晰度优先用解码器的真实轨道高度，没有才退回 resolve 的标签
    val qualityText = if (renderedHeight > 0) "${renderedHeight}p" else state.qualityLabel
    val speedText = formatSpeed(speed)
    val aspectText = ASPECT_LABELS[aspectIndex]

    // 哪些按钮该出现、按什么顺序、写什么字，全在 PlayerOsd 里（纯函数，有测试）
    val osdFlags = OsdFlags(
        playing = playWhenReady,
        hasSubtitles = state.subtitles.isNotEmpty() || state.subtitleDocuments.isNotEmpty(),
        subtitleOn = customSubtitleIndex >= 0 || (subtitleEnabled && state.subtitles.isNotEmpty()),
        hasDanmaku = state.danmaku.isNotEmpty(),
        danmakuEnabled = state.danmakuEnabled,
    )

    val actions = osdActions(
        flags = osdFlags,
        playing = playWhenReady,
        qualityText = qualityText,
        speedText = speedText,
        aspectText = aspectText,
    ) { slot ->
        when (slot) {
            OsdSlot.PlayPause -> togglePlay()
            OsdSlot.Quality -> openPanel(Panel.Quality)
            OsdSlot.Speed -> openPanel(Panel.Speed)
            OsdSlot.DanmakuToggle -> vm.setDanmakuEnabled(!state.danmakuEnabled)
            OsdSlot.More -> openPanel(Panel.More)
            OsdSlot.Exit -> saveAndExit()
        }
    }

    val panelEntries = buildPanelEntries(
        panel = panel ?: Panel.More,
        player = player,
        state = state,
        speed = speed,
        aspectIndex = aspectIndex,
        subtitleEnabled = subtitleEnabled,
        customSubtitleIndex = customSubtitleIndex,
        embeddedSubtitleLanguage = embeddedSubtitleLanguage,
        flags = osdFlags,
        onCandidate = vm::selectCandidate,
        onSpeed = { value ->
            speed = value
            player?.setPlaybackSpeed(value)
        },
        onSubtitleOff = {
            toggleSubtitle(false)
            customSubtitleIndex = -1
        },
        onSubtitleCustom = { index ->
            customSubtitleIndex = index
            // 自绘字幕和播放器内嵌字幕不能同时开，否则一段话会画两遍
            toggleSubtitle(false)
        },
        onSubtitleEmbedded = { language ->
            customSubtitleIndex = -1
            toggleSubtitle(true, language)
        },
        onDanmakuFont = vm::setDanmakuFontScale,
        onDanmakuOpacity = vm::setDanmakuOpacity,
        onDanmakuArea = vm::setDanmakuAreaRatio,
        onAspect = { aspectIndex = it },
        onOpenPanel = { panel = it },
        onClosePanel = { panel = null },
    ).takeIf { panel != null }.orEmpty()

    val actionsRef = rememberUpdatedState(actions)
    val panelEntriesRef = rememberUpdatedState(panelEntries)

    var tickCount by remember { mutableIntStateOf(0) }

    // 换集/重试时重新回到"还没画面"的状态
    LaunchedEffect(state.index, state.attempt) { hasFrame = false }

    PlayerEngine(
        candidate = state.candidate,
        loading = state.loading,
        subtitles = state.subtitles,
        startPositionMs = state.startPositionMs,
        isLive = state.isLive,
        title = request.title,
        restartKey = Triple(state.index, state.attempt, state.loading),
        endedState = { ended },
        onPlayer = { exo -> player = exo },
        onTick = { exo ->
            positionMs = exo.currentPosition.coerceAtLeast(0)
            bufferedMs = exo.bufferedPosition
            if (exo.duration > 0) durationMs = exo.duration
            playWhenReady = exo.playWhenReady
            // videoFormat 在部分软解路径上一直是 null，videoSize 才是"真实出画尺寸"，
            // 弹幕要限制在画面内就得靠它
            val size = exo.videoSize
            if (size.width > 0 && size.height > 0) {
                renderedWidth = size.width
                renderedHeight = size.height
            }
            buffering = exo.playbackState == Player.STATE_BUFFERING
            vm.updatePosition(positionMs)
            tickCount++
            // 每 10 秒（20 个节拍）落一次盘，避免频繁写文件
            if (tickCount % 20 == 0) vm.saveProgress(positionMs, durationMs)
        },
        onPlaybackState = { playbackState -> buffering = playbackState == Player.STATE_BUFFERING },
        onPausedWhileReady = { controlsVisible = true },
        onFirstFrame = { hasFrame = true },
        onError = vm::onFailure,
        onEnded = {
            vm.markFinished(durationMs)
            val next = vm.nextRequest()
            if (next != null) {
                onPlayNext(next)
            } else {
                // 单集视频：接上相关推荐，做到"看完这条继续看下一条"，
                // 而不是黑屏停住让用户自己按键。设置里关掉连播就直接给结果页。
                val follow = vm.autoplayTarget()
                if (follow != null) {
                    showHud(headline = follow.title, detail = "连播")
                    onSwitch(follow)
                } else {
                    ended = true
                    controlsVisible = true
                }
            }
        },
    )

    val latestPosition by rememberUpdatedState(positionMs)
    val latestDuration by rememberUpdatedState(durationMs)
    DisposableEffect(Unit) {
        onDispose { vm.saveProgress(latestPosition, latestDuration) }
    }

    // 遥控器统一入口：所有按键先过这里，不依赖任何 Compose 焦点节点
    DisposableEffect(Unit) {
        val handler: (Int, Int) -> Boolean = handler@{ keyCode, action ->
            val current = actionsRef.value
            val entries = panelEntriesRef.value
            // 判定全在 PlayerKeyRouter 里（纯函数、有单测）；这里只负责把结果落成状态与播放动作
            val result = PlayerKeyRouter.route(
                key = remoteKeyOf(keyCode),
                state = PlayerKeyState(
                    controlsVisible = controlsVisible,
                    panelOpen = panel != null,
                    panelIndex = panelIndex,
                    panelCount = entries.size,
                    controlIndex = controlIndex,
                    controlCount = current.size,
                    hotCount = if (state.isLive) 0 else state.hotMoments.size,
                    hotIndex = hotIndex,
                    onHotRow = onHotRow,
                ),
                actionDown = action == android.view.KeyEvent.ACTION_DOWN,
            )
            if (!result.consumed) return@handler false
            controlsVisible = result.state.controlsVisible
            if (!result.state.panelOpen && panel != null) panel = null
            panelIndex = result.state.panelIndex
            controlIndex = result.state.controlIndex
            hotIndex = result.state.hotIndex
            onHotRow = result.state.onHotRow
            if (result.interacted) touch()
            when (val command = result.command) {
                PlayerCommand.TogglePlay -> togglePlay()
                is PlayerCommand.Seek -> seekBy(command.deltaMs)
                is PlayerCommand.PickPanelItem -> entries.getOrNull(command.index)?.onPick()
                is PlayerCommand.ClickControl -> current.getOrNull(command.index)?.onClick()
                is PlayerCommand.SwitchVideo -> switchVideo(command.delta)
                is PlayerCommand.JumpHot -> state.hotMoments.getOrNull(command.index)?.let {
                    seekTo(it.startMs)
                    controlsVisible = true
                    // 跳完必须给个回声：电视上画面一变就是"刚才那一下生效了"，
                    // 但用户不知道跳到了哪儿；中央胶囊顺手报一下时间点。
                    showHud(headline = "高能 · ${formatTime(it.startMs)}", detail = "这一段 ${it.count} 条弹幕")
                }
                null -> Unit
            }
            true
        }
        TvKeyBus.handler = handler
        onDispose { if (TvKeyBus.handler === handler) TvKeyBus.handler = null }
    }

    // 只在「正在播放 + 没有面板 + 5 秒无操作」时自动收起控制条；判定在 ControlsAutoHide 里（可测）
    LaunchedEffect(controlsVisible, playWhenReady, panel) {
        if (!controlsVisible || panel != null || !playWhenReady) return@LaunchedEffect
        delay(ControlsAutoHide.IDLE_MS)
        if (
            ControlsAutoHide.shouldHide(
                nowMs = System.currentTimeMillis(),
                lastInteractionMs = lastInteraction,
                controlsVisible = controlsVisible,
                panelOpen = panel != null,
                playing = playWhenReady,
            )
        ) {
            controlsVisible = false
        }
    }

    // 标题兜底：从 intent 直达 / 重试 / 换集进来时，state.title 可能短暂为空，
    // 顶栏就会只剩一个「| 720p」，像拼装漏了一块。记住最近一次非空标题，不用空的覆盖。
    var shownTitle by remember { mutableStateOf("") }
    LaunchedEffect(state.title, request.title) {
        val next = state.title.ifBlank { request.title }
        if (next.isNotBlank()) shownTitle = next
    }

    // 快进/音量提示 1.4s 后一律收掉。
    // 以前只在播放中才收：暂停着拖一次进度，那个「+11 秒」会一直钉在画面中央，
    // 真机上看起来像卡死了。暂停时该留的是控制条，不是这枚一次性提示。
    LaunchedEffect(hudKey) {
        if (hudText != null) {
            delay(1400)
            hudText = null
        }
    }

    // 进播放页先给一次按键说明：电视上没有任何教程，按键就是唯一入口。
    LaunchedEffect(Unit) {
        showHud("← → 快退 / 快进", "确认键叫出控制条 · ↑ ↓ 换视频 · 返回键退出")
    }

    LaunchedEffect(panel) {
        if (panel != null) {
            val current = panelEntries.indexOfFirst { it.selected }
            panelIndex = if (current >= 0) current else 0
        }
    }

    // 返回键和遥控器走同一套判定，避免两处规则漂移（一处改了另一处忘了）
    // 返回键语义：面板开着 → 关面板；否则 → 直接退出播放。
    // 以前的实现在「控制条可见」时只是把控制条收起来，用户按了返回画面还在放，
    // 观感就是"返回键没反应"，只能再按一次。电视和遥控器上这都是最容易让人恼火的一类。
    BackHandler {
        if (panel != null) {
            panel = null
        } else {
            saveAndExit()
        }
    }

    val gestureModifier = rememberPlayerGestures(
        GestureHost(
            player = { player },
            positionMs = { positionMs },
            durationMs = { durationMs },
            speed = { speed },
            controlsVisible = { controlsVisible },
            onControlsVisible = { controlsVisible = it },
            onInteraction = { touch() },
            onSeekBy = { seekBy(it) },
            onSeekTo = { seekTo(it) },
            onTogglePlay = { togglePlay() },
            onExit = { saveAndExit() },
            onHud = { headline, detail, delta -> showHud(headline, detail, delta) },
            onHudClear = { hudText = null },
        ),
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        PlayerSurface(
            player = player,
            aspectIndex = aspectIndex,
            modifier = Modifier.fillMaxSize(),
        )

        // 手势层：单击唤控制条、双击快进/暂停、横划拖进度、竖划调亮度音量、长按 2 倍速。
        // 必须单独铺一层空 Box（而不是给视频表面加手势），触摸才能压过 SurfaceView 的窗口层级。
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(gestureModifier),
        )

        val customSubtitle = state.subtitleDocuments.getOrNull(customSubtitleIndex)
        if (customSubtitle != null && state.error == null) {
            SubtitleLayer(
                document = customSubtitle,
                positionProvider = { player?.currentPosition ?: 0L },
            )
        }

        if (state.danmakuEnabled && state.danmaku.isNotEmpty() && state.error == null) {
            DanmakuOverlay(
                comments = state.danmaku,
                positionProvider = { player?.currentPosition ?: 0L },
                fontScale = state.danmakuFontScale,
                opacity = state.danmakuOpacity,
                areaRatio = state.danmakuAreaRatio,
                videoWidth = renderedWidth,
                videoHeight = renderedHeight,
                fit = aspectIndex == 0,
            )
        }

        if (state.loading) LoadingPane(label = "正在解析播放地址…")

        // 首帧之前：居中转圈（这时候确实什么都没有）。首帧之后：缩成左下角一枚小胶囊，
        // 只在真的在等数据时出现，既不挡画面也不制造"卡死"的错觉。
        // 判定用 renderedHeight 而不是"播放位置前进"：软解时音频时钟会先跑起来，
        // 位置在走、画面还没出来，那时候角落一枚小胶囊配全黑画面，看起来就像挂了。
        if (buffering && !state.loading && state.error == null && hudText == null) {
            if (!hasFrame) {
                LoadingPane(label = "正在缓冲…")
            } else {
                BufferingPill(
                    Modifier
                        .align(Alignment.BottomStart)
                        // 108dp 时正好压在进度条左侧的时间码上，「01:03」和「缓冲中」叠成一团。
                        // 抬到 210dp：落在底栏之上、画面之内，靠左下角，不遮挡任何控件。
                        .padding(start = 48.dp, bottom = 210.dp),
                )
            }
        }

        if (ended && state.error == null) {
            EndedOverlay(
                isLive = state.isLive,
                onReplay = {
                    ended = false
                    if (state.isLive) {
                        // 直播的地址是一次性的，必须重新 resolve，不能复用旧 url
                        vm.load()
                    } else {
                        seekTo(0)
                        player?.play()
                    }
                },
                onExit = { saveAndExit() },
            )
        }

        state.error?.let { message ->
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.88f)),
            ) {
                ErrorPane(message = message, onRetry = vm::load)
            }
        }

        // 顶部信息条与底部控制条各自锚定上下边缘。以前这里是 Column + Spacer(weight)，
        // 一旦内容测量超出视口，底栏会被整体推出屏幕（左上角只剩半个图标那种）。
        // 现在两者互不影响，任何高度下都不会被对方挤出去。
        AnimatedVisibility(
            visible = controlsVisible && state.error == null,
            modifier = Modifier.align(Alignment.TopStart),
            enter = fadeIn() + slideInVertically { -it / 4 },
            exit = fadeOut() + slideOutVertically { -it / 4 },
        ) {
            TopBar(
                title = shownTitle,
                qualityLabel = qualityText,
                isLive = state.isLive,
            )
        }

        AnimatedVisibility(
            visible = controlsVisible && state.error == null,
            modifier = Modifier.align(Alignment.BottomStart),
            enter = fadeIn() + slideInVertically { it / 4 },
            exit = fadeOut() + slideOutVertically { it / 4 },
        ) {
            BottomBar(
                actions = actions,
                selectedIndex = controlIndex,
                selectedHotIndex = if (onHotRow) hotIndex else -1,
                positionMs = positionMs,
                durationMs = durationMs,
                bufferedMs = bufferedMs,
                live = state.isLive,
                hotMoments = state.hotMoments,
                onJumpTo = { target ->
                    seekTo(target)
                    controlsVisible = true
                    touch()
                    showHud(headline = "高能 · ${formatTime(target)}", detail = "已跳到弹幕最密处")
                },
                onSeek = { target ->
                    seekTo(target)
                    touch()
                },
            )
        }

        // 播放页不放常驻返回胶囊：遥控器/系统的返回键就是退出，触屏用户点画面唤出控制条、
        // 底栏最后一格也是「退出」。左上角那枚圆钮在手机上和状态栏、弹幕挤在一起，
        // 又挡焦点（进片时它先抢到焦点，按一下确定就退出），去掉更干净。
        PlayerHud(
            headline = hudHeadline,
            detail = hudLastText,
            delta = hudDelta,
            visible = hudText != null,
            modifier = Modifier
                .align(Alignment.Center)
                .offset(y = (-28).dp),
        )

        panel?.let { current ->
            PanelOverlay(
                panel = current,
                entries = panelEntries,
                selectedIndex = panelIndex,
                touch = LocalInputMode.current == InputMode.Touch,
                onDismiss = {
                    panel = null
                    touch()
                },
            )
        }
    }
}

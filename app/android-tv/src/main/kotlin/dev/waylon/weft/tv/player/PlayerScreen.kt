// media3 的 UnstableApi 在 Kotlin 里要声明 androidx.annotation.OptIn（lint 只认这个），
// kotlin.OptIn 不被识别——这也是这个文件之前一直飘着 30 多个 lint error 的原因。
@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package dev.waylon.weft.tv.player

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Comment
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import dev.waylon.weft.core.playback.PlayerMath
import dev.waylon.weft.tv.di.PlayerRequest
import dev.waylon.weft.tv.di.koinGet
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.ButtonTone
import dev.waylon.weft.ui.tv.ErrorPane
import dev.waylon.weft.ui.tv.WeftButton
import dev.waylon.weft.ui.tv.FocusableSurface
import dev.waylon.weft.ui.tv.GlassPanel
import dev.waylon.weft.ui.tv.InputMode
import dev.waylon.weft.ui.tv.LoadingPane
import dev.waylon.weft.ui.tv.LocalInputMode
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

@androidx.annotation.OptIn(UnstableApi::class)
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

    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    var positionMs by remember { mutableLongStateOf(state.startPositionMs) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var bufferedMs by remember { mutableLongStateOf(0L) }
    var playWhenReady by remember { mutableStateOf(true) }
    var buffering by remember { mutableStateOf(false) }
    var controlsVisible by remember { mutableStateOf(true) }
    var panel by remember { mutableStateOf<Panel?>(null) }
    var speed by remember { mutableStateOf(1f) }
    var aspectIndex by remember { mutableIntStateOf(0) }
    var subtitleEnabled by remember { mutableStateOf(true) }
    // -1 = 自绘字幕关闭；>=0 = 选中第几份 SubtitleDocument
    var customSubtitleIndex by remember { mutableIntStateOf(-1) }
    // 锁定的内置字幕轨语言。多语言轨的片子必须记住选了哪条，否则面板里会同时好几个勾
    var embeddedSubtitleLanguage by remember { mutableStateOf<String?>(null) }
    var renderedHeight by remember { mutableIntStateOf(0) }
    var renderedWidth by remember { mutableIntStateOf(0) }
    var controlIndex by remember { mutableIntStateOf(0) }
    var panelIndex by remember { mutableIntStateOf(0) }
    // 进度条上方那行「高能」：遥控器上键爬上去之后，左右选、确认跳。
    var hotIndex by remember { mutableIntStateOf(0) }
    var onHotRow by remember { mutableStateOf(false) }
    var lastInteraction by remember { mutableLongStateOf(0L) }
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

    fun togglePlay() {
        if (playWhenReady) player?.pause() else player?.play()
        controlsVisible = true
        lastInteraction = System.currentTimeMillis()
    }

    fun openPanel(target: Panel) {
        panel = target
        panelIndex = 0
        controlsVisible = true
        lastInteraction = System.currentTimeMillis()
    }

    /**
     * 换视频：队列里取上/下一个，切完把结果打到 HUD 上。
     * 用户按了上下键必须立刻见到反馈（片名 + 正在解析），否则会以为按键没生效又连按好几下。
     */
    fun switchVideo(delta: Int) {
        val target = vm.switchTarget(delta)
        if (target == null) {
            hudHeadline = if (delta > 0) "队列已经到底了" else "已经是第一个"
            hudLastText = "换一个方向试试"
            hudText = hudLastText
            hudKey++
            return
        }
        // HUD 是「大字 + 右侧小字」两段：切换的标题放左边，方向放右边，
        // 少写 hudLastText 就会留下上一帧的 "--:--"，看着像数据没加载。
        hudHeadline = target.title
        hudLastText = if (delta > 0) "下一个" else "上一个"
        hudText = hudLastText
        hudKey++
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
        hudDelta = (deltaMs / 1000).toInt()
        hudHeadline = "${if (hudDelta >= 0) "+" else ""}$hudDelta 秒"
        hudLastText = "${formatTime(positionMs)}  /  ${if (durationMs > 0) formatTime(durationMs) else "--:--"}"
        hudText = hudLastText
        hudKey++
        // 快进/快退只打 HUD，不亮控制条。
        // 亮起来的话，第一次左右键是快进、第二次左右键就变成了"在按钮间移动"，
        // 同一个键在连按时换含义，遥控器上根本预判不到下一步会怎样。
        lastInteraction = System.currentTimeMillis()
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

    // 清晰度条目直接来自解码器的真实轨道，避免"面板里有档但切不过去"
    fun qualityEntries(exo: ExoPlayer?): List<PanelEntry> {
        if (exo == null) return emptyList()
        val overrides = exo.trackSelectionParameters.overrides
        val entries = mutableListOf<PanelEntry>()
        entries += PanelEntry("自动（自适应码率）", overrides.isEmpty()) {
            exo.trackSelectionParameters = exo.trackSelectionParameters
                .buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                .build()
            panel = null
        }
        val rows = mutableListOf<Pair<Int, PanelEntry>>()
        exo.currentTracks.groups
            .filter { it.type == C.TRACK_TYPE_VIDEO }
            .forEach { group ->
                for (index in 0 until group.length) {
                    if (!group.isTrackSupported(index)) continue
                    val format = group.getTrackFormat(index)
                    val height = format.height
                    val label = height?.let { "${it}p" }
                        ?: format.id
                        ?: "轨道 ${index + 1}"
                    val bitrate = format.bitrate.takeIf { it > 0 }?.let { "· ${it / 1000} kbps" } ?: ""
                    val picked = overrides[group.mediaTrackGroup]?.trackIndices?.contains(index) == true
                    rows += height to PanelEntry("$label $bitrate".trim(), picked) {
                        exo.trackSelectionParameters = exo.trackSelectionParameters
                            .buildUpon()
                            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index))
                            .build()
                        panel = null
                    }
                }
            }
        rows.sortedByDescending { it.first }
            .distinctBy { it.second.label }
            .forEach { entries += it.second }
        return entries
    }

    // 控制条动作表：渲染和按键共用一份，避免两处行为漂移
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

    val actions = PlayerOsd.slots(osdFlags).map { slot ->
        val icon = when (slot) {
            OsdSlot.PlayPause -> if (playWhenReady) Icons.Rounded.Pause else Icons.Rounded.PlayArrow
            OsdSlot.Quality -> Icons.Rounded.HighQuality
            OsdSlot.Speed -> Icons.Rounded.Speed
            OsdSlot.DanmakuToggle -> Icons.Rounded.Comment
            OsdSlot.More -> Icons.Rounded.Tune
            OsdSlot.Exit -> Icons.Rounded.ArrowBack
        }
        OsdAction(
            icon = icon,
            label = PlayerOsd.label(slot, osdFlags, qualityText, speedText, aspectText),
            primary = slot == OsdSlot.PlayPause,
            trailing = slot != OsdSlot.PlayPause,
        ) {
            when (slot) {
                OsdSlot.PlayPause -> togglePlay()
                OsdSlot.Quality -> openPanel(Panel.Quality)
                OsdSlot.Speed -> openPanel(Panel.Speed)
                OsdSlot.DanmakuToggle -> vm.setDanmakuEnabled(!state.danmakuEnabled)
                OsdSlot.More -> openPanel(Panel.More)
                OsdSlot.Exit -> saveAndExit()
            }
        }
    }

    val panelEntries = when (panel) {
        Panel.Quality -> qualityEntries(player).ifEmpty {
            state.candidates.mapIndexed { index, candidate ->
                val label = candidate.height?.let { "${it}p" } ?: candidate.container.name
                val suffix = candidate.bandwidth?.let { "· ${it / 1000} kbps" } ?: ""
                PanelEntry("$label $suffix".trim(), index == state.index) {
                    vm.selectCandidate(index)
                    panel = null
                }
            }
        }

        Panel.Speed -> SPEED_OPTIONS.map { value ->
            PanelEntry(formatSpeed(value), value == speed) {
                speed = value
                player?.setPlaybackSpeed(value)
                panel = null
            }
        }

        Panel.Subtitle -> {
            val locked = SubtitlePanel.effectiveEmbeddedLanguage(
                embedded = state.subtitles,
                enabled = subtitleEnabled,
                customIndex = customSubtitleIndex,
                locked = embeddedSubtitleLanguage,
            )
            SubtitlePanel.entries(
                documents = state.subtitleDocuments.map { document ->
                    val label = document.label.ifBlank { document.language }
                    SubtitleDocument("$label · ${document.cues.size} 句")
                },
                embedded = state.subtitles,
                enabled = subtitleEnabled,
                customIndex = customSubtitleIndex,
                embeddedLanguage = locked,
            ).map { entry ->
                PanelEntry(entry.label, entry.selected) {
                    when (entry.kind) {
                        SubtitleKind.Off -> {
                            toggleSubtitle(false)
                            customSubtitleIndex = -1
                        }
                        SubtitleKind.Custom -> {
                            customSubtitleIndex = entry.index
                            // 自绘字幕和播放器内嵌字幕不能同时开，否则一段话会画两遍
                            toggleSubtitle(false)
                        }
                        SubtitleKind.Embedded -> {
                            customSubtitleIndex = -1
                            toggleSubtitle(true, entry.language)
                        }
                    }
                    panel = null
                }
            }
        }

        Panel.Danmaku -> buildList {
            DANMAKU_FONT_OPTIONS.forEach { (label, value) ->
                add(PanelEntry("字号 $label", kotlin.math.abs(state.danmakuFontScale - value) < 0.01f) {
                    vm.setDanmakuFontScale(value)
                    panel = null
                })
            }
            DANMAKU_OPACITY_OPTIONS.forEach { (label, value) ->
                add(PanelEntry("不透明度 $label", kotlin.math.abs(state.danmakuOpacity - value) < 0.01f) {
                    vm.setDanmakuOpacity(value)
                    panel = null
                })
            }
            DANMAKU_AREA_OPTIONS.forEach { (label, value) ->
                add(PanelEntry("显示区域 $label", kotlin.math.abs(state.danmakuAreaRatio - value) < 0.01f) {
                    vm.setDanmakuAreaRatio(value)
                    panel = null
                })
            }
        }

        // 「更多」是个入口面板：进去之后再跳到对应的次级面板，
        // 这样底栏不用为低频项留位置，返回键一次退干净。
        Panel.More -> buildList {
            add(PanelEntry("画面比例 · ${ASPECT_LABELS[aspectIndex]}", false) { panel = Panel.Aspect })
            if (osdFlags.hasSubtitles) {
                add(
                    PanelEntry(
                        "字幕 · ${if (osdFlags.subtitleOn) "开" else "关"}",
                        osdFlags.subtitleOn,
                    ) { panel = Panel.Subtitle },
                )
            }
            if (osdFlags.danmakuEnabled) {
                add(PanelEntry("弹幕样式", false) { panel = Panel.Danmaku })
            }
        }

        Panel.Aspect -> ASPECT_LABELS.mapIndexed { index, label ->
            PanelEntry(label, index == aspectIndex) {
                aspectIndex = index
                panel = null
            }
        }

        null -> emptyList()
    }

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
                    hudHeadline = follow.title
                    hudLastText = "连播"
                    hudText = hudLastText
                    hudKey++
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
            if (result.interacted) lastInteraction = System.currentTimeMillis()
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
                    hudHeadline = "高能 · ${formatTime(it.startMs)}"
                    hudLastText = "这一段 ${it.count} 条弹幕"
                    hudText = hudLastText
                    hudKey++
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
        hudHeadline = "← → 快退 / 快进"
        hudText = "确认键叫出控制条 · ↑ ↓ 换视频 · 返回键退出"
        hudKey++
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

    // 触屏手势：这个 APK 也能装手机。遥控器走 TvKeyBus，触摸走这里，互不干扰。
    var dragAccum by remember { mutableFloatStateOf(0f) }
    var dragStartPosition by remember { mutableLongStateOf(0L) }
    // 一次拖动只认一个方向：先动的是横还是竖，之后不再改。
    // 否则手指斜着划会把"调音量"和"调进度"同时改掉，两个 HUD 互相打架。
    var dragAxis by remember { mutableIntStateOf(0) }
    var vertAccum by remember { mutableFloatStateOf(0f) }
    var vertStart by remember { mutableFloatStateOf(0f) }
    var vertIsVolume by remember { mutableStateOf(false) }
    val touchControls = remember(context) { TouchMediaControls(context) }
    // 底栏展开时，落在底栏那块区域的横拖属于「拖进度条」，不该再触发视频层的横扫快进：
    // 实测两者同时生效，手指按在轨道上滑动，画面却在跳「+53 秒」，进度条纹丝不动。
    var dragInBottomBar by remember { mutableStateOf(false) }
    // 从最左边（8% 宽以内）向右划 = 返回上一页。手机上这是肌肉记忆，
    // 也解决了"左上角小圆钮在大屏手机上不好点"的问题。
    var dragFromLeftEdge by remember { mutableStateOf(false) }
    val gestureModifier = Modifier
        .pointerInput(Unit) {
            detectTapGestures(
                onTap = {
                    controlsVisible = !controlsVisible
                    lastInteraction = System.currentTimeMillis()
                },
                onDoubleTap = { at ->
                    // 手机上没人会去够底部的「10 秒」按钮：左三分之一双击退、右三分之一双击进，
                    // 中间双击暂停。电视端仍可用遥控器方向键，两条路径互不影响。
                    val width = size.width.toFloat()
                    val edge = width * DOUBLE_TAP_ZONE
                    when {
                        at.x < edge -> seekBy(-DOUBLE_TAP_SEEK_MS)
                        at.x > width - edge -> seekBy(DOUBLE_TAP_SEEK_MS)
                        else -> togglePlay()
                    }
                },
            )
        }
        .pointerInput(Unit) {
            // 横划 = 进度，竖划（左半屏）= 亮度、竖划（右半屏）= 音量。
            // 手机上这三条都是肌肉记忆，缺了竖划就得退出播放器去系统设置。
            detectDragGestures(
                onDragStart = { offset ->
                    dragAccum = 0f
                    vertAccum = 0f
                    dragAxis = 0
                    dragStartPosition = positionMs
                    vertIsVolume = offset.x > size.width / 2f
                    vertStart = if (vertIsVolume) {
                        touchControls.volumeFraction()
                    } else {
                        touchControls.brightness()
                    }
                    // 底栏高度约 190dp（进度条 + 一行按钮 + 内边距），留 200dp 的保守边界
                    dragInBottomBar = controlsVisible && offset.y > size.height - 200.dp.toPx()
                    dragFromLeftEdge = offset.x < size.width * 0.08f
                },
                onDrag = { change, amount ->
                    if (dragInBottomBar) return@detectDragGestures
                    if (dragAxis == 0) {
                        val horizontal = abs(amount.x) > abs(amount.y)
                        if (abs(amount.x) + abs(amount.y) > 4f) dragAxis = if (horizontal) 1 else 2
                    }
                    change.consume()
                    when (dragAxis) {
                        1 -> {
                            dragAccum += amount.x
                            val deltaMs = PlayerMath.dragSeekMs(dragAccum, size.width.toFloat(), durationMs)
                            hudDelta = (deltaMs / 1000).toInt()
                            val hudTarget = PlayerMath.seekTarget(dragStartPosition, deltaMs, durationMs)
                            hudHeadline = "${if (hudDelta >= 0) "+" else ""}$hudDelta 秒"
                            hudLastText =
                                "${formatTime(hudTarget)}  /  ${if (durationMs > 0) formatTime(durationMs) else "--:--"}"
                            hudText = hudLastText
                            hudKey++
                        }

                        2 -> {
                            // 竖划朝上是加：屏幕坐标向下为正，所以这里要取反
                            vertAccum -= amount.y
                            val fraction = (vertStart + vertAccum / size.height).coerceIn(0f, 1f)
                            if (vertIsVolume) {
                                touchControls.setVolumeFraction(fraction)
                            } else {
                                touchControls.setBrightness(fraction)
                            }
                            val percent = (fraction * 100).roundToInt()
                            hudDelta = 0
                            hudHeadline = "$percent%"
                            hudLastText = if (vertIsVolume) "音量" else "亮度"
                            hudText = hudLastText
                            hudKey++
                        }
                    }
                    lastInteraction = System.currentTimeMillis()
                },
                onDragEnd = {
                    if (dragFromLeftEdge && dragAxis == 1 && dragAccum > size.width * 0.12f) {
                        dragFromLeftEdge = false
                        dragAccum = 0f
                        dragAxis = 0
                        saveAndExit()
                        return@detectDragGestures
                    }
                    dragFromLeftEdge = false
                    if (dragInBottomBar) {
                        dragInBottomBar = false
                        dragAccum = 0f
                        dragAxis = 0
                        return@detectDragGestures
                    }
                    if (dragAxis == 1 && dragAccum != 0f) {
                        val deltaMs = PlayerMath.dragSeekMs(dragAccum, size.width.toFloat(), durationMs)
                        seekTo(PlayerMath.seekTarget(dragStartPosition, deltaMs, durationMs))
                    }
                    dragAccum = 0f
                    vertAccum = 0f
                    dragAxis = 0
                },
                onDragCancel = {
                    dragAccum = 0f
                    vertAccum = 0f
                    dragAxis = 0
                },
            )
        }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        AndroidView(
            factory = { ctx ->
                // 用 SurfaceView（默认）：视频表面位于窗口之下，Compose 覆盖层（OSD）才能稳定叠在画面之上。
                PlayerView(ctx).apply {
                    useController = false
                    isFocusable = false
                    isFocusableInTouchMode = false
                    descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
                    resizeMode = ASPECT_MODES[0]
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    setKeepContentOnPlayerReset(true)
                    // 关键：PlayerView 默认是可点击的 View，它会把落在画面上的 DOWN 事件
                    // 自己吃掉（onTouchEvent 返回 true），Compose 那层透明手势 Box 就永远
                    // 收不到触摸——表现是手机上点画面没有控制条、双击不快进、竖划不调音量。
                    // 电视用遥控器，这条路径根本不会被走到，所以只有手机实测才暴露。
                    isClickable = false
                    isLongClickable = false
                    setOnTouchListener { _, _ -> false }
                }
            },
            update = { view ->
                view.player = player
                view.resizeMode = ASPECT_MODES[aspectIndex]
            },
            modifier = Modifier.fillMaxSize(),
        )

        // 手势层：单击唤控制条、双击快进/暂停、横划拖进度、竖划调亮度音量、长按 2 倍速。
        //
        // 所有手势必须挂在**同一个** Box 上。Compose 只把触摸投递给命中路径上最上面那一支，
        // 两个全屏 Box 叠在一起时，上面那层会独占全部事件，下面那层永远收不到——
        // 以前长按加速单独占一层，结果点击、双击、竖划、长按全部失效，
        // 遥控器不走触摸这条路，所以只有手机实测才看得出来。
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(gestureModifier)
                .pointerInput(speed) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val longPress = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                        longPress.consume()
                        player?.setPlaybackSpeed(LONG_PRESS_SPEED)
                        hudHeadline = "加速播放"
                        hudLastText = "${formatSpeed(LONG_PRESS_SPEED)} · 松手恢复"
                        hudText = hudLastText
                        hudKey++
                        controlsVisible = false
                        waitForUpOrCancellation()
                        player?.setPlaybackSpeed(speed)
                        hudText = null
                    }
                },
        )

        val customSubtitle = state.subtitleDocuments.getOrNull(customSubtitleIndex)
        if (customSubtitle != null && state.error == null) {
            SubtitleLayer(
                document = customSubtitle,
                positionProvider = { player?.currentPosition ?: 0L },
            )
        }

        // 弹幕叠在画面之上、控制层之下：开控制条时它不该被挡住，也不该挡住按钮。
        // 还要限制在**画面**里：手机是 19.5:9、片源多是 16:9，左右各有黑边，
        // 弹幕跑到黑边上会显得像是渲染越界（实际观感很差）。
        if (state.danmakuEnabled && state.danmaku.isNotEmpty() && state.error == null) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val containerW = constraints.maxWidth.toFloat()
                val containerH = constraints.maxHeight.toFloat()
                val (sideInsetPx, verticalInsetPx) = displayInsets(
                    containerW = containerW,
                    containerH = containerH,
                    videoW = renderedWidth,
                    videoH = renderedHeight,
                    fit = aspectIndex == 0,
                )
                DanmakuLayer(
                    comments = state.danmaku,
                    positionProvider = { player?.currentPosition ?: 0L },
                    fontScale = state.danmakuFontScale,
                    opacity = state.danmakuOpacity,
                    areaRatio = state.danmakuAreaRatio,
                    // 用显式内缩而不是 Modifier.padding：绘制范围由这一层自己裁，
                    // 不依赖外部布局是否按预期收缩
                    sideInsetPx = sideInsetPx,
                    // 弹幕别顶到最上面那一条：控制条一出来，标题和"720p"就压在第一行弹幕上，
                    // 两边都看不清。留一成高度的固定天头，控制条进出也不会让弹幕跳一下。
                    topInsetPx = verticalInsetPx + containerH * 0.11f,
                    modifier = Modifier.fillMaxSize(),
                )
            }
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
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.78f)),
            ) {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    Text(
                        // 直播没有"播完"这回事：到这里只有一种可能——主播下播了
                        text = if (state.isLive) "直播已结束" else "播放结束",
                        color = WeftColors.TextPrimary,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        WeftButton(
                            text = if (state.isLive) "重新连接" else "重新播放",
                            icon = Icons.Rounded.Refresh,
                            onClick = {
                                ended = false
                                if (state.isLive) {
                                    // 直播的地址是一次性的，必须重新 resolve，不能复用旧 url
                                    vm.load()
                                } else {
                                    seekTo(0)
                                    player?.play()
                                }
                            },
                            tone = ButtonTone.Primary,
                        )
                        WeftButton(
                            text = "返回",
                            icon = Icons.Rounded.ArrowBack,
                            onClick = { saveAndExit() },
                            tone = ButtonTone.Ghost,
                        )
                    }
                }
            }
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
                    lastInteraction = System.currentTimeMillis()
                    hudHeadline = "高能 · ${formatTime(target)}"
                    hudLastText = "已跳到弹幕最密处"
                    hudText = hudLastText
                    hudKey++
                },
                onSeek = { target ->
                    seekTo(target)
                    lastInteraction = System.currentTimeMillis()
                },
            )
        }

        // 播放页不再放常驻返回胶囊：遥控器/系统的返回键就是退出，触屏用户点画面唤出控制条、
        // 底栏最后一格也是「退出」。左上角那枚圆钮在手机上和状态栏、弹幕挤在一起，
        // 又挡焦点（进片时它先抢到焦点，按一下确定就退出），去掉更干净。
        // 快进/快退的中央提示：玻璃胶囊 + 弹性缩放
        val hudAlpha by animateFloatAsState(
            targetValue = if (hudText != null) 1f else 0f,
            animationSpec = tween(160),
            label = "hudAlpha",
        )
        val hudScale by animateFloatAsState(
            targetValue = if (hudText != null) 1f else 0.93f,
            animationSpec = tween(180),
            label = "hudScale",
        )
        if (hudAlpha > 0.01f) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .offset(y = (-28).dp)
                    .graphicsLayer {
                        alpha = hudAlpha
                        scaleX = hudScale
                        scaleY = hudScale
                    },
            ) {
                Row(
                    modifier = Modifier
                        .shadow(18.dp, RoundedCornerShape(50))
                        .clip(RoundedCornerShape(50))
                        .background(Color(0xF0111419))
                        .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(50))
                        .padding(start = 30.dp, end = 26.dp, top = 15.dp, bottom = 15.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Box(
                        Modifier
                            .size(6.dp)
                            .clip(RoundedCornerShape(50))
                            .background(if (hudDelta >= 0) WeftColors.Accent else WeftColors.Violet),
                    )
                    Text(
                        text = hudHeadline,
                        style = WeftType.Title.copy(fontSize = 26.sp, letterSpacing = 0.sp),
                        color = WeftColors.TextPrimary,
                    )
                    Box(
                        Modifier
                            .width(1.dp)
                            .height(18.dp)
                            .background(Color.White.copy(alpha = 0.16f)),
                    )
                    Text(
                        text = hudLastText,
                        style = WeftType.Mono.copy(fontSize = 16.sp),
                        color = WeftColors.TextSecondary,
                    )
                }
            }
        }

        panel?.let { current ->
            PanelOverlay(
                panel = current,
                entries = panelEntries,
                selectedIndex = panelIndex,
                touch = LocalInputMode.current == InputMode.Touch,
                onDismiss = {
                    panel = null
                    lastInteraction = System.currentTimeMillis()
                },
            )
        }

    }
}

/** 系统键码到播放页语义键的映射。Android 常量只出现在这一处，路由本身不依赖它。 */
private fun remoteKeyOf(keyCode: Int): RemoteKey = when (keyCode) {
    android.view.KeyEvent.KEYCODE_MENU,
    android.view.KeyEvent.KEYCODE_SETTINGS -> RemoteKey.Menu

    android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
    android.view.KeyEvent.KEYCODE_MEDIA_PLAY,
    android.view.KeyEvent.KEYCODE_MEDIA_PAUSE -> RemoteKey.PlayPause

    android.view.KeyEvent.KEYCODE_BACK -> RemoteKey.Back
    android.view.KeyEvent.KEYCODE_DPAD_LEFT -> RemoteKey.Left
    android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> RemoteKey.Right
    android.view.KeyEvent.KEYCODE_DPAD_UP -> RemoteKey.Up
    android.view.KeyEvent.KEYCODE_DPAD_DOWN -> RemoteKey.Down
    android.view.KeyEvent.KEYCODE_DPAD_CENTER,
    android.view.KeyEvent.KEYCODE_ENTER,
    android.view.KeyEvent.KEYCODE_NUMPAD_ENTER -> RemoteKey.Center
    else -> RemoteKey.Other
}

/** 双击快进的左右热区占屏宽比例。 */
private const val DOUBLE_TAP_ZONE = 0.32f

/** 双击一次进退的毫秒数，和遥控器「左右键」同量级。 */
private const val DOUBLE_TAP_SEEK_MS = 10_000L

/** 长按画面时的临时倍速。松手回到用户自己选的倍速。 */
private const val LONG_PRESS_SPEED = 2f

/**
 * 「适应」模式下视频画面相对容器的内边距（像素）。
 *
 * 用来把弹幕限制在真实画面里：片源 16:9、机器 19.5:9 时左右各有一条黑边，
 * 弹幕冲进黑边会被当成渲染越界。拉伸/裁剪模式铺满，内边距为 0。
 */
private fun displayInsets(
    containerW: Float,
    containerH: Float,
    videoW: Int,
    videoH: Int,
    fit: Boolean,
): Pair<Float, Float> {
    if (!fit || videoW <= 0 || videoH <= 0 || containerW <= 0f || containerH <= 0f) return 0f to 0f
    val videoAspect = videoW.toFloat() / videoH
    val boxAspect = containerW / containerH
    return if (videoAspect > boxAspect) {
        0f to (containerH - containerW / videoAspect) / 2f
    } else {
        (containerW - containerH * videoAspect) / 2f to 0f
    }
}

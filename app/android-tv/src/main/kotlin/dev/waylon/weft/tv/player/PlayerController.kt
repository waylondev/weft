// media3 的 UnstableApi 在 Kotlin 里要声明 androidx.annotation.OptIn（lint 只认这个）。
@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package dev.waylon.weft.tv.player

import android.content.Context
import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.playback.PlaybackFailure
import dev.waylon.weft.core.playback.PlayerMath
import dev.waylon.weft.core.playback.StallWatchdog
import dev.waylon.weft.tv.di.PlayerRequest
import dev.waylon.weft.tv.diag.Diag

/**
 * 播放页的**状态与命令**。
 *
 * [PlayerScreen] 从一千行降到"排版 + 装配"之后，剩下的所有「按一下会发生什么」都在这里：
 * 遥控器命令、HUD 文案、进度落盘、换集、字幕轨切换。
 *
 * 为什么放在一起而不是散在 composable 的局部函数里：
 * - 局部函数只能被同一段组合代码调用，按键路由（[handleKey]）就没法独立出来；
 * - 这些状态必须活得比单次重组久（换集、面板开合都要跨重组），本来就是类的语义。
 *
 * 这里仍然是纯宿主逻辑：不认识任何具体源，只通过 [PlayerViewModel] 下达指令。
 */
internal class PlayerController(
    val vm: PlayerViewModel,
    private val request: PlayerRequest,
    private val context: Context,
) {

    // —— 外层回调：每次重组刷新，避免闭包停在旧的返回栈 / 旧的连播目标上 ——
    var onExit: () -> Unit = {}
    var onSwitch: (MediaItem, List<MediaItem>, Int) -> Unit = { _, _, _ -> }
    var onPlayNext: (PlayerRequest) -> Unit = {}

    // —— 播放器与进度 ——
    var player by mutableStateOf<ExoPlayer?>(null)
    var positionMs by mutableLongStateOf(vm.state.value.startPositionMs)
    var durationMs by mutableLongStateOf(0L)
    var bufferedMs by mutableLongStateOf(0L)
    var playWhenReady by mutableStateOf(true)
    var buffering by mutableStateOf(false)
    var renderedWidth by mutableIntStateOf(0)
    var renderedHeight by mutableIntStateOf(0)

    // —— 控制层 ——
    // 换台/连播重建时由 PlayerRequest 决定初始态：换台必须沿用「控制条已收起」的看片状态。
    var controlsVisible by mutableStateOf(request.startControlsVisible)
    var lastInteraction by mutableLongStateOf(0L)
    var panel by mutableStateOf<Panel?>(null)
    var controlIndex by mutableIntStateOf(0)
    var panelIndex by mutableIntStateOf(0)
    // 倍速记忆：只接受面板里真实存在的档位，旧数据/损坏值回退 1x。
    var speed by mutableStateOf(
        SPEED_OPTIONS.firstOrNull { it == vm.rememberedSpeed } ?: 1f,
    )
    var aspectIndex by mutableIntStateOf(0)
    /** 进度条上方那行「高能」：遥控器上键爬上去之后，左右选、确认跳。 */
    var hotIndex by mutableIntStateOf(0)
    var onHotRow by mutableStateOf(false)

    /** 是否在控制条的按钮选择态（左右键归按钮）。见 [PlayerKeyState.onBar]。 */
    var onBar by mutableStateOf(false)

    // —— 字幕 ——
    var subtitleEnabled by mutableStateOf(true)
    /** -1 = 自绘字幕关闭；>=0 = 选中第几份 SubtitleDocument。 */
    var customSubtitleIndex by mutableIntStateOf(-1)
    /** 锁定的内置字幕轨语言；多语言轨必须记住选了哪条，否则面板里会同时好几个勾。 */
    var embeddedSubtitleLanguage by mutableStateOf<String?>(null)

    // —— HUD ——
    /** 快进/快退时中央浮出的提示，1.4s 后自动消失。 */
    var hudText by mutableStateOf<String?>(null)
    /** 提示左侧那行大字：快进时是「+15 秒」，调亮度/音量时是百分比。 */
    var hudHeadline by mutableStateOf("")
    var hudLastText by mutableStateOf("--:--")
    var hudDelta by mutableIntStateOf(0)
    var hudKey by mutableIntStateOf(0)

    /** 播完且没有下一集时给一个明确的落点，而不是黑屏停在那儿。 */
    var ended by mutableStateOf(false)
    /**
     * 已经出过画面。之后偶尔的缓冲不该再弹居中的大转圈。
     *
     * 不能用 videoFormat.height 判断——轨道一就绪就有高度，但解码器可能还没吐出第一帧，
     * 那段时间屏幕全黑，必须继续显示居中进度，而不是角落里一枚小胶囊。
     */
    var hasFrame by mutableStateOf(false)

    /** 首帧前已连续缓冲的毫秒数，驱动 [BufferingHint] 文案分级；已出画或非首帧缓冲时归零。 */
    var firstFrameWaitMs by mutableLongStateOf(0L)
        private set
    private var firstFrameBufferingSince = 0L

    /** 标题兜底：直达/重试/换集进来时 state.title 可能短暂为空，不能用空的覆盖掉上一次的。 */
    var shownTitle by mutableStateOf("")

    private var tickCount = 0

    /** 缓冲卡死看门狗：纯判定在 core.playback，这里只负责喂快照并复用失败恢复。 */
    private val stallWatchdog = StallWatchdog()

    // ————————————————— 命令 —————————————————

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
        val wasPlaying = playWhenReady
        if (wasPlaying) {
            player?.pause()
            // 暂停时必须呼出控制条（遥控器/触摸都要能立刻选控件）。
            controlsVisible = true
        } else {
            player?.play()
            // 恢复播放即回到观看态：收起控制条与按钮焦点，随后 ↑/↓ 立刻可换台、左右可快进，
            // 不必等 5 秒自动隐藏（按钮行点「播放」与画面层确定恢复走同一条收口）。
            controlsVisible = false
            onBar = false
            onHotRow = false
        }
        touch()
    }

    /** 进入直播等不可变速内容时，把本地倍速与播放器速率拉回 1x（槽位隐藏之外的响应式兜底）。 */
    fun enforceNormalRate() {
        if (speed != 1f) {
            speed = 1f
            player?.setPlaybackSpeed(1f)
        }
    }

    fun openPanel(target: Panel) {
        panel = target
        panelIndex = 0
        controlsVisible = true
        touch()
    }

    fun closePanel() {
        panel = null
        touch()
    }

    /** 换视频：切完立刻把结果打到 HUD 上，否则用户会以为按键没生效又连按好几下。 */
    fun switchVideo(delta: Int) {
        val target = vm.switchTarget(delta)
        if (target == null) {
            showHud(
                headline = if (delta > 0) "队列已经到底了" else "已经是第一个",
                detail = "换一个方向试试",
            )
            return
        }
        // HUD 是「大字 + 右侧小字」两段：左侧标题、右侧方向，少写右边会留下上一帧的 "--:--"
        showHud(headline = target.title, detail = if (delta > 0) "下一个" else "上一个")
        emitSwitch(target)
    }

    /** 把当前会话队列与新下标交给外层：重建播放页后 UP/DOWN 仍在同一条序列上。 */
    private fun emitSwitch(target: MediaItem) {
        // 切走前强制把当前视频进度同步进本地历史：外层构造新请求、以及之后 UP 切回时，
        // 都能从断点恢复，而不是用队列里的旧 progress 从头播。
        vm.saveProgress(positionForSave(), durationForSave(), force = true)
        val s = vm.state.value
        onSwitch(target, s.queue, s.queueIndex)
    }

    /** 落盘位置优先取播放器实时值：刚拖动完、500ms 的 tick 还没刷新缓存位置时也准确。 */
    internal fun positionForSave(): Long =
        player?.currentPosition?.takeIf { it >= 0 } ?: positionMs

    internal fun durationForSave(): Long =
        player?.duration?.takeIf { it > 0 } ?: durationMs

    fun saveAndExit() {
        vm.saveProgress(positionForSave(), durationForSave())
        // 手势调过亮度的话，离开播放页要交还给系统，否则整个 App 都带着手调的亮度
        context.findActivityOrNull()?.restoreSystemBrightness()
        onExit()
    }

    /**
     * 按 Home / 切后台（ON_STOP）：立刻落一次进度，就算随后进程被系统杀掉也不丢最后几秒；
     * 同时重置卡顿看门狗——后台节流或暂停造成的位置不动，不能被误判成播放卡死而去切线路。
     */
    fun onBackground() {
        vm.saveProgress(positionForSave(), durationForSave())
        stallWatchdog.reset()
    }

    /**
     * 挂上播放器实例时把排队中的 seek 补发一次。
     *
     * 真机反馈"播了一会儿再按快进没效果"：`player` 在重建/换集的那一刻会是 null，
     * 那一下 seek 直接被丢掉，而 HUD 已经打出"+10 秒"——用户看到的正是"按了、时间变了、画面不动"。
     * 所以 seek 一律先登记，再由 onTick 对着实际位置核对，没生效就补发。
     */
    fun attachPlayer(exo: ExoPlayer?) {
        player = exo
        // 新播放器实例（换候选/重试/换集）都要重新套用记忆倍速，否则会被重置回 1x。
        // 直播等不可变速内容强制 1x：记忆里的 1.5x 不能套到直播流上。
        exo?.setPlaybackSpeed(if (vm.state.value.seekable) speed else 1f)
        // 每次起播/换候选都给看门狗一条全新的判定基线。
        if (exo != null) stallWatchdog.reset()
        val want = pendingSeekMs
        if (exo != null && want >= 0) {
            exo.seekTo(want)
            pendingSeekSince = System.currentTimeMillis()
        }
    }

    private var pendingSeekMs: Long = -1
    private var pendingSeekSince: Long = 0
    private var pendingSeekTries: Int = 0

    fun seekTo(target: Long) {
        // 直播无 DVR 回看：进度条 / 拖动 / 高能跳转一律不落地（触屏进度条在直播下也已禁用）。
        if (!vm.state.value.seekable) return
        val wanted = target.coerceAtLeast(0)
        positionMs = wanted
        pendingSeekMs = wanted
        pendingSeekSince = System.currentTimeMillis()
        pendingSeekTries = 0
        player?.seekTo(wanted)
    }

    /**
     * 相对跳转。
     *
     * 只打 HUD、不亮控制条：亮起来的话第一次左右键是快进、第二次就变成"在按钮间移动"，
     * 同一个键在连按时换含义，遥控器上根本预判不到下一步。
     */
    fun seekBy(deltaMs: Long) {
        if (!vm.state.value.seekable) {
            // 遥控器左右 / 双击快进在直播下没有可寻址的历史位置：明确反馈，而不是静默吞键。
            showHud(headline = "直播中", detail = "暂不支持快进或拖动进度")
            touch()
            return
        }
        // 基准要取「已经提出、还没落地」的那个目标：
        // 播放器追上目标前的这几百毫秒里 positionMs 还是旧值，拿它当基准，
        // 连按两下快进的第二下就等于在原地再算一次同一个目标——用户看到的就是"按了没反应"。
        val base = if (pendingSeekMs >= 0) pendingSeekMs else positionMs
        seekTo(PlayerMath.seekTarget(base, deltaMs, durationMs))
        val seconds = (deltaMs / 1000).toInt()
        showHud(
            headline = "${if (seconds >= 0) "+" else ""}$seconds 秒",
            detail = formatRange(positionMs, durationMs),
            delta = seconds,
        )
        touch()
    }

    /** 跳到某个高能时刻。按键与点击共用一处，避免两边的 HUD 文案各写一份。 */
    fun jumpHot(startMs: Long, count: Int? = null) {
        seekTo(startMs)
        controlsVisible = true
        showHud(
            headline = "高能 · ${formatTime(startMs)}",
            detail = if (count != null) "这一段 $count 条弹幕" else "已跳到弹幕最密处",
        )
    }

    /**
     * @param language 关掉字幕时忽略；开启时非空则让播放器优先选这个语言的文本轨。
     *   Media3 没有"直接指定第 N 条文本轨"的公开入口，语言偏好是唯一稳的做法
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

    // ————————————————— 派生显示值 —————————————————

    /** 清晰度优先用解码器的真实轨道高度，没有才退回 resolve 的标签。 */
    fun qualityText(state: PlayerViewModel.UiState): String =
        if (renderedHeight > 0) "${renderedHeight}p" else state.qualityLabel

    val osdFlags: OsdFlags
        get() {
            val queue = vm.state.value.queue
            return OsdFlags(
                playing = playWhenReady,
                hasSubtitles = vm.state.value.subtitles.isNotEmpty() || vm.state.value.subtitleDocuments.isNotEmpty(),
                subtitleOn = customSubtitleIndex >= 0 ||
                    (subtitleEnabled && vm.state.value.subtitles.isNotEmpty()),
                danmakuSupported = vm.state.value.danmakuSupported,
                danmakuEnabled = vm.state.value.danmakuEnabled,
                speedSupported = vm.state.value.seekable,
                // 显式「上一个/下一个」只在真实连播/频道/相关推荐队列里出现；
                // 队首/队尾对应方向缺席，不渲染点了没反应的占位按钮。
                canPrev = vm.state.value.queueIndex > 0,
                canNext = vm.state.value.queueIndex < queue.lastIndex,
            )
        }

    /** 哪些按钮该出现、什么顺序、写什么字，全在 [osdActions]（纯函数，有测试）。 */
    fun actions(state: PlayerViewModel.UiState): List<OsdAction> = osdActions(
        flags = osdFlags,
        playing = playWhenReady,
        qualityText = qualityText(state),
        speedText = formatSpeed(speed),
        aspectText = ASPECT_LABELS[aspectIndex],
    ) { slot ->
        when (slot) {
            OsdSlot.PlayPause -> togglePlay()
            OsdSlot.Prev -> switchVideo(-1)
            OsdSlot.Next -> switchVideo(1)
            OsdSlot.Quality -> openPanel(Panel.Quality)
            OsdSlot.Speed -> openPanel(Panel.Speed)
            OsdSlot.DanmakuToggle -> vm.setDanmakuEnabled(!state.danmakuEnabled)
            OsdSlot.More -> openPanel(Panel.More)
            OsdSlot.Exit -> saveAndExit()
        }
    }

    fun panelEntries(state: PlayerViewModel.UiState): List<PanelEntry> = buildPanelEntries(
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
            // 倍速槽已按能力隐藏，这里是命令层双保险，避免残留调用改到直播速率。
            if (vm.state.value.seekable) {
                speed = value
                player?.setPlaybackSpeed(value)
                vm.setPlaybackSpeed(value)
            }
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

    // ————————————————— 引擎回调 —————————————————

    fun onTick(exo: ExoPlayer) {
        // seek 有没有真的落地：落地了就清账，没落地（播放器重建、还没 Prepare、首包被丢）
        // 就隔 700ms 再补一次，最多三次。只在"实际位置和想去的位置差得远"时才补，
        // 用户自己又按了方向键会重新登记，不会跟手动操作打架。
        val want = pendingSeekMs
        if (want >= 0) {
            val now = System.currentTimeMillis()
            if (kotlin.math.abs(exo.currentPosition - want) <= 2_500L) {
                pendingSeekMs = -1
                pendingSeekTries = 0
            } else if (now - pendingSeekSince > 700 && pendingSeekTries < 6) {
                exo.seekTo(want)
                pendingSeekSince = now
                pendingSeekTries++
            }
        }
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
        // 首帧前慢加载计时：只用于等待文案分级，不在这里触发重试（失败由 onPlayerError/看门狗兜底）。
        if (!hasFrame && buffering) {
            if (firstFrameBufferingSince == 0L) firstFrameBufferingSince = System.currentTimeMillis()
            firstFrameWaitMs = System.currentTimeMillis() - firstFrameBufferingSince
        } else {
            firstFrameBufferingSince = 0L
            firstFrameWaitMs = 0L
        }
        vm.updatePosition(positionMs)
        watchStall(exo)
        tickCount++
        // 每 10 秒（20 个节拍）落一次盘，避免频繁写文件
        if (tickCount % 20 == 0) vm.saveProgress(positionMs, durationMs)
    }

    fun onPlaybackState(playbackState: Int) {
        buffering = playbackState == Player.STATE_BUFFERING
    }

    /**
     * 卡顿看门狗：缓冲且位置 12s 无进展时，复用 [PlayerViewModel.onFailure] 的恢复链
     * （同候选自愈一次 → 切下一候选 → 全部失败走错误页），不另起重试逻辑。
     * 已结束/已在错误态时不再驱动，避免对已释放的播放器空转。
     */
    private fun watchStall(exo: ExoPlayer) {
        if (ended || vm.state.value.error != null) return
        val event = stallWatchdog.update(
            buffering = exo.playbackState == Player.STATE_BUFFERING,
            positionMs = positionMs,
            nowMs = System.currentTimeMillis(),
            userPaused = !playWhenReady,
            seeking = pendingSeekMs >= 0,
            hasFrame = hasFrame,
        )
        if (event is StallWatchdog.Event.StallDetected) {
            Diag.log("player", "卡顿看门狗：缓冲且位置 12s 无进展，触发失败恢复（重试/切候选）")
            vm.onFailure(PlaybackFailure.NETWORK)
        }
    }

    /** 播完：有下一集就切；单集则接上相关推荐，做到"看完这条继续看下一条"。 */
    fun onEnded() {
        vm.markFinished(durationMs)
        val next = vm.nextRequest()
        if (next != null) {
            onPlayNext(next)
            return
        }
        // 相关推荐连播复用换台的同一套队列推进（含 autoplayNext 开关），
        // 避免「自动连播」和「手动 DOWN」各用一套下标、重建后错位。
        if (vm.state.value.autoplayNext) {
            val follow = vm.switchTarget(1)
            if (follow != null) {
                showHud(headline = follow.title, detail = "连播")
                emitSwitch(follow)
                return
            }
        }
        ended = true
        controlsVisible = true
    }

    // ————————————————— 遥控器 —————————————————

    /**
     * 所有按键的落点判定与执行。
     *
     * 判定本身在 [PlayerKeyRouter]（纯函数、有单测）；这里只负责把结果落成状态与播放动作。
     * 每次按键都现算按钮表/面板条目，因此不再需要 rememberUpdatedState 那种"跟着重组走的引用"。
     */
    fun handleKey(keyCode: Int, action: Int): Boolean {
        val state = vm.state.value
        // 播放错误全屏页（内容下架 / 网络失败等）：快进、换集、暂停等播放命令全部停用，
        // 否则会在错误文案上弹出「+10 秒」HUD 甚至切换视频。这里对任何按键都不消费、直接
        // 放行给 Compose 焦点树：方向键在「重试 / 返回」之间移动、确认触发聚焦按钮、BACK 走
        // BackHandler 退出。绝不能把方向键 return true 吞掉，否则按钮间无法选焦。
        // 防止按键穿透到下层首页由 TvKeyBus.focusPassthrough（错误态恒 true、总线不遍历）负责。
        if (state.error != null) return false
        val current = actions(state)
        val entries = panelEntries(state)
        val result = PlayerKeyRouter.route(
            key = remoteKeyOf(keyCode),
            state = PlayerKeyState(
                controlsVisible = controlsVisible,
                playing = playWhenReady,
                panelOpen = panel != null,
                panelIndex = panelIndex,
                panelCount = entries.size,
                controlIndex = controlIndex,
                controlCount = current.size,
                hotCount = if (state.isLive) 0 else state.hotMoments.size,
                hotIndex = hotIndex,
                onHotRow = onHotRow,
                onBar = onBar,
            ),
            actionDown = action == KeyEvent.ACTION_DOWN,
        )
        if (!result.consumed) return false
        controlsVisible = result.state.controlsVisible
        if (!result.state.panelOpen && panel != null) panel = null
        panelIndex = result.state.panelIndex
        controlIndex = result.state.controlIndex
        hotIndex = result.state.hotIndex
        onHotRow = result.state.onHotRow
        onBar = result.state.onBar
        if (result.interacted) touch()
        when (val command = result.command) {
            PlayerCommand.TogglePlay -> togglePlay()
            is PlayerCommand.Seek -> seekBy(command.deltaMs)
            is PlayerCommand.PickPanelItem -> entries.getOrNull(command.index)?.onPick()
            is PlayerCommand.ClickControl -> current.getOrNull(command.index)?.onClick()
            is PlayerCommand.SwitchVideo -> switchVideo(command.delta)
            is PlayerCommand.JumpHot -> state.hotMoments.getOrNull(command.index)?.let {
                jumpHot(it.startMs, it.count)
            }
            null -> Unit
        }
        return true
    }
}

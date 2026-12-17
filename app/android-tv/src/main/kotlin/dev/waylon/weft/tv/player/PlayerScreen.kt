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
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import dev.waylon.weft.core.playback.PlaybackFailure
import dev.waylon.weft.core.playback.PlayerMath
import dev.waylon.weft.tv.di.PlayerRequest
import dev.waylon.weft.tv.diag.Diag
import dev.waylon.weft.tv.di.koinGet
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.ButtonTone
import dev.waylon.weft.ui.tv.ErrorPane
import dev.waylon.weft.ui.tv.WeftButton
import dev.waylon.weft.ui.tv.FocusableSurface
import dev.waylon.weft.ui.tv.GlassPanel
import dev.waylon.weft.ui.tv.LoadingPane
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    request: PlayerRequest,
    onExit: () -> Unit,
    onPlayNext: (PlayerRequest) -> Unit = {},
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
    var renderedHeight by remember { mutableIntStateOf(0) }
    var controlIndex by remember { mutableIntStateOf(0) }
    var panelIndex by remember { mutableIntStateOf(0) }
    var lastInteraction by remember { mutableLongStateOf(0L) }
    // 快进/快退时中央浮出的进度提示，1.4s 后自动消失
    var hudText by remember { mutableStateOf<String?>(null) }
    var hudLastText by remember { mutableStateOf("--:--") }
    var hudDelta by remember { mutableIntStateOf(0) }
    var hudKey by remember { mutableIntStateOf(0) }
    // 播完且没有下一集时给一个明确的落点，而不是黑屏停在那儿
    var ended by remember { mutableStateOf(false) }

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

    fun saveAndExit() {
        vm.saveProgress(positionMs, durationMs)
        onExit()
    }

    fun seekTo(target: Long) {
        player?.seekTo(target)
        positionMs = target
    }

    fun seekBy(deltaMs: Long) {
        seekTo(PlayerMath.seekTarget(positionMs, deltaMs, durationMs))
        hudDelta = (deltaMs / 1000).toInt()
        hudLastText = "${formatTime(positionMs)}  /  ${if (durationMs > 0) formatTime(durationMs) else "--:--"}"
        hudText = hudLastText
        hudKey++
        // 快进/快退直接亮起控制条：进度与时间即时可见，连按更直观
        controlsVisible = true
        lastInteraction = System.currentTimeMillis()
    }

    fun toggleSubtitle(enabled: Boolean) {
        subtitleEnabled = enabled
        player?.let { exo ->
            exo.trackSelectionParameters = exo.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !enabled)
                .build()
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
                    val height = format.height ?: 0
                    val label = format.height?.let { "${it}p" }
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

    val actions = buildList {
        add(OsdAction(if (playWhenReady) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            if (playWhenReady) "暂停" else "播放", primary = true) { togglePlay() })
        add(OsdAction(Icons.Rounded.FastRewind, "10 秒") { seekBy(-10_000) })
        add(OsdAction(Icons.Rounded.FastForward, "10 秒") { seekBy(10_000) })
        add(OsdAction(Icons.Rounded.HighQuality, "清晰度 $qualityText") { openPanel(Panel.Quality) })
        add(OsdAction(Icons.Rounded.Speed, "倍速 ${formatSpeed(speed)}") { openPanel(Panel.Speed) })
        if (state.subtitles.isNotEmpty() || state.subtitleDocuments.isNotEmpty()) {
            val subtitleOn = customSubtitleIndex >= 0 || subtitleEnabled && state.subtitles.isNotEmpty()
            add(OsdAction(Icons.Rounded.Subtitles, if (subtitleOn) "字幕 开" else "字幕 关") {
                openPanel(Panel.Subtitle)
            })
        }
        add(OsdAction(Icons.Rounded.AspectRatio, "画面 ${ASPECT_LABELS[aspectIndex]}") { openPanel(Panel.Aspect) })
        if (state.danmaku.isNotEmpty()) {
            add(
                OsdAction(
                    icon = Icons.Rounded.Comment,
                    label = "弹幕 ${if (state.danmakuEnabled) "开" else "关"}",
                ) { vm.setDanmakuEnabled(!state.danmakuEnabled) },
            )
            if (state.danmakuEnabled) {
                add(OsdAction(Icons.Rounded.Tune, "弹幕样式") { openPanel(Panel.Danmaku) })
            }
        }
        add(OsdAction(Icons.Rounded.ArrowBack, "退出") { saveAndExit() })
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

        Panel.Subtitle -> buildList {
            add(PanelEntry("关闭", !subtitleEnabled && customSubtitleIndex < 0) {
                toggleSubtitle(false)
                customSubtitleIndex = -1
                panel = null
            })
            state.subtitleDocuments.forEachIndexed { index, document ->
                val label = document.label.ifBlank { document.language }
                add(PanelEntry("$label · ${document.cues.size} 句", customSubtitleIndex == index) {
                    customSubtitleIndex = index
                    // 自绘字幕和播放器内嵌字幕不能同时开，否则一段话会画两遍
                    toggleSubtitle(false)
                    panel = null
                })
            }
            state.subtitles.forEach { track ->
                val label = track.label.ifBlank { track.language }.ifBlank { "默认字幕" }
                add(PanelEntry(label, subtitleEnabled) {
                    toggleSubtitle(true)
                    panel = null
                })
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

    DisposableEffect(state.index, state.attempt, state.loading) {
        val candidate = state.candidate
        if (candidate == null || state.loading) {
            onDispose { }
        } else {
            val dataSource = OkHttpDataSource.Factory(StreamingClient.INSTANCE)
                .setDefaultRequestProperties(candidate.headers)
                .setUserAgent("Weft/0.2 (Android TV)")
            Diag.beginSession(request.title)
            var bufferingSince = 0L
            val analytics = object : AnalyticsListener {
                override fun onVideoDecoderInitialized(
                    eventTime: AnalyticsListener.EventTime,
                    decoderName: String,
                    initializedTimestampMs: Long,
                    initializationDurationMs: Long,
                ) {
                    Diag.noteDecoder(decoderName, initializationDurationMs)
                }

                override fun onVideoInputFormatChanged(
                    eventTime: AnalyticsListener.EventTime,
                    format: androidx.media3.common.Format,
                    decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?,
                ) {
                    Diag.noteFormat(
                        "${format.width}x${format.height} · ${format.sampleMimeType} · " +
                            "${format.frameRate.toInt()}fps · ${format.bitrate / 1000}kbps",
                    )
                }

                override fun onRenderedFirstFrame(
                    eventTime: AnalyticsListener.EventTime,
                    output: Any,
                    renderTimeMs: Long,
                ) {
                    Diag.markFirstFrame()
                }

                override fun onDroppedVideoFrames(
                    eventTime: AnalyticsListener.EventTime,
                    droppedFrames: Int,
                    elapsedMs: Long,
                ) {
                    Diag.noteDrop(droppedFrames, elapsedMs)
                }

                override fun onAudioUnderrun(
                    eventTime: AnalyticsListener.EventTime,
                    bufferSize: Int,
                    bufferSizeMs: Long,
                    elapsedSinceLastFeedMs: Long,
                ) {
                    Diag.noteAudioUnderrun()
                }

                override fun onBandwidthEstimate(
                    eventTime: AnalyticsListener.EventTime,
                    totalLoadTimeMs: Int,
                    totalBytesLoaded: Long,
                    bitrateEstimate: Long,
                ) {
                    if (bitrateEstimate > 0) Diag.noteBitrate((bitrateEstimate / 1000).toInt())
                }
            }
            // 电视盒子多半是百兆口 + 抖动大的 Wi-Fi：缓冲给"够起播"而不是"够稳"，
            // 起播慢是用户第一眼就能感知的失败，卡顿排在第二。
            val loadControl = DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                    12_000, // 最少缓冲
                    45_000, // 最多缓冲
                    800,    // 起播所需
                    1_600,  // 卡顿后重新起播所需
                )
                .build()
            val exo = ExoPlayer.Builder(context)
                .setMediaSourceFactory(DefaultMediaSourceFactory(dataSource))
                .setLoadControl(loadControl)
                .build()
                .apply {
                    setAudioAttributes(
                        androidx.media3.common.AudioAttributes.Builder()
                            .setUsage(C.USAGE_MEDIA)
                            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                            .build(),
                        true,
                    )
                    // 插拔耳机/蓝牙断开时暂停，而不是突然外放
                    setHandleAudioBecomingNoisy(true)
                    setSeekBackIncrementMs(10_000)
                    setSeekForwardIncrementMs(10_000)
                    // 电视端默认按最高可用档起播：慢机器上 ABR 往往先挑 184p，观感崩坏
                    trackSelectionParameters = trackSelectionParameters.buildUpon()
                        .setForceHighestSupportedBitrate(true)
                        .build()
                    val builder = MediaItem.Builder().setUri(candidate.url)
                    if (state.subtitles.isNotEmpty()) {
                        builder.setSubtitleConfigurations(
                            state.subtitles.map { track ->
                                MediaItem.SubtitleConfiguration.Builder(track.url.toUri())
                                    .setMimeType(track.mimeType)
                                    .setLanguage(track.language)
                                    .setLabel(track.label)
                                    .build()
                            },
                        )
                    }
                    // 分片源（B 站 durl 多段）按顺序串成一条播放队列；单段时就是一个普通 item
                    val pieces = candidate.segments
                    if (pieces.size > 1) {
                        setMediaItems(pieces.map { MediaItem.fromUri(it) }, 0, state.startPositionMs)
                    } else {
                        setMediaItem(builder.build(), state.startPositionMs)
                    }
                    prepare()
                    playWhenReady = true
                    addAnalyticsListener(analytics)
                    addListener(object : Player.Listener {
                        override fun onPlayerError(error: PlaybackException) {
                            vm.onFailure(error.toPlaybackFailure())
                        }

                        override fun onIsPlayingChanged(playing: Boolean) {
                            if (!playing && !playWhenReady) controlsVisible = true
                        }

                        override fun onPlaybackStateChanged(playbackState: Int) {
                            // 首页/我的 传来的续播点可能落在片尾（历史旧数据）：
                            // 一开就结束比从头播更糟，这里兜一次底
                            if (playbackState == Player.STATE_READY &&
                                duration > 0 &&
                                currentPosition >= duration - 5_000 &&
                                !ended
                            ) {
                                seekTo(0)
                            }
                            if (playbackState == Player.STATE_ENDED) {
                                // 播完按"看完了"落盘，而不是把片尾写成续播点
                                vm.markFinished(durationMs)
                                val next = vm.nextRequest()
                                if (next != null) {
                                    onPlayNext(next)
                                    return
                                }
                                ended = true
                                controlsVisible = true
                            }
                            buffering = playbackState == Player.STATE_BUFFERING
                            // 已经开始放过的位置再次进入缓冲，才算一次「卡顿」
                            if (playbackState == Player.STATE_BUFFERING && currentPosition > 1_000) {
                                if (bufferingSince == 0L) bufferingSince = System.currentTimeMillis()
                            } else if (playbackState == Player.STATE_READY && bufferingSince > 0) {
                                Diag.noteRebuffer(System.currentTimeMillis() - bufferingSince)
                                bufferingSince = 0L
                            }
                        }
                    })
                }
            exo.play()
            player = exo
            onDispose {
                exo.release()
                if (player === exo) player = null
            }
        }
    }

    LaunchedEffect(player) {
        var ticks = 0
        while (true) {
            delay(500)
            player?.let { exo ->
                positionMs = exo.currentPosition.coerceAtLeast(0)
                bufferedMs = exo.bufferedPosition
                if (exo.duration > 0) durationMs = exo.duration
                playWhenReady = exo.playWhenReady
                renderedHeight = exo.videoFormat?.height ?: renderedHeight
                buffering = exo.playbackState == Player.STATE_BUFFERING
                vm.updatePosition(positionMs)
                ticks++
                if (ticks % 20 == 0) vm.saveProgress(positionMs, durationMs)
            }
        }
    }

    val latestPosition by rememberUpdatedState(positionMs)
    val latestDuration by rememberUpdatedState(durationMs)
    DisposableEffect(Unit) {
        onDispose { vm.saveProgress(latestPosition, latestDuration) }
    }

    // 遥控器统一入口：所有按键先过这里，不依赖任何 Compose 焦点节点
    DisposableEffect(Unit) {
        val handler: (Int, Int) -> Boolean = handler@{ keyCode, action ->
            if (action != android.view.KeyEvent.ACTION_DOWN) {
                false
            } else {
                val current = actionsRef.value
                val entries = panelEntriesRef.value
                when (keyCode) {
                    android.view.KeyEvent.KEYCODE_MENU -> {
                        panel = null
                        controlsVisible = !controlsVisible
                        lastInteraction = System.currentTimeMillis()
                        true
                    }

                    android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                        togglePlay()
                        true
                    }

                    android.view.KeyEvent.KEYCODE_BACK -> {
                        when {
                            panel != null -> {
                                panel = null
                                true
                            }

                            controlsVisible -> {
                                controlsVisible = false
                                true
                            }

                            else -> false
                        }
                    }

                    android.view.KeyEvent.KEYCODE_DPAD_RIGHT ->
                        if (panel == null) {
                            seekBy(10_000)
                            true
                        } else {
                            true
                        }

                    android.view.KeyEvent.KEYCODE_DPAD_LEFT ->
                        if (panel != null) {
                            panel = null
                            true
                        } else {
                            seekBy(-10_000)
                            true
                        }

                    android.view.KeyEvent.KEYCODE_DPAD_DOWN ->
                        if (panel != null) {
                            panelIndex = (panelIndex + 1).coerceAtMost(entries.lastIndex.coerceAtLeast(0))
                            true
                        } else {
                            controlIndex = (controlIndex + 1).coerceAtMost(current.lastIndex.coerceAtLeast(0))
                            controlsVisible = true
                            lastInteraction = System.currentTimeMillis()
                            true
                        }

                    android.view.KeyEvent.KEYCODE_DPAD_UP ->
                        if (panel != null) {
                            panelIndex = (panelIndex - 1).coerceAtLeast(0)
                            true
                        } else {
                            controlIndex = (controlIndex - 1).coerceAtLeast(0)
                            controlsVisible = true
                            lastInteraction = System.currentTimeMillis()
                            true
                        }

                    android.view.KeyEvent.KEYCODE_DPAD_CENTER,
                    android.view.KeyEvent.KEYCODE_ENTER ->
                        if (!controlsVisible) {
                            togglePlay()
                            true
                        } else if (panel != null) {
                            entries.getOrNull(panelIndex)?.onPick()
                            true
                        } else {
                            current.getOrNull(controlIndex)?.onClick()
                            true
                        }

                    else -> false
                }
            }
        }
        TvKeyBus.handler = handler
        onDispose { if (TvKeyBus.handler === handler) TvKeyBus.handler = null }
    }

    // 只在「正在播放 + 没有面板 + 5 秒无操作」时自动收起控制条
    LaunchedEffect(controlsVisible, playWhenReady, panel) {
        if (controlsVisible && panel == null && playWhenReady) {
            delay(5_000)
            if (System.currentTimeMillis() - lastInteraction >= 4_500) controlsVisible = false
        }
    }

    // 播放中：2.6s 后自动收起；暂停中：一直留着，方便逐帧定位
    LaunchedEffect(hudKey, playWhenReady) {
        if (hudText != null && playWhenReady) {
            delay(2600)
            hudText = null
        }
    }

    LaunchedEffect(panel) {
        if (panel != null) {
            val current = panelEntries.indexOfFirst { it.selected }
            panelIndex = if (current >= 0) current else 0
        }
    }

    BackHandler {
        when {
            panel != null -> panel = null
            controlsVisible -> controlsVisible = false
            else -> saveAndExit()
        }
    }

    // 触屏手势：这个 APK 也能装手机。遥控器走 TvKeyBus，触摸走这里，互不干扰。
    var dragAccum by remember { mutableFloatStateOf(0f) }
    var dragStartPosition by remember { mutableLongStateOf(0L) }
    val gestureModifier = Modifier
        .pointerInput(Unit) {
            detectTapGestures(
                onTap = {
                    controlsVisible = !controlsVisible
                    lastInteraction = System.currentTimeMillis()
                },
                onDoubleTap = { togglePlay() },
            )
        }
        .pointerInput(Unit) {
            detectHorizontalDragGestures(
                onDragStart = {
                    dragAccum = 0f
                    dragStartPosition = positionMs
                },
                onHorizontalDrag = { change, amount ->
                    change.consume()
                    dragAccum += amount
                    // 横扫整个屏幕宽 = 前后各 2 分钟，和电视端"连按快进"一个量级
                    val deltaMs = PlayerMath.dragSeekMs(dragAccum, size.width.toFloat())
                    hudDelta = (deltaMs / 1000).toInt()
                    hudLastText = "${formatTime((dragStartPosition + deltaMs).coerceAtLeast(0))}  /  ${if (durationMs > 0) formatTime(durationMs) else "--:--"}"
                    hudText = hudLastText
                    hudKey++
                    lastInteraction = System.currentTimeMillis()
                },
                onDragEnd = {
                    if (dragAccum != 0f) {
                        val deltaMs = PlayerMath.dragSeekMs(dragAccum, size.width.toFloat())
                        seekTo(PlayerMath.seekTarget(dragStartPosition, deltaMs, durationMs))
                    }
                    dragAccum = 0f
                },
                onDragCancel = { dragAccum = 0f },
            )
        }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .then(gestureModifier),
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
                }
            },
            update = { view ->
                view.player = player
                view.resizeMode = ASPECT_MODES[aspectIndex]
            },
            modifier = Modifier.fillMaxSize(),
        )

        val customSubtitle = state.subtitleDocuments.getOrNull(customSubtitleIndex)
        if (customSubtitle != null && state.error == null) {
            SubtitleLayer(
                document = customSubtitle,
                positionProvider = { player?.currentPosition ?: 0L },
            )
        }

        // 弹幕叠在画面之上、控制层之下：开控制条时它不该被挡住，也不该挡住按钮
        if (state.danmakuEnabled && state.danmaku.isNotEmpty() && state.error == null) {
            DanmakuLayer(
                comments = state.danmaku,
                positionProvider = { player?.currentPosition ?: 0L },
                fontScale = state.danmakuFontScale,
                opacity = state.danmakuOpacity,
                areaRatio = state.danmakuAreaRatio,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 24.dp, vertical = 12.dp),
            )
        }

        if (state.loading) LoadingPane(label = "正在解析播放地址…")

        if (buffering && !state.loading && state.error == null && hudText == null) {
            CircularProgressIndicator(
                color = WeftColors.Accent,
                strokeWidth = 3.dp,
                modifier = Modifier.align(Alignment.Center).size(44.dp),
            )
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
                        text = "播放结束",
                        color = WeftColors.TextPrimary,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        WeftButton(
                            text = "重新播放",
                            icon = Icons.Rounded.Refresh,
                            onClick = {
                                ended = false
                                seekTo(0)
                                player?.play()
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

        // 顶部信息条与底部控制条分别滑入/滑出，比整块淡入更有层次
        Column(Modifier.fillMaxSize()) {
            AnimatedVisibility(
                visible = controlsVisible && state.error == null,
                enter = fadeIn() + slideInVertically { -it / 4 },
                exit = fadeOut() + slideOutVertically { -it / 4 },
            ) {
                TopBar(
                    title = state.title.ifBlank { request.title },
                    qualityLabel = qualityText,
                    isLive = state.isLive,
                    onExit = { saveAndExit() },
                )
            }

            Spacer(Modifier.weight(1f))

            AnimatedVisibility(
                visible = controlsVisible && state.error == null,
                enter = fadeIn() + slideInVertically { it / 4 },
                exit = fadeOut() + slideOutVertically { it / 4 },
            ) {
                BottomBar(
                    actions = actions,
                    selectedIndex = controlIndex,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    bufferedMs = bufferedMs,
                    live = state.isLive,
                )
            }
        }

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
                        text = "${if (hudDelta >= 0) "+" else ""}$hudDelta 秒",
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
            )
        }

    }
}

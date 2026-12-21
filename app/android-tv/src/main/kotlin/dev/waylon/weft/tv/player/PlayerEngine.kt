package dev.waylon.weft.tv.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.common.MimeTypes
import dev.waylon.weft.core.model.Container
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.core.net.toUri
import dev.waylon.weft.core.model.PlaybackCandidate
import dev.waylon.weft.core.model.SubtitleTrack
import dev.waylon.weft.core.network.WeftHttp
import dev.waylon.weft.core.playback.PlaybackFailure
import dev.waylon.weft.tv.diag.Diag
import kotlinx.coroutines.delay

/**
 * 播放引擎：把 ExoPlayer 的创建、数据源、监听器、缓冲与重缓冲统计全关在这里。
 *
 * 从 [PlayerScreen] 里搬出来的原因：这一块是纯基础设施，和"控制条长什么样"毫无关系，
 * 混在一起时页面文件接近 1000 行，改任何一个开关都得在播放器装配代码里找位置。
 *
 * 界面通过回调拿信息，引擎不反向读页面的状态：
 * - [onPlayer] 播放器实例变化（新实例 / 释放）
 * - [onTick] 每 500ms 一次，页面据此刷新进度条与按钮态
 * - [onPlaybackState] 播放状态变化（缓冲中 / 就绪）
 * - [onPausedWhileReady] 用户按了暂停且当前是就绪态
 * - [onError] 播放失败，交给页面的会话状态机决定下一步
 * - [onEnded] 播完；连播还是结束面板由页面决定
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun PlayerEngine(
    candidate: PlaybackCandidate?,
    loading: Boolean,
    subtitles: List<SubtitleTrack>,
    startPositionMs: Long,
    isLive: Boolean = false,
    title: String,
    restartKey: Any,
    endedState: () -> Boolean,
    onPlayer: (ExoPlayer?) -> Unit,
    onTick: (ExoPlayer) -> Unit,
    onPlaybackState: (Int) -> Unit,
    onPausedWhileReady: () -> Unit,
    onFirstFrame: () -> Unit = {},
    onError: (PlaybackFailure) -> Unit,
    onEnded: () -> Unit,
) {
    val context = LocalContext.current
    val latestEnded = rememberUpdatedState(endedState)
    val latestOnTick = rememberUpdatedState(onTick)
    val latestOnFirstFrame = rememberUpdatedState(onFirstFrame)

    // 当前 player 的引用，供 500ms 轮询使用
    val currentPlayer = remember { arrayOfNulls<ExoPlayer>(1) }

    DisposableEffect(restartKey) {
        if (candidate == null || loading) {
            onDispose { }
        } else {
            // 远程走 OkHttp（带 Referer/UA），本地缓存文件交给 FileDataSource：
            // 只用 OkHttpDataSource 时 file:// 会被当成畸形 URL 直接抛 Malformed URL。
            val dataSource = DefaultDataSource.Factory(
                context,
                OkHttpDataSource.Factory(StreamingClient.INSTANCE)
                    .setDefaultRequestProperties(candidate.headers)
                    .setUserAgent(WeftHttp.USER_AGENT),
            )
            Diag.beginSession(title)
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
                    latestOnFirstFrame.value()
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
                    // 显式声明容器类型：直播地址常带 query 参数，靠后缀推断一旦失手，
                    // Media3 会拿 ProgressiveExtractor 去啃 m3u8，报的错和真实原因毫无关系
                    val builder = MediaItem.Builder()
                        .setUri(candidate.url)
                        .apply {
                            when (candidate.container) {
                                Container.HLS -> setMimeType(MimeTypes.APPLICATION_M3U8)
                                Container.DASH -> setMimeType(MimeTypes.APPLICATION_MPD)
                                // 渐进式交给后缀推断：别的源可能是 flv / webm，硬写 mp4 反而会错
                                Container.PROGRESSIVE -> Unit
                            }
                        }
                    if (subtitles.isNotEmpty()) {
                        builder.setSubtitleConfigurations(
                            subtitles.map { track ->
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
                    // 直播永远从"现在"开始：任何残留进度都没有意义
                    val startMs = if (isLive) 0L else startPositionMs
                    if (pieces.size > 1) {
                        setMediaItems(pieces.map { MediaItem.fromUri(it) }, 0, startMs)
                    } else {
                        setMediaItem(builder.build(), startMs)
                    }
                    prepare()
                    playWhenReady = true
                    addAnalyticsListener(analytics)
                    addListener(object : Player.Listener {
                        override fun onPlayerError(error: PlaybackException) {
                            onError(error.toPlaybackFailure())
                        }

                        override fun onIsPlayingChanged(playing: Boolean) {
                            if (!playing && !playWhenReady) onPausedWhileReady()
                        }

                        override fun onPlaybackStateChanged(playbackState: Int) {
                            // 首页/我的 传来的续播点可能落在片尾（历史旧数据）：
                            // 一开就结束比从头播更糟，这里兜一次底
                            if (!isLive && playbackState == Player.STATE_READY &&
                                duration > 0 &&
                                currentPosition >= duration - 5_000 &&
                                !endedState()
                            ) {
                                seekTo(0)
                            }
                            if (playbackState == Player.STATE_ENDED) {
                                // 播完按"看完了"落盘，而不是把片尾写成续播点
                                onEnded()
                                // 结束后的落点（连播 / 结束面板）由页面决定，引擎不猜
                                onPlaybackState(playbackState)
                            }
                            onPlaybackState(playbackState)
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
            currentPlayer[0] = exo
            onPlayer(exo)
            onDispose {
                if (currentPlayer[0] === exo) currentPlayer[0] = null
                exo.release()
                onPlayer(null)
            }
        }
    }


    // 500ms 轮询：进度、缓冲、时长、解码分辨率都从这里喂给页面。
    // 轮询本身不带业务判断——"每 20 次落一次盘"这类节奏属于页面，不属于引擎。
    LaunchedEffect(restartKey) {
        while (true) {
            delay(500)
            currentPlayer[0]?.let { exo -> latestOnTick.value(exo) }
        }
    }
}

internal fun PlaybackException.toPlaybackFailure(): PlaybackFailure = when (errorCode) {
    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
    -> PlaybackFailure.CODEC_UNSUPPORTED

    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
    PlaybackException.ERROR_CODE_TIMEOUT,
    -> PlaybackFailure.NETWORK

    PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
    PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
    -> PlaybackFailure.HTTP_CLIENT_ERROR

    PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
    PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
    -> PlaybackFailure.SOURCE_UNSUPPORTED

    else -> PlaybackFailure.UNKNOWN
}

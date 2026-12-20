// media3 的 UnstableApi 在 Kotlin 里要声明 androidx.annotation.OptIn（lint 只认这个），
// kotlin.OptIn 不被识别——这也是这个文件之前一直飘着 30 多个 lint error 的原因。
@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
package dev.waylon.weft.tv.player
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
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
import dev.waylon.weft.core.playback.PlayerMath
import dev.waylon.weft.tv.di.PlayerRequest
import dev.waylon.weft.tv.diag.Diag
import dev.waylon.weft.tv.di.koinGet
import dev.waylon.weft.core.playback.HotMoment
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

internal val SPEED_OPTIONS = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)
internal val ASPECT_LABELS = listOf("适应", "拉伸", "裁切")
internal val ASPECT_MODES = listOf(
    AspectRatioFrameLayout.RESIZE_MODE_FIT,
    AspectRatioFrameLayout.RESIZE_MODE_FILL,
    AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
)

internal enum class Panel { Quality, Speed, Subtitle, Aspect, Danmaku }

/** 控制条上的一个动作。选中态由应用自己维护的索引驱动，不依赖系统焦点。 */
internal class OsdAction(
    val icon: ImageVector,
    val label: String,
    val primary: Boolean = false,
    // 右侧「设定类」动作（清晰度/倍速/字幕/画面/弹幕/退出）。
    // 和左侧「播放类」分开排在两端：一排七个等距按钮挤成一条，像工具栏而不是播放器。
    val trailing: Boolean = false,
    val onClick: () -> Unit,
)

internal val DANMAKU_FONT_OPTIONS = listOf("小" to 0.8f, "标准" to 1f, "大" to 1.3f)
internal val DANMAKU_OPACITY_OPTIONS = listOf("100%" to 1f, "70%" to 0.7f, "40%" to 0.4f)
internal val DANMAKU_AREA_OPTIONS = listOf("半屏" to 0.35f, "标准" to 0.62f, "全屏" to 1f)

internal class PanelEntry(
    val label: String,
    val selected: Boolean,
    val onPick: () -> Unit,
)


@Composable
internal fun TopBar(
    title: String,
    qualityLabel: String,
    isLive: Boolean,
    onExit: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = 0.55f),
                    1f to Color.Transparent,
                ),
            )
            .padding(start = 40.dp, end = 48.dp, top = 26.dp, bottom = 34.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        FocusableSurface(
            onClick = onExit,
            modifier = Modifier.size(48.dp),
            shape = RoundedCornerShape(50),
            focusScale = 1.08f,
            glow = false,
            focusBorderColor = Color.White,
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.45f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.ArrowBack,
                    contentDescription = "返回",
                    tint = WeftColors.TextPrimary,
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        // 标题承载在一枚玻璃胶囊里，画面再亮也不会糊字
        GlassPanel(shape = RoundedCornerShape(50), tint = Color(0x99080A0E)) {
            Row(
                modifier = Modifier.padding(horizontal = 22.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // 标题为空时不画那根分隔线：只剩「| 720p」比什么都不显示更难看
                if (title.isNotBlank()) {
                    Text(
                        text = title,
                        style = WeftType.Title.copy(fontSize = 20.sp),
                        color = WeftColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 720.dp),
                    )
                    Box(
                        Modifier
                            .width(1.dp)
                            .height(16.dp)
                            .background(Color.White.copy(alpha = 0.16f)),
                    )
                }
                Text(
                    text = qualityLabel,
                    style = WeftType.Mono.copy(fontSize = 12.sp, letterSpacing = 0.8.sp),
                    color = WeftColors.Accent,
                )
                if (isLive) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(
                            Modifier
                                .size(5.dp)
                                .clip(RoundedCornerShape(50))
                                .background(WeftColors.Danger),
                        )
                        Text(
                            text = "LIVE",
                            style = WeftType.Mono.copy(fontSize = 11.sp, letterSpacing = 1.2.sp),
                            color = WeftColors.Danger,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.weight(1f))
    }
}

/** 首帧之后的缓冲提示：一枚小胶囊，不遮挡画面中心。 */
@Composable
internal fun BufferingPill(modifier: Modifier = Modifier) {
    val pulse = rememberInfiniteTransition(label = "buffering")
    val dotAlpha by pulse.animateFloat(
        initialValue = 0.30f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(680), RepeatMode.Reverse),
        label = "bufferingDot",
    )
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(Color(0xCC0B0E13))
            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(50))
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Box(
            Modifier
                .size(6.dp)
                .clip(RoundedCornerShape(50))
                .background(WeftColors.Accent.copy(alpha = dotAlpha)),
        )
        Text(
            text = "缓冲中",
            style = WeftType.Mono.copy(fontSize = 12.sp, letterSpacing = 1.2.sp),
            color = Color.White.copy(alpha = 0.72f),
        )
    }
}

@Composable
internal fun BottomBar(
    actions: List<OsdAction>,
    selectedIndex: Int,
    positionMs: Long,
    durationMs: Long,
    bufferedMs: Long,
    live: Boolean,
    hotMoments: List<HotMoment> = emptyList(),
    onJumpTo: (Long) -> Unit = {},
    onSeek: ((Long) -> Unit)? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    0.26f to Color.Black.copy(alpha = 0.45f),
                    0.62f to Color.Black.copy(alpha = 0.82f),
                    1f to Color.Black.copy(alpha = 0.97f),
                ),
            )
            .padding(start = 48.dp, end = 48.dp, top = 40.dp, bottom = 38.dp),
    ) {
        // 高能时刻：进度条上方一行，按下去直接跳到那一刻。
        // 长录播用遥控器拖进度条是折磨，这一行是"从哪开始看"的答案。
        if (!live && hotMoments.isNotEmpty()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "高能 · 弹幕最密的三处",
                    style = WeftType.Mono.copy(fontSize = 11.sp, letterSpacing = 1.2.sp),
                    color = WeftColors.Accent,
                )
                hotMoments.forEach { moment ->
                    FocusableSurface(
                        onClick = { onJumpTo(moment.startMs) },
                        modifier = Modifier.height(34.dp),
                        shape = RoundedCornerShape(50),
                        focusScale = 1.06f,
                        glow = false,
                        focusBorderColor = Color.White,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxHeight()
                                .background(Color.White.copy(alpha = 0.10f))
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = formatTime(moment.startMs),
                                style = WeftType.Mono.copy(fontSize = 12.sp),
                                color = WeftColors.TextPrimary,
                            )
                            Text(
                                text = "${moment.count}",
                                style = WeftType.Mono.copy(fontSize = 11.sp),
                                color = Color.White.copy(alpha = 0.55f),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = formatTime(positionMs),
                style = WeftType.Mono.copy(fontSize = 14.sp),
                color = Color.White.copy(alpha = 0.92f),
                maxLines = 1,
                softWrap = false,
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 18.dp),
            ) {
                ProgressBar(
                    positionMs = positionMs,
                    durationMs = durationMs,
                    bufferedMs = bufferedMs,
                    live = live,
                    onSeek = onSeek,
                )
            }
            Text(
                text = if (live) "直播" else formatTime(durationMs),
                style = WeftType.Mono.copy(fontSize = 14.sp),
                color = if (live) WeftColors.Danger else Color.White.copy(alpha = 0.72f),
                maxLines = 1,
                softWrap = false,
            )
        }
        Spacer(Modifier.height(18.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            actions.forEachIndexed { index, action ->
                if (action.trailing) return@forEachIndexed
                ControlButton(
                    icon = action.icon,
                    label = action.label,
                    primary = action.primary,
                    selected = index == selectedIndex,
                    onClick = action.onClick,
                )
            }
            Spacer(Modifier.weight(1f))
            actions.forEachIndexed { index, action ->
                if (!action.trailing) return@forEachIndexed
                ControlButton(
                    icon = action.icon,
                    label = action.label,
                    primary = action.primary,
                    selected = index == selectedIndex,
                    onClick = action.onClick,
                )
            }
        }
    }
}

@Composable
internal fun PanelOverlay(
    panel: Panel,
    entries: List<PanelEntry>,
    selectedIndex: Int,
    touch: Boolean = false,
    onDismiss: () -> Unit = {},
) {
    val visibleState = remember { MutableTransitionState(false).apply { targetState = true } }

    AnimatedVisibility(
        visibleState = visibleState,
        enter = slideInHorizontally(initialOffsetX = { it / 2 }) + fadeIn(),
        exit = slideOutHorizontally(targetOffsetX = { it / 2 }) + fadeOut(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.35f))
                // 手指点面板外面应该是"关掉"，而不是像遥控器那样只能按返回键
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        ) {
            GlassPanel(
                modifier = Modifier
                    // 遥控器从右侧推入，面板贴右更像抽屉；手指操作时居中最省事，
                    // 贴右上角在手机横屏上会顶到标题栏，看起来像浮窗糊在界面上。
                    .align(if (touch) Alignment.Center else Alignment.CenterEnd)
                    .padding(
                        end = if (touch) 0.dp else 48.dp,
                        bottom = if (touch) 0.dp else 132.dp,
                    )
                    .width(if (touch) 440.dp else 380.dp),
                tint = Color(0xE60A0D12),
            ) {
                Column(Modifier.padding(24.dp)) {
                    Text(
                        text = when (panel) {
                            Panel.Quality -> "QUALITY"
                            Panel.Speed -> "SPEED"
                            Panel.Subtitle -> "SUBTITLE"
                            Panel.Aspect -> "ASPECT"
                            Panel.Danmaku -> "DANMAKU"
                        },
                        style = WeftType.Mono.copy(fontSize = 10.sp, letterSpacing = 2.2.sp),
                        color = WeftColors.Accent,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = when (panel) {
                            Panel.Quality -> "清晰度"
                            Panel.Speed -> "播放倍速"
                            Panel.Subtitle -> "字幕"
                            Panel.Aspect -> "画面比例"
                            Panel.Danmaku -> "弹幕样式"
                        },
                        style = WeftType.Headline.copy(fontSize = 26.sp),
                        color = WeftColors.TextPrimary,
                    )
                    Spacer(Modifier.height(18.dp))

                    entries.forEachIndexed { index, entry ->
                        val picked = index == selectedIndex
                        FocusableSurface(
                            onClick = entry.onPick,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .padding(bottom = 6.dp),
                            shape = RoundedCornerShape(12.dp),
                            focusScale = 1.02f,
                            glow = false,
                            focusBorderColor = Color.White,
                            // 触摸态下"选中"用左侧竖条 + 对勾表达就够了；
                            // 再套一圈白描边会跟遥控器焦点混成一回事（真机截图里那圈白框很扎眼）
                            forceFocused = picked && !touch,
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(
                                        if (picked) Color.White.copy(alpha = 0.06f) else Color.Transparent,
                                    )
                                    .padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(
                                    Modifier
                                        .width(2.dp)
                                        .height(if (picked) 22.dp else 8.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(
                                            if (picked) WeftColors.Accent else Color.White.copy(alpha = 0.12f),
                                        ),
                                )
                                Text(
                                    text = entry.label,
                                    style = WeftType.Label.copy(fontSize = 16.sp),
                                    color = if (entry.selected) WeftColors.Accent else WeftColors.TextPrimary,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (entry.selected) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = WeftColors.Accent,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = if (touch) "点一下选择 · 点空白处关闭" else "确认键选择 · 返回键关闭",
                        style = WeftType.Mono.copy(fontSize = 11.sp),
                        color = WeftColors.TextDisabled,
                    )
                }
            }
        }
    }
}

@Composable
internal fun ProgressBar(
    positionMs: Long,
    durationMs: Long,
    bufferedMs: Long,
    live: Boolean,
    onSeek: ((Long) -> Unit)? = null,
) {
    val fraction = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val bufferedFraction = if (durationMs > 0) (bufferedMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val animatedFraction by animateFloatAsState(
        targetValue = fraction,
        animationSpec = tween(280),
        label = "progress",
    )
    val trackColor = Color.White.copy(alpha = 0.26f)

    // 触摸屏上进度条是"唯一的定位手段"（遥控器可以按左右键），必须能拖、能点。
    // 拖动期间用 dragFraction 顶替动画值，松手才真正 seek —— 否则每一帧都在跳，
    // 解码器会被 seek 淹没，画面卡住不动。
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    val seekable = onSeek != null && durationMs > 0 && !live
    val shownFraction = dragFraction ?: animatedFraction
    val dragging = dragFraction != null
    // 触摸命中区比视觉轨道高得多：18dp 的轨道用手指点不中，这里给到 34dp
    val hitHeight = if (seekable) 34.dp else 18.dp
    val barHeight = if (dragging) 6.dp else 4.dp

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(hitHeight)
            .then(
                if (!seekable) Modifier else Modifier
                    .pointerInput(durationMs) {
                        detectTapGestures { offset ->
                            val f = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                            onSeek?.invoke((f * durationMs).toLong())
                        }
                    }
                    .pointerInput(durationMs) {
                        detectDragGestures(
                            onDragStart = { offset ->
                                dragFraction = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                            },
                            onDrag = { change, _ ->
                                change.consume()
                                dragFraction = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                            },
                            onDragEnd = {
                                dragFraction?.let { f -> onSeek?.invoke((f * durationMs).toLong()) }
                                dragFraction = null
                            },
                            onDragCancel = { dragFraction = null },
                        )
                    },
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(barHeight)
                .clip(RoundedCornerShape(50))
                .background(trackColor),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth(bufferedFraction)
                .height(barHeight)
                .clip(RoundedCornerShape(50))
                .background(Color.White.copy(alpha = 0.40f)),
        )
        if (shownFraction > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(shownFraction)
                    .height(barHeight)
                    .clip(RoundedCornerShape(50))
                    .background(
                        if (live) {
                            Brush.horizontalGradient(listOf(WeftColors.Danger, WeftColors.Danger))
                        } else {
                            Brush.horizontalGradient(listOf(WeftColors.AccentDeep, WeftColors.Accent))
                        },
                    ),
            )
        }
        // 拖动时把「已播部分」的尾巴收起来，避免缩略图的圆点跟着缩略图宽度抖动
        if (shownFraction > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(shownFraction)
                    .height(hitHeight),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Box(
                    Modifier
                        .size(if (dragging) 19.dp else 15.dp)
                        .drawBehind {
                            drawCircle(
                                brush = Brush.radialGradient(
                                    listOf(WeftColors.Accent.copy(alpha = 0.55f), Color.Transparent),
                                ),
                                radius = size.minDimension,
                            )
                        }
                        .clip(RoundedCornerShape(50))
                        .background(Color.White),
                )
            }
        }
        // 拖动中的时间气泡：手指挡住轨道，时间得抬到上面去
        dragFraction?.let { f ->
            Box(
                modifier = Modifier
                    .fillMaxWidth(f)
                    .height(hitHeight),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Box(
                    modifier = Modifier
                        .offset(x = 22.dp, y = (-30).dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color(0xF20B0E13))
                        .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(50))
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                ) {
                    Text(
                        text = formatTime((f * durationMs).toLong()),
                        style = WeftType.Mono.copy(fontSize = 14.sp),
                        color = Color.White,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

@Composable
internal fun ControlButton(
    icon: ImageVector,
    label: String,
    primary: Boolean = false,
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(50)
    // 手机（密度被压到 0.78）上 50dp 的按钮只剩 39dp，手指按不稳；给到 58dp 回到 45dp。
    val btnHeight = if (dev.waylon.weft.tv.ui.LocalUiScale.current < 0.95f) 58.dp else 50.dp
    val bg = if (primary) WeftColors.Accent else Color.White.copy(alpha = 0.10f)
    val fg = if (primary) WeftColors.Void else WeftColors.TextPrimary

    FocusableSurface(
        onClick = onClick,
        modifier = Modifier.height(btnHeight),
        shape = shape,
        focusScale = 1.05f,
        glow = false,
        focusBorderColor = if (primary) Color.White else WeftColors.Accent,
        forceFocused = selected,
    ) {
        Row(
            modifier = Modifier
                .clip(shape)
                .background(bg)
                .padding(horizontal = 18.dp)
                .height(btnHeight),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = fg,
                modifier = Modifier.size(19.dp),
            )
            Text(
                text = label,
                style = WeftType.Label.copy(fontSize = 15.sp, letterSpacing = 0.2.sp),
                color = fg,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

internal fun formatTime(ms: Long): String = PlayerMath.formatTime(ms)

internal fun formatSpeed(speed: Float): String =
    if (speed == speed.toInt().toFloat()) "${speed.toInt()}x" else "${speed}x"

// 触屏手势层。遥控器走 TvKeyBus（见 PlayerScreen 里的 handler），触摸走这里，两条路互不干扰。
// 这个文件只关心"手指怎么动"，不持有任何播放器状态——需要什么就问 [GestureHost] 要。
package dev.waylon.weft.tv.player

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.media3.exoplayer.ExoPlayer
import dev.waylon.weft.core.playback.PlayerMath
import dev.waylon.weft.tv.diag.Diag
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 手势层要用到的全部"外部能力"。屏幕侧每次重组都会给出新的 lambda，所以整包塞进
 * rememberUpdatedState——不然 pointerInput(Unit) 会永远握着第一次组合时那几个闭包。
 */
internal class GestureHost(
    val player: () -> ExoPlayer?,
    val positionMs: () -> Long,
    val durationMs: () -> Long,
    val speed: () -> Float,
    /** 可寻址 / 可变速（点播 true，直播无回看 false）；快进、拖进度、长按加速统一据此门控。 */
    val seekable: () -> Boolean,
    val controlsVisible: () -> Boolean,
    val onControlsVisible: (Boolean) -> Unit,
    val onInteraction: () -> Unit,
    val onSeekBy: (Long) -> Unit,
    val onSeekTo: (Long) -> Unit,
    val onTogglePlay: () -> Unit,
    val onExit: () -> Unit,
    val onHud: (headline: String, detail: String, delta: Int) -> Unit,
    val onHudClear: () -> Unit,
)

/**
 * 全屏触摸手势：
 * 单击唤控制条、双击左/中/右（退 10s / 暂停 / 进 10s）、横划拖进度、
 * 竖划左半屏调亮度、右半屏调音量、左侧边缘右划返回、长按 2 倍速。
 *
 * 所有手势必须挂在**同一个** Box 上。Compose 只把触摸投递给命中路径上最上面那一支，
 * 两个全屏 Box 叠在一起时，上面那层会独占全部事件，下面那层永远收不到——
 * 以前长按加速单独占一层，结果点击、双击、竖划、长按全部失效。
 */
@Composable
internal fun rememberPlayerGestures(host: GestureHost): Modifier {
    val context = LocalContext.current
    val touchControls = remember(context) { TouchMediaControls(context) }
    val live by rememberUpdatedState(host)
    // 一次拖动只认一个方向：先动的是横还是竖，之后不再改。
    // 否则手指斜着划会把"调音量"和"调进度"同时改掉，两个 HUD 互相打架。
    var dragAxis by remember { mutableIntStateOf(0) }
    var dragAccum by remember { mutableFloatStateOf(0f) }
    var dragStartPosition by remember { mutableLongStateOf(0L) }
    var vertAccum by remember { mutableFloatStateOf(0f) }
    var vertStart by remember { mutableFloatStateOf(0f) }
    var vertIsVolume by remember { mutableStateOf(false) }
    // 底栏展开时，落在底栏那块区域的横拖属于「拖进度条」，不该再触发视频层的横扫快进：
    // 实测两者同时生效，手指按在轨道上滑动，画面却在跳「+53 秒」，进度条纹丝不动。
    var dragInBottomBar by remember { mutableStateOf(false) }
    // 从最左边（8% 宽以内）向右划 = 返回上一页。手机上这是肌肉记忆，
    // 也解决了"左上角小圆钮在大屏手机上不好点"的问题。
    var dragFromLeftEdge by remember { mutableStateOf(false) }
    // 长按手势的 key：取当前倍速（组合期读一次，倍速变了这一支才重挂）
    val currentSpeed = host.speed()

    return Modifier
        .pointerInput(Unit) {
            detectTapGestures(
                onTap = {
                    val next = !live.controlsVisible()
                    // 真机上"点一下没反应"时，先分清是没收到这次点击、还是收到了但没人响应。
                    Diag.log("player", "tap -> controls=$next")
                    live.onControlsVisible(next)
                    live.onInteraction()
                },
                onDoubleTap = { at ->
                    // 手机上没人会去够底部的「10 秒」按钮：左三分之一双击退、右三分之一双击进，
                    // 中间双击暂停。电视端仍可用遥控器方向键，两条路径互不影响。
                    val width = size.width.toFloat()
                    val edge = width * DOUBLE_TAP_ZONE
                    when {
                        // 直播没有可快进的历史位置：左右热区退化为播放/暂停，不发无效 seek。
                        at.x < edge && live.seekable() -> live.onSeekBy(-DOUBLE_TAP_SEEK_MS)
                        at.x > width - edge && live.seekable() -> live.onSeekBy(DOUBLE_TAP_SEEK_MS)
                        else -> live.onTogglePlay()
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
                    dragStartPosition = live.positionMs()
                    vertIsVolume = offset.x > size.width / 2f
                    vertStart = if (vertIsVolume) {
                        touchControls.volumeFraction()
                    } else {
                        touchControls.brightness()
                    }
                    // 底栏高度约 190dp（进度条 + 一行按钮 + 内边距），留 200dp 的保守边界
                    dragInBottomBar = live.controlsVisible() && offset.y > size.height - 200.dp.toPx()
                    dragFromLeftEdge = offset.x < size.width * 0.08f
                },
                onDrag = { change, amount ->
                    if (dragInBottomBar) return@detectDragGestures
                    if (dragAxis == 0) {
                        val horizontal = abs(amount.x) > abs(amount.y)
                        if (abs(amount.x) + abs(amount.y) > 4f) dragAxis = if (horizontal) 1 else 2
                    }
                    change.consume()
                    val duration = live.durationMs()
                    when (dragAxis) {
                        1 -> {
                            // dragAccum 仍要累加：左边缘右划返回也依赖它；进度预览只在可寻址时给出。
                            dragAccum += amount.x
                            if (live.seekable()) {
                                val deltaMs = PlayerMath.dragSeekMs(dragAccum, size.width.toFloat(), duration)
                                val hudTarget = PlayerMath.seekTarget(dragStartPosition, deltaMs, duration)
                                live.onHud(
                                    seekHeadline(deltaMs),
                                    formatRange(hudTarget, duration),
                                    (deltaMs / 1000).toInt(),
                                )
                            }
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
                            live.onHud("$percent%", if (vertIsVolume) "音量" else "亮度", 0)
                        }
                    }
                    live.onInteraction()
                },
                onDragEnd = {
                    if (dragFromLeftEdge && dragAxis == 1 && dragAccum > size.width * 0.12f) {
                        dragFromLeftEdge = false
                        dragAccum = 0f
                        dragAxis = 0
                        live.onExit()
                        return@detectDragGestures
                    }
                    dragFromLeftEdge = false
                    if (dragInBottomBar) {
                        dragInBottomBar = false
                        dragAccum = 0f
                        dragAxis = 0
                        return@detectDragGestures
                    }
                    if (dragAxis == 1 && dragAccum != 0f && live.seekable()) {
                        val duration = live.durationMs()
                        val deltaMs = PlayerMath.dragSeekMs(dragAccum, size.width.toFloat(), duration)
                        live.onSeekTo(PlayerMath.seekTarget(dragStartPosition, deltaMs, duration))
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
        // 长按画面 = 临时 2 倍速，松手回到用户自己选的倍速。
        // key 里带上倍速：倍速一变就重新挂，否则松手恢复的是"上一次长按前的倍速"。
        .pointerInput(currentSpeed) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val longPress = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                longPress.consume()
                // 直播不支持变速：长按不触发加速，也不收起控制条。
                if (!live.seekable()) return@awaitEachGesture
                live.player()?.setPlaybackSpeed(LONG_PRESS_SPEED)
                live.onHud("加速播放", "${formatSpeed(LONG_PRESS_SPEED)} · 松手恢复", 0)
                live.onControlsVisible(false)
                waitForUpOrCancellation()
                live.player()?.setPlaybackSpeed(live.speed())
                live.onHudClear()
            }
        }
}

/** 拖动进度时的左侧大字：`+53 秒` / `-12 秒`。 */
private fun seekHeadline(deltaMs: Long): String {
    val seconds = (deltaMs / 1000).toInt()
    return "${if (seconds >= 0) "+" else ""}$seconds 秒"
}

/** 双击快进的左右热区占屏宽比例。 */
private const val DOUBLE_TAP_ZONE = 0.32f

/** 双击一次进退的毫秒数，和遥控器「左右键」同量级。 */
private const val DOUBLE_TAP_SEEK_MS = 10_000L

/** 长按画面时的临时倍速。松手回到用户自己选的倍速。 */
private const val LONG_PRESS_SPEED = 2f

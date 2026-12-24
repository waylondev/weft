// 视频表面：media3 的 PlayerView 包进 Compose。装配细节全在这里，播放页本体只看得到
// 「一块填满的 Surface」。
@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package dev.waylon.weft.tv.player

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView

/**
 * @param player 为 null 时是纯黑底——解析地址的那几秒不该露出上一个视频的最后一帧。
 * @param aspectIndex 0 适应 / 1 拉伸 / 2 裁切，见 [ASPECT_MODES]。
 */
@Composable
internal fun PlayerSurface(
    player: ExoPlayer?,
    aspectIndex: Int,
    modifier: Modifier = Modifier,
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
                // 诊断：这一行只回答一个问题——播放页的触摸到底有没有落到承载 View 上。
                // 有这一行、却没有 Compose 侧的「tap -> controls」，说明是互操作层把事件吃在了 Compose 之前。
                setOnTouchListener { _, event ->
                    if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
                        dev.waylon.weft.tv.diag.Diag.log("player", "surface down x=${event.x.toInt()} y=${event.y.toInt()}")
                    }
                    false
                }
            }
        },
        update = { view ->
            view.player = player
            view.resizeMode = ASPECT_MODES[aspectIndex]
        },
        modifier = modifier,
    )
}

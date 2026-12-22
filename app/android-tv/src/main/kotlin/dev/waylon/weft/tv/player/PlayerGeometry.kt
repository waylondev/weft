// 播放页的几何与键位换算：两个纯函数，跟 Composable 无关，改错了单测能抓住。
package dev.waylon.weft.tv.player

/**
 * 系统键码到播放页语义键的映射。
 *
 * Android 常量只出现在这一处——[PlayerKeyRouter] 只认 [RemoteKey]，
 * 这样路由本身是纯 Kotlin，能在 JVM 上跑单测。
 */
internal fun remoteKeyOf(keyCode: Int): RemoteKey = when (keyCode) {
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

/**
 * 「适应」模式下视频画面相对容器的内边距（像素）。
 *
 * 用来把弹幕限制在真实画面里：片源 16:9、机器 19.5:9 时左右各有一条黑边，
 * 弹幕冲进黑边会被当成渲染越界。拉伸/裁剪模式铺满，内边距为 0。
 *
 * @return 左边距 to 上边距（对称内缩，只用一边的值）
 */
internal fun displayInsets(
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

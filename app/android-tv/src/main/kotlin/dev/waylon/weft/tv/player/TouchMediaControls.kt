package dev.waylon.weft.tv.player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioManager
import android.view.WindowManager

/**
 * 手机端的两条竖向手势：左半屏亮度、右半屏音量。
 *
 * 电视上没有这个概念（遥控器直接调电视音量），但同一份 APK 装到手机上，
 * 手指从下往上划调亮度/音量是所有人的肌肉记忆，缺了它就得退出播放器去系统设置里找。
 * 两者都只改"当前窗口/当前音频流"，退出播放器后不残留。
 */
class TouchMediaControls(private val context: Context) {

    private val activity: Activity? = context.findActivity()
    private val audio: AudioManager? =
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    /** 当前亮度 0..1。系统自动亮度时 window 里是 -1，用一个接近系统默认的中间值起步。 */
    fun brightness(): Float {
        val raw = activity?.window?.attributes?.screenBrightness ?: -1f
        return if (raw < 0f) 0.5f else raw.coerceIn(0.01f, 1f)
    }

    fun setBrightness(value: Float) {
        val window = activity?.window ?: return
        window.attributes = window.attributes.apply {
            screenBrightness = value.coerceIn(0.01f, 1f)
        }
        // 常量放在 class 里会被 lint 建议，但这里只有一处用到
    }

    fun volumeFraction(): Float {
        val manager = audio ?: return 0.5f
        val max = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return manager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
    }

    fun setVolumeFraction(value: Float) {
        val manager = audio ?: return
        val max = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val target = (value.coerceIn(0f, 1f) * max).toInt().coerceIn(0, max)
        runCatching {
            manager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
        }
    }
}

fun Context.findActivityOrNull(): Activity? = findActivity()

private fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}

/** 手势结束后把窗口亮度交还给系统，免得退出播放器后整个应用还带着手调的亮度。 */
fun Activity.restoreSystemBrightness() {
    window.attributes = window.attributes.apply {
        screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
    }
}

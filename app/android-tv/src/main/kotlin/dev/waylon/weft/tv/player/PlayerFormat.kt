package dev.waylon.weft.tv.player

import dev.waylon.weft.core.playback.PlayerMath

/**
 * 时间与速度的显示形态。
 *
 * 播放页里有三处要报时间（控制条、HUD、高能时间点）、两处要报倍速（控制条、倍速面板）：
 * 各写一份就会出现"控制条写 1.5x、面板写 1.5×"这种同一个数值两种长相。
 */
internal fun formatTime(ms: Long): String = PlayerMath.formatTime(ms)

internal fun formatSpeed(speed: Float): String =
    if (speed == speed.toInt().toFloat()) "${speed.toInt()}x" else "${speed}x"

/**
 * HUD 里的「当前位置 / 总时长」。
 *
 * 直播与时长未知时总长写 `--:--`；这一行在快进 HUD 和手势 HUD 里各出现一次，
 * 两处各写一份就会出现"一边对齐一边没对齐"的排版差异。
 */
internal fun formatRange(positionMs: Long, durationMs: Long): String =
    "${formatTime(positionMs)}  /  ${if (durationMs > 0) formatTime(durationMs) else "--:--"}"

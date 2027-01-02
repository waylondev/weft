package dev.waylon.weft.ui.tv

/**
 * 卡片右上角「剩余 mm:ss / h:mm:ss」文案。
 *
 * 观看记录卡与缓存卡共用同一套计算和格式，避免两处各写一遍、秒数 / 小时格式漂移。
 * 时长缺失、进度为 0（没看过）或剩余不足 1 秒（已看完）时返回 null：
 * 调用方据此回退到时长角标或不显示，而不是给出「剩余 0:00」这种无效数字。
 */
fun formatRemainingLabel(durationMs: Long?, progress: Float): String? {
    val duration = durationMs?.takeIf { it > 0 } ?: return null
    val safeProgress = progress.coerceIn(0f, 1f)
    val remainingMs = (duration * (1f - safeProgress)).toLong()
    if (remainingMs <= 1_000L) return null
    val totalSec = remainingMs / 1000
    return if (totalSec >= 3600) {
        "剩余 %d:%02d:%02d".format(totalSec / 3600, (totalSec % 3600) / 60, totalSec % 60)
    } else {
        "剩余 %d:%02d".format(totalSec / 60, totalSec % 60)
    }
}

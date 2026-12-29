package dev.waylon.weft.tv.download

import java.util.Locale

/**
 * 磁盘占用的人类可读形态：B / KB / MB / GB / TB（1024 进位）。
 *
 * 单独成文件（不碰 Android File、不碰 Compose）是为了在纯 JVM 单测里覆盖进位边界；
 * 电视上系统语言可能是任意语种，小数位固定用点号，避免出现逗号小数点。
 */
internal fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"

    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var digit = 0
    while (value >= 1024.0 && digit < units.lastIndex) {
        value /= 1024.0
        digit++
    }

    val text = when {
        digit == 0 -> bytes.toString()
        value >= 100.0 -> value.toInt().toString()
        else -> String.format(Locale.US, "%.1f", value).trimEnd('0').trimEnd('.')
    }
    return "$text ${units[digit]}"
}

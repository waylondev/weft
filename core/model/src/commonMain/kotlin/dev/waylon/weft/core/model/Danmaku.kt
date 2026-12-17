package dev.waylon.weft.core.model

/**
 * 一条弹幕。
 *
 * 时间用毫秒而不是秒：播放器的位置是毫秒，换算留在上游做一次，
 * 渲染层每帧都要比较，不该在热路径上反复乘除。
 */
data class DanmakuComment(
    val progressMs: Long,
    val text: String,
    /** 1 滚动 / 4 底部固定 / 5 顶部固定，其余（高级弹幕、代码弹幕）一律丢弃。 */
    val mode: Int = 1,
    val colorArgb: Int = 0xFFFFFFFF.toInt(),
    val fontSizeSp: Int = 25,
)

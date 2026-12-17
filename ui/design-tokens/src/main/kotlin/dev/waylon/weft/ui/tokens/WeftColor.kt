package dev.waylon.weft.ui.tokens

import androidx.compose.ui.graphics.Color

/**
 * 基础色板。整体是「影院黑 + 单一薄荷绿点缀」，避免电视大屏上出现高饱和色块刺眼。
 * 0.3 起增加一层极光色（Aurora），只用于背景氛围与焦点光晕，不用于大面积填充。
 */
object WeftColors {
    val Void = Color(0xFF06070A)
    val Surface = Color(0xFF101319)
    val SurfaceHigh = Color(0xFF181D25)
    val SurfaceGlass = Color(0xB3101319)
    val Glass = Color(0x14FFFFFF)
    val GlassStrong = Color(0x24FFFFFF)
    val Outline = Color(0xFF2B323C)
    val OutlineSoft = Color(0x33FFFFFF)
    val TextPrimary = Color(0xFFF3F6F8)
    val TextSecondary = Color(0xFF98A4B3)
    val TextDisabled = Color(0xFF5C6673)
    val Accent = Color(0xFF5BE0BE)
    val AccentSoft = Color(0x335BE0BE)
    val AccentDeep = Color(0xFF1B6B57)
    val Amber = Color(0xFFFFB65C)
    val Violet = Color(0xFF7C6BFF)
    val Cyan = Color(0xFF4FD3FF)
    val Danger = Color(0xFFFF5C6E)

    /** 极光背景用的三色，叠加成缓慢漂移的冷暖对撞。 */
    val Aurora = listOf(
        Color(0xFF0E3B36),
        Color(0xFF17203F),
        Color(0xFF3A1B33),
    )

    /** 无封面时的程序化海报底色，按标题哈希取色，保证同一内容每次颜色一致。 */
    val PosterPalette = listOf(
        Color(0xFF1F3B4D) to Color(0xFF0C1620),
        Color(0xFF3A2440) to Color(0xFF140C18),
        Color(0xFF123B33) to Color(0xFF08160F),
        Color(0xFF432A1C) to Color(0xFF170D08),
        Color(0xFF232B4A) to Color(0xFF0B0E1C),
        Color(0xFF40232B) to Color(0xFF170B10),
    )
}

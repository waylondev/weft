package dev.waylon.weft.ui.tokens

import androidx.compose.ui.unit.dp

/**
 * TV 安全区与节奏。左右 56dp 是 overscan 安全边距的经验值，
 * 各厂电视的过扫描最多裁掉 5%，不能贴边。
 */
object WeftDimen {
    val ScreenPadding = 44.dp
    val RowGap = 26.dp
    val SectionGap = 40.dp
    val CardGap = 16.dp
    val ContentGap = 12.dp

    /** 窄卡默认宽度（手机/小屏兜底）。电视上一行放几张由 SectionRow 按实际宽度算，不再写死。 */
    val PosterWidth = 190.dp
    val PosterHeight = 285.dp
    /**
     * 海报卡文字区高度（两行标题 + 一行副标题）。
     *
     * 卡片总高 = 封面高 + 这一块，所以它必须是公开常量：内容墙要按可用高度
     * 反推「一屏放几排」，外部必须算得出一张卡到底多高。
     */
    val CardTextBlock = 76.dp
    val WideCardWidth = 292.dp
    val WideCardHeight = 164.dp

    /**
     * 导航栏宽度。
     *
     * 220dp → 180dp → 148dp：85 寸真机上 180dp 仍占了近五分之一屏宽，
     * 而这一列只放五枚「图标 + 三个字」，148dp 就够，省下的宽度全给内容墙。
     */
    val NavRailWidth = 148.dp
    val NavRailCollapsed = 96.dp
    val TopBarHeight = 88.dp

    val RadiusCard = 16.dp
    val RadiusPanel = 24.dp
    val GlassBorder = 1.dp

    /** 焦点放大：1.07 在 85 寸上会把卡片顶到邻座上，1.04 只做「被点亮」的暗示。 */
    val FocusScale = 1.04f
    val FocusBorder = 2.dp
}

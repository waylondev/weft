package dev.waylon.weft.ui.tokens

import androidx.compose.ui.unit.dp

/**
 * TV 安全区与节奏。左右 56dp 是 overscan 安全边距的经验值，
 * 各厂电视的过扫描最多裁掉 5%，不能贴边。
 */
object WeftDimen {
    val ScreenPadding = 56.dp
    val RowGap = 28.dp
    val SectionGap = 44.dp
    val CardGap = 20.dp
    val ContentGap = 12.dp

    val PosterWidth = 190.dp
    val PosterHeight = 285.dp
    val WideCardWidth = 330.dp
    val WideCardHeight = 186.dp

    val NavRailWidth = 220.dp
    val NavRailCollapsed = 96.dp
    val TopBarHeight = 88.dp

    val RadiusCard = 16.dp
    val RadiusPanel = 24.dp
    val GlassBorder = 1.dp

    val FocusScale = 1.07f
    val FocusBorder = 2.dp
}

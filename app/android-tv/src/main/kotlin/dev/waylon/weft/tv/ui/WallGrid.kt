package dev.waylon.weft.tv.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.waylon.weft.ui.tokens.WeftDimen

/**
 * 内容墙的列数与卡片宽度。
 *
 * 首页、搜索结果、我的库都是"一排贴图"，同一块屏上必须长得一模一样。以前首页按视口
 * 算列数、另外两页用 `Adaptive(PosterWidth)`，结果手机横屏上首页 6 列、搜索 3 列：
 * 同一张封面在两页差了近一倍，搜索页甚至一屏看不完一张卡的标题。
 *
 * 这里只留一处阈值：改列数只改这个文件，三个页面跟着一起变。
 */
internal object WallGrid {

    /** 一屏能摆几列。[compact] 指手机横屏那类矮视口（见 [AdaptedDensity]）。 */
    fun columns(width: Dp, compact: Boolean): Int = when {
        width >= 1000.dp -> 6
        width >= 620.dp -> if (compact) 6 else 5
        else -> 4
    }

    /**
     * 单张卡片的宽度：把一行的空白按列数均分。
     *
     * 下限 104dp 是"还认得出封面"，上限 232dp 是"别把电视上的大卡搬到手机上"。
     */
    fun cardWidth(
        width: Dp,
        columns: Int,
        padding: Dp = WeftDimen.ScreenPadding,
    ): Dp = ((width - padding * 2 - WeftDimen.CardGap * (columns - 1)) / columns)
        .coerceIn(104.dp, 232.dp)
}

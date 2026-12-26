package dev.waylon.weft.tv.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.waylon.weft.ui.tokens.WeftDimen

/**
 * 内容墙一排能摆几张。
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

    // 单张卡片的宽度不在这里算：列宽由 GridCells.Fixed 均分屏幕，卡片直接吃这一格的宽度。
    // 以前这里再算一遍「屏宽 - 两道留白 - 列间距」当卡宽，两边各算一次，几 dp 的差
    // 在电视上就是最后一列顶出屏幕（模拟器 1920×1080 复现）。
}

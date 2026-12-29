package dev.waylon.weft.tv.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.waylon.weft.ui.tokens.WeftDimen

/**
 * 内容墙一排能摆几张、一张有多高。
 *
 * 首页、搜索结果、我的库都是"一排贴图"，同一块屏上必须长得一模一样。以前首页按视口
 * 算列数、另外两页用 `Adaptive(PosterWidth)`，结果手机横屏上首页 6 列、搜索 3 列：
 * 同一张封面在两页差了近一倍，搜索页甚至一屏看不完一张卡的标题。
 *
 * 这里只留一处阈值：改列数只改这个文件，三个页面跟着一起变。
 */
internal object WallGrid {

    /**
     * 一屏能摆几列。[compact] 指手机横屏那类矮视口（见 [AdaptedDensity]）。
     *
     * 85 寸真机走查：2240px 宽时原来是 5 列，每张封面只有巴掌大，片名两行就截断、
     * 三米外一个字都读不出。降到 4 列之后单卡宽出三成，16:9 封面 + 两行标题才真正
     * "看得清"，一屏仍然放得下两排整卡。
     */
    fun columns(width: Dp, compact: Boolean): Int = when {
        width >= 620.dp -> if (compact) 4 else 4
        else -> 3
    }

    /**
     * 封面高度：按 16:9 横版位算。
     *
     * 为什么横版：片单里九成素材本身是 16:9 的视频截图，套竖版海报位会被裁掉左右两条，
     * 标题反而成了主角。横版之后同一排高度能放下更大的画面。
     */
    fun coverHeight(cellWidth: Dp): Dp = cellWidth * 9f / 16f

    /**
     * 首屏能完整放下几排。
     *
     * 用**可用高度**反推，而不是先定列数再让高度溢出——原来的写法在 85 寸上
     * 第二排永远被切掉半张，用户原话是"一排 5 个有点小，两排还显示不全"。
     */
    fun rows(height: Dp, tileHeight: Dp, gap: Dp): Int {
        if (tileHeight <= 0.dp) return 1
        return (((height + gap) / (tileHeight + gap)).toInt()).coerceAtLeast(1)
    }
}

/** 一张卡的总高（封面 + 文字区）。列宽定了，卡高就定了，一屏几排才算得出来。 */
internal fun tileHeight(coverHeight: Dp): Dp = coverHeight + WeftDimen.CardTextBlock

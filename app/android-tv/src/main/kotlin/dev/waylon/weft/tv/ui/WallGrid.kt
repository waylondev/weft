package dev.waylon.weft.tv.ui

import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
     * 电视焦点专用的 Lazy 网格缓存窗口（foundation 1.13 起取代 `beyondBoundsPageCount`）。
     *
     * 默认前方只缓存视口高度的 10%，且**静止（非滚动）时缓存窗口为 0**：焦点按 ↓ 走到
     * 贴底那一行时，下一行完全没有组合，几何焦点搜索在下方找不到候选，会回退成同排左右
     * 横跳、也不触发滚动（真机：搜索第三排按 ↓ 在相邻两卡间来回、第三排不往上走、选中半个卡）。
     *
     * 前方缓存一整屏（`aheadFraction=1`）、后方半屏，并显式开启静止缓存，保证紧邻的下一行
     * 已完成布局；焦点命中屏外卡后，由 LazyLayout 自带的 bringIntoView 自动完整滚入。
     * 首页/搜索/我的库/分类面板统一使用，避免各页各设一套魔法数。
     */
    val FocusCacheWindow: LazyLayoutCacheWindow = LazyLayoutCacheWindow(
        aheadFraction = 1f,
        behindFraction = 0.5f,
        isNonScrollCachingEnabled = true,
    )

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
     * 按结果区**可用高度**反推封面高度：高屏（85 寸）用理想 16:9；矮屏（手机横屏、
     * 搜索结果区——顶部还压着搜索框和排序行）逐步收矮，保证一屏至少完整放下两排。
     *
     * 为什么必须和首页共用这一处：搜索墙曾直接用固定 16:9，卡片高到一屏仅 1.8 行，
     * 连续按↓时 Compose 默认的「最小可见」滚动把每张新卡贴到视口底边，焦点框的屏幕
     * 位置几乎不动、下方也没有下一排预览；上方行还会在大滚动中被回收，按↑做几何导航
     * 时找不到上一张而「卡死」。密度对齐首页后，上方行始终在屏内，默认滚动即跟手。
     *
     * @param availableHeight 网格视口高度扣除自身 top/bottom contentPadding 后的部分。
     * @param verticalGap 行间距。
     * @param peek 高屏时在第三排露出的预览高度；矮屏仍保留 [minPeek] 一条边。
     * @param minPeek 矮屏也要露出的最小预览：给「下面还有一排」一个可见目标，
     *   配合 [WallFocusScope] 的 pivot，避免焦点行贴底时几何搜索找不到下一行。
     * @param minRatio 矮屏兜底：封面不低于理想 16:9 高度的该比例，避免缩成一条。
     */
    fun fitCoverHeight(
        cellWidth: Dp,
        availableHeight: Dp,
        verticalGap: Dp,
        peek: Dp = 40.dp,
        peekThreshold: Dp = 600.dp,
        minPeek: Dp = 14.dp,
        minRatio: Float = 0.62f,
    ): Dp {
        val natural = coverHeight(cellWidth)
        val peekUse = if (availableHeight >= peekThreshold) peek else minPeek
        val maxCoverByHeight = (availableHeight - verticalGap - peekUse) / 2 - WeftDimen.CardTextBlock
        return if (maxCoverByHeight >= natural) {
            natural
        } else {
            maxCoverByHeight.coerceAtLeast(natural * minRatio)
        }
    }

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

/**
 * 电视内容墙统一的焦点滚动策略。
 *
 * 直接用 Compose Foundation 官方的 [PivotBringIntoViewSpec]：获焦项滚动到容器约 30% 的
 * 位置（而不是默认"最小可见"把焦点行贴在视口底边），焦点行上方保留上一排、下方露出
 * 下一排，连续按 ↓ 时焦点框在屏幕上的位置稳定，也不会因为下一排完全在屏外而被方向键
 * 几何搜索回退成同排左右横跳。
 *
 * 只包裹纵向内容墙（首页/搜索/我的库）。横向轨道、固定高的小面板各有自己的滚动语义，
 * 不在这里统一，避免扩大回归面。
 */
/**
 * 官方 `PivotBringIntoViewSpec` 是 internal、无法直接引用；它的语义就是「焦点项顶部对齐到
 * 容器约 30% 处」。[BringIntoViewSpec] 本身是官方公开扩展点（官方 TV 文档给的就是这个写法），
 * 这里只实现这一个对齐函数，不自己写滚动或焦点导航。Lazy 布局会把滚动距离 clamp 到合法范围，
 * 顶部/底部边界不会过度滚动。
 */
private val TvPivotBringIntoViewSpec: BringIntoViewSpec = object : BringIntoViewSpec {
    override fun calculateScrollDistance(
        offset: Float,
        size: Float,
        containerSize: Float,
    ): Float {
        if (containerSize <= 0f) return 0f
        // 0.3f：焦点项顶部对齐到视口 30% 处（与官方 internal PivotBringIntoViewSpec 一致）。
        return offset - containerSize * 0.3f
    }
}

@Composable
internal fun WallFocusScope(content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalBringIntoViewSpec provides TvPivotBringIntoViewSpec,
        content = content,
    )
}

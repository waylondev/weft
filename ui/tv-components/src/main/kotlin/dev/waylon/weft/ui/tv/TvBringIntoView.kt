@file:OptIn(ExperimentalFoundationApi::class)

package dev.waylon.weft.ui.tv

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import kotlin.math.abs

/**
 * 电视焦点滚动的统一对齐策略：聚焦项停在视口约 30% 处，接近列表末尾时自动防过滚。
 *
 * 算法是 Android 官方 TV 列表文档《为电视建立可卷动的版面配置》给出的标准 pivot 实现。
 * 官方内置的 `PivotBringIntoViewSpec` 在当前 foundation 版本是 internal、跨模块不可用，
 * 因此按公开文档等价实现；真正的滚动执行与动画仍由 Compose 焦点系统和 Lazy 容器完成，
 * 这里只决定「聚焦项对齐到视口的什么位置」，不是另写一套滚动。
 *
 * 为什么不再各页自己算 offset/size 去 scrollBy：卡片成为真实焦点节点后，焦点变化时框架会
 * 自动 bringIntoView，对齐位置由这个 spec 统一决定，搜索墙 / 首页 / 详情 / 播放共用一套，
 * 避免每处复制几何滚动（旧实现第三排半卡、翻排跳变的根源）。
 */
class TvPivotBringIntoViewSpec(
    private val parentFraction: Float = 0.3f,
    private val childFraction: Float = 0f,
) : BringIntoViewSpec {

    override fun calculateScrollDistance(
        offset: Float,
        size: Float,
        containerSize: Float,
    ): Float {
        val childSize = abs(size)
        val fits = childSize <= containerSize
        val initialTarget = parentFraction * containerSize - childFraction * childSize
        val trailingSpace = containerSize - initialTarget
        val target = if (fits && trailingSpace < childSize) {
            // 靠近列表末尾时，按 pivot 对齐会把尾部内容滚出视口：改为让聚焦项尾部贴齐容器尾。
            containerSize - childSize
        } else {
            initialTarget
        }
        return offset - target
    }
}

/** 全局默认：聚焦项停在视口上方约 30%，下方露出更多内容，符合电视浏览习惯。 */
val TvBringIntoViewSpec: BringIntoViewSpec = TvPivotBringIntoViewSpec()

/** 给一片可滚动内容（Lazy 网格 / 列表 / 横向行）套上电视焦点对齐策略。 */
@Composable
fun TvBringIntoViewScope(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalBringIntoViewSpec provides TvBringIntoViewSpec, content = content)
}

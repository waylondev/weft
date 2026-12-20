package dev.waylon.weft.tv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import dev.waylon.weft.ui.tokens.LocalCompactUi

/**
 * 界面密度适配。
 *
 * 同一份 APK 要同时当电视端和手机端用。所有尺寸（字号、卡片、间距、圆角）都是按电视的
 * 观看距离写的——电视 540dp 高、两米开外，手机上只有 390dp 高、三十厘米，同一套尺寸
 * 在手机上就会「一整屏只放得下一张卡」、「指引文字折成三行」，观感立刻垮掉。
 *
 * 与其给每个组件写两套尺寸，不如按窗口高度整体缩放显示密度：手机横屏把 1dp 压成
 * 0.78dp，等于把 816×393dp 当成 1046×504dp 来排版，面包屑、卡片列数、文字折行
 * 都回到电视上的比例，只是物理尺寸更小。字号随之等比缩小，不会出现「大字压边」。
 *
 * 电视（高度 ≥540dp）与平板（≥500dp）保持 1.0，不改变已有观感。
 */
/**
 * 当前生效的界面缩放系数。默认 1.0（电视/平板）。
 *
 * 少数「必须占满一屏一定比例」的元素（首页 Hero）要按视觉高度算尺寸，
 * 需要知道系数才能反算：布局尺寸 = 目标视觉尺寸 / 系数。
 */
val LocalUiScale = staticCompositionLocalOf { 1f }

@Composable
fun AdaptedDensity(content: @Composable () -> Unit) {
    val config = LocalConfiguration.current
    val base = LocalDensity.current
    val scale = uiScaleFor(config.screenHeightDp, config.screenWidthDp)
    val compact = scale < 0.95f
    if (scale >= 0.999f) {
        CompositionLocalProvider(
            LocalUiScale provides 1f,
            LocalCompactUi provides compact,
            content = content,
        )
    } else {
        CompositionLocalProvider(
            LocalDensity provides Density(base.density * scale, base.fontScale),
            LocalUiScale provides scale,
            LocalCompactUi provides compact,
            content = content,
        )
    }
}

/**
 * @return dp 与 sp 的缩放系数（1.0 表示不缩放）。
 */
internal fun uiScaleFor(screenHeightDp: Int, screenWidthDp: Int): Float {
    val byHeight = when {
        screenHeightDp <= 0 -> 1f
        // 手机横屏（含 6.x 寸 1080p ≈ 393dp、720p ≈ 360dp）
        screenHeightDp < 420 -> 0.78f
        screenHeightDp < 470 -> 0.86f
        // 手机竖屏切过来的短暂态 / 小平板
        screenHeightDp < 505 -> 0.92f
        else -> 1f
    }
    val byWidth = when {
        screenWidthDp <= 0 -> 1f
        screenWidthDp < 620 -> 0.86f
        screenWidthDp < 760 -> 0.92f
        else -> 1f
    }
    return minOf(byHeight, byWidth)
}

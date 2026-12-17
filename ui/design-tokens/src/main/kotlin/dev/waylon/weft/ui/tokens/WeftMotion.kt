package dev.waylon.weft.ui.tokens

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.unit.IntOffset

/**
 * 统一动效语言：焦点跟手（spring）、浮层入场（ease-out 曲线）、背景呼吸（长周期）。
 * 电视端动效的原则是「有重量但不磨叽」——焦点响应 180ms 内必须看到，浮层 220–280ms。
 */
object WeftMotion {
    val EaseOut: Easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
    val EaseInOut: Easing = CubicBezierEasing(0.65f, 0f, 0.35f, 1f)

    /** 焦点放大：带一点回弹，让遥控器操作有触感。 */
    fun <T> focus(): FiniteAnimationSpec<T> = spring(
        dampingRatio = 0.62f,
        stiffness = Spring.StiffnessMedium,
    )

    /** 浮层/面板入场。 */
    fun <T> enter(): FiniteAnimationSpec<T> = tween(240, easing = EaseOut)

    /** 浮层/面板退场。 */
    fun <T> exit(): FiniteAnimationSpec<T> = tween(160, easing = EaseInOut)

    fun offsetSlide(distance: Int): FiniteAnimationSpec<IntOffset> =
        tween(240, easing = EaseOut)
}

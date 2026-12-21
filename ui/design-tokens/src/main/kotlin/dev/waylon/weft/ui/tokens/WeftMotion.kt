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

    /**
     * 焦点放大。
     *
     * 以前是 dampingRatio 0.62 的回弹 spring：遥控器每移一格，卡片先放大过头再缩回来，
     * 85 寸屏上这种「过冲」会被放大成一跳一跳的抖动（连着按右键时尤其明显）。
     * 电视端要的是「立刻到位」——120ms 的减速曲线，没有过冲，也没有回弹。
     */
    fun <T> focus(): FiniteAnimationSpec<T> = tween(120, easing = EaseOut)

    /** 浮层/面板入场。 */
    fun <T> enter(): FiniteAnimationSpec<T> = tween(240, easing = EaseOut)

    /** 浮层/面板退场。 */
    fun <T> exit(): FiniteAnimationSpec<T> = tween(160, easing = EaseInOut)

    fun offsetSlide(distance: Int): FiniteAnimationSpec<IntOffset> =
        tween(240, easing = EaseOut)
}

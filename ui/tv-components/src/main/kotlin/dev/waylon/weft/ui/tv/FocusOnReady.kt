package dev.waylon.weft.ui.tv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.focus.FocusRequester
import kotlinx.coroutines.delay

/**
 * 让某个控件在"真正挂上"之后拿到焦点。
 *
 * 为什么需要它：页面内容异步回来、卡片刚进组合的那一帧，`requestFocus()` 会
 * **成功返回却不给焦点**，而失败又被 Compose 静默吞掉——用户看到的是"打开页面后
 * 方向键乱跳"。以前每个屏都自己写一遍 `delay(180)` / `repeat(12){ delay(80) }`，
 * 数字各不相同、也没有一处说得清依据；现在次数与间隔只在这里定，各屏只声明"我要把焦点给它"。
 *
 * - [key] 变化时重新要一次（内容换了一批，落点也该重算；`null` 表明显式不要）。
 * - 早退：第一次就成功的不再多等一帧。
 */
@Composable
fun FocusOnReady(
    requester: FocusRequester?,
    key: Any?,
    attempts: Int = FocusOnReady.DEFAULT_ATTEMPTS,
    intervalMs: Long = FocusOnReady.DEFAULT_INTERVAL_MS,
) {
    val latestRequester by rememberUpdatedState(requester)
    LaunchedEffect(key, requester) {
        if (key == null) return@LaunchedEffect
        val target = latestRequester ?: return@LaunchedEffect
        repeat(attempts) {
            // requestFocus 在节点还没挂上时可能抛 IllegalStateException，也可能"成功但没焦点"，
            // 两种都只当"这次没成"，下一次再来。
            val focused = try {
                target.requestFocus()
                true
            } catch (error: IllegalStateException) {
                false
            }
            if (focused) return@LaunchedEffect
            delay(intervalMs)
        }
    }
}

object FocusOnReady {
    /**
     * 默认 12 次 × 80ms ≈ 1 秒。
     *
     * 量级依据：一次组合 + 布局在低端盒子上约 2–4 帧（30–60ms），
     * 一秒足够覆盖"内容刚回来、卡片还没测量完"的窗口；再长就是用户已经在按方向键了。
     */
    const val DEFAULT_ATTEMPTS = 12
    const val DEFAULT_INTERVAL_MS = 80L
}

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
    /**
     * 可选的「目标已真实持有焦点」判据。
     *
     * 真机（MI 系列）上 `requestFocus()` 可能不抛异常、却没把焦点真正给节点，只看异常会在
     * 第一次就误判成功、不再重试。提供本判据后以真实焦点为准，没拿到就继续重试。
     * 不传时沿用旧行为：`requestFocus()` 不抛异常即视为成功（搜索页等已验证场景）。
     */
    isFocused: (() -> Boolean)? = null,
    /** 真正拿到焦点（或无需判据且请求未抛异常）后回调一次，用于清除"等待进入"信号。 */
    onLanded: (() -> Unit)? = null,
) {
    val latestRequester by rememberUpdatedState(requester)
    val latestIsFocused by rememberUpdatedState(isFocused)
    val latestOnLanded by rememberUpdatedState(onLanded)
    LaunchedEffect(key, requester) {
        if (key == null) return@LaunchedEffect
        // 这一页是"返回"回来的：焦点该还给离开时那张卡，首卡不能先把它抢走
        // （否则用户看到的是"退出来又跳回第一行"）。还焦点失败时根节点会补入口落点。
        if (FocusMemory.restorePending) return@LaunchedEffect
        val target = latestRequester ?: return@LaunchedEffect
        repeat(attempts) {
            // requestFocus 在节点还没挂上时可能抛 IllegalStateException，也可能"成功但没焦点"，
            // 两种都只当"这次没成"，下一次再来。
            val threw = try {
                target.requestFocus()
                false
            } catch (error: IllegalStateException) {
                true
            }
            if (!threw) {
                val check = latestIsFocused
                // 没传真实焦点判据：沿用"不抛异常即成功"。
                if (check == null) {
                    latestOnLanded?.invoke()
                    return@LaunchedEffect
                }
                delay(intervalMs)
                if (check.invoke()) {
                    latestOnLanded?.invoke()
                    return@LaunchedEffect
                }
            } else {
                delay(intervalMs)
            }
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

/**
 * 异步页的内容就绪后，再发一次入口落点信号。
 *
 * 详情、评论这类页面进来时页面上还没有任何按钮（数据在路上），换页那一轮补落点
 * 无处可落（见 `FocusMemory.hasEntry`），入口卡只能靠 `entryHighlight` 自绘一块高亮——
 * **看着像被选中，按确认键却没人接**，因为真正持有焦点的控件一个都没有。
 *
 * 所以内容一到就补发一次信号：谁是新一页的入口，谁按统一的入口机制自己把焦点接过来。
 * 不发强制信号（force=false）：用户在数据回来前已经用方向键挪走了焦点时，不能被拽回来。
 */
@Composable
fun EntryFocusWhenReady(ready: Boolean) {
    LaunchedEffect(ready) {
        if (ready) FocusMemory.requestEntry()
    }
}

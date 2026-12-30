package dev.waylon.weft.tv.ui

import android.os.Handler
import android.os.Looper
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.delay

/**
 * 方向键桥：把「按了这个方向」直接交给另一个焦点。
 *
 * Compose 的焦点搜索是按几何位置找最近的邻居，跨不出一个可滚动容器。真机上因此有三处
 * 按上下毫无反应的地方（不是慢，是没有落点）：横向「继续观看」↔ 内容墙、
 * 源行 ↔ 分区行、分区行 ↔ 内容墙。凡是两棵独立懒列表相邻，就必须显式接上。
 *
 * 必须挂在 **preview** 阶段：系统在 preview 之后、`onKeyEvent` 之前就自己做方向键移动了，
 * 只要几何上找得到任何邻居（哪怕是顶栏最左边那枚页签），焦点就被它先搬走，
 * 父级的 onKeyEvent 一辈子收不到这次按键——实测就是"从分区行按下键，光标飞回推荐页签"。
 */
internal fun Modifier.crossFocus(key: Key, to: () -> Boolean): Modifier =
    onPreviewKeyEvent { event ->
        event.type == KeyEventType.KeyDown && event.key == key && to()
    }

/**
 * 把焦点交给 `requester`，**等这一轮按键派发结束再要**。
 *
 * 直接在按键回调里 `requestFocus()`，真机上第一次按下去会「返回成功但焦点没动」——
 * 从内容墙首卡往上按，第一下毫无反应，再按一次才落到分区行（内容墙 ↔ 继续观看 同理）。
 * 焦点是在按键派发的回调栈里换的，Compose 那一轮还没走完就把这次变更丢了，所以推到
 * 下一轮消息里发，第一次按键就能落点。
 *
 * @return 事件是否已被接住。队列都拿不到（无主线程 Looper 的测试环境）时当场要一次，
 * 要不到就返回 false —— 宁可让事件继续往下走，也不能把方向键吞成死键。
 */
internal fun moveFocusTo(requester: FocusRequester): Boolean {
    val queued = runCatching {
        mainHandler().post { runCatching { requester.requestFocus() } }
    }.getOrDefault(false)
    return queued || runCatching { requester.requestFocus() }.isSuccess
}

/**
 * 把焦点交给 [requester]，并在「目标还没组合」或「requestFocus 假成功」时短重试。
 *
 * 跨懒列表的方向键桥（动作行 → 异步加载的相关推荐首卡）里，目标节点可能还没挂上：
 * 单次 requestFocus 可能因节点未初始化而失败，而调用方已经消费了这次按键，真机表现为
 * 「按 ↓ 没反应，再按一次才行」。这里在约 0.7s 内重试，直到成功或被 [shouldContinue] 取消。
 * requestFocus 幂等，焦点已在目标上时重复调用不会抢焦。
 *
 * 不读取 `FocusRequester.focusNode`：它在当前 Compose 版本是 internal，app 模块不可见；
 * "用户是否已主动改向"由调用方用按键令牌在 [shouldContinue] 里判断。
 */
internal suspend fun FocusRequester.requestFocusWhenReady(
    shouldContinue: (() -> Boolean)? = null,
    attempts: Int = 10,
    intervalMs: Long = 70L,
) {
    repeat(attempts) { attempt ->
        // 第一次先等本轮按键派发走完：在 onPreviewKeyEvent 回调栈里直接换焦点会被丢。
        delay(if (attempt == 0) 16L else intervalMs)
        if (shouldContinue != null && !shouldContinue()) return
        runCatching { requestFocus() }
    }
}

private var handler: Handler? = null

private fun mainHandler(): Handler =
    handler ?: Handler(Looper.getMainLooper()).also { handler = it }

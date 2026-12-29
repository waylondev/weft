package dev.waylon.weft.ui.tv

import android.view.inputmethod.InputMethodManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalView
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 遥控器上的文本输入：焦点落进输入框不让键盘自动糊上来。
 *
 * `tvKeyboardGuard()`：焦点落进输入框时系统会自动弹键盘——遥控器用户还在找要按哪个键，
 * 半屏键盘先糊上来，页面又被 IME 顶得滚一段（模拟器 1920×1080 复现："一句话片单"标题被裁掉一半）。
 * 焦点一进来就把这个自动弹的键盘收掉。触摸屏不套：手指点输入框本来就是要打字。
 */
@Composable
fun Modifier.tvKeyboardGuard(keepKeyboard: Boolean = false): Modifier {
    if (LocalInputMode.current != InputMode.Key) return this
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    return onFocusChanged { state ->
        if (!state.isFocused) return@onFocusChanged
        // 用户自己按确认要打字（keepKeyboard）：这时候收键盘就是把路堵死
        if (keepKeyboard) return@onFocusChanged
        // 得等一小会儿再收：系统的 show 排在后面，同步 hide 先跑，键盘照样弹出来。
        scope.launch {
            delay(160)
            view.context.getSystemService(InputMethodManager::class.java)
                ?.hideSoftInputFromWindow(view.windowToken, 0)
        }
    }
}

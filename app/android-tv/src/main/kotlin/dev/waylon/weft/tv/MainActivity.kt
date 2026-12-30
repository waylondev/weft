package dev.waylon.weft.tv

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.MotionEvent
import android.view.Choreographer
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import dev.waylon.weft.tv.diag.Diag
import dev.waylon.weft.tv.nav.DeepLink
import dev.waylon.weft.tv.player.TvKeyBus
import dev.waylon.weft.tv.ui.AdaptedDensity
import dev.waylon.weft.tv.ui.WeftRoot
import dev.waylon.weft.ui.tokens.WeftTheme
import dev.waylon.weft.ui.tv.InputMode
import dev.waylon.weft.ui.tv.FocusMemory
import dev.waylon.weft.ui.tv.LocalInputMode
import androidx.compose.runtime.CompositionLocalProvider

/**
 * 软键盘打的字不算遥控器输入。
 *
 * 只看 FLAG_SOFT_KEYBOARD：那是输入法自己标的。deviceId 为 VIRTUAL_KEYBOARD 不算数——
 * `adb shell input keyevent` 注入的按键也是这个 deviceId，但它代表"有人在按遥控器"。
 * 按 deviceId 判会把真遥控器的方向键一起当成打字吞掉：手指滚完一屏再按方向键，
 * 结果只有列表在滚、一个描边都不出现（真机实测确认过）。
 */
private fun KeyEvent.isSoftKeyboard(): Boolean =
    (flags and KeyEvent.FLAG_SOFT_KEYBOARD) != 0

/** 会把焦点视觉切回按键态、并可能触发「入口卡」落点的键。音量键之类不算。 */
private fun Int.isFocusKey(): Boolean = when (this) {
    KeyEvent.KEYCODE_DPAD_UP,
    KeyEvent.KEYCODE_DPAD_DOWN,
    KeyEvent.KEYCODE_DPAD_LEFT,
    KeyEvent.KEYCODE_DPAD_RIGHT,
    KeyEvent.KEYCODE_DPAD_CENTER,
    KeyEvent.KEYCODE_ENTER,
    KeyEvent.KEYCODE_NUMPAD_ENTER,
    -> true
    else -> false
}

/** 「确认」这一类键：遥控器确定、键盘回车。 */
private fun Int.isConfirmKey(): Boolean = when (this) {
    KeyEvent.KEYCODE_DPAD_CENTER,
    KeyEvent.KEYCODE_ENTER,
    KeyEvent.KEYCODE_NUMPAD_ENTER,
    -> true
    else -> false
}

class MainActivity : ComponentActivity() {

    /** 外部直达的原始串与触发序号（序号变化才会重新定位，重复同一条命令也能生效）。 */
    private val routeRaw = mutableStateOf<String?>(null)
    private val routeTick = mutableIntStateOf(0)

    /**
     * 手指 or 遥控器。手机和电视装的是同一份 APK，但同一套焦点视觉在两种输入下不能都成立：
     * 手指点完之后控件仍然"有焦点"，反白的按钮和导航描边就成了纯粹的假信号。
     */
    private val inputMode = mutableStateOf(InputMode.Key)

    /**
     * 上一次交互是不是手指。
     *
     * 「触摸滚完之后第一次按方向键没有描边」这个补偿只该在**这一步**发生：
     * 手指不会移动 Compose 焦点，按方向键时焦点确实空着；
     * 而遥控器连续按键时焦点早就在导航栏或卡片上，这时候再去「补焦点」就是抢焦点。
     */
    private var lastInputWasTouch = false

    /** 上一个 BACK 的 DOWN 是否被应用层（首页内层返回/双击退出）消费；用于配套拦掉 UP。 */
    private var backDownConsumed = false

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            inputMode.value = InputMode.Touch
            lastInputWasTouch = true
        }
        return super.dispatchTouchEvent(event)
    }

    // dispatchKeyEvent 是 Activity 的公开 API；lint 的 RestrictedApi 只按 groupId 前缀判断，
    // 这里属于误报，且电视端必须在这一层拦遥控器按键（Compose 焦点树会漏掉未聚焦时的键）。
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // 只有"真按键"才算遥控器输入。软键盘打的字（Gboard 候选条、拼音上屏）也会走
        // dispatchKeyEvent，但那种情况下用户明明在用手指——之前正是在搜索框里打字时
        // 焦点视觉又冒出来，「清除」按钮突然反白成一块白药丸。
        val realKey = event.action == KeyEvent.ACTION_DOWN && !event.isSoftKeyboard()
        if (realKey && event.keyCode.isFocusKey()) inputMode.value = InputMode.Key
        val consumed = TvKeyBus.dispatch(event.keyCode, event.action)
        if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_DOWN) {
            backDownConsumed = consumed
        }
        // 应用层在 DOWN 消费了返回键时，配套 UP 也不能放行：部分 ROM 在 BACK 的 UP 阶段
        // 仍会触发 onBackPressed，导致"关面板/回上一层"的同时直接退出应用。
        val backUpBlocked = event.keyCode == KeyEvent.KEYCODE_BACK &&
            event.action == KeyEvent.ACTION_UP && backDownConsumed
        val handled = consumed || backUpBlocked || super.dispatchKeyEvent(event)
        if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
            backDownConsumed = false
        }
        // 手指刚点过、滚过一屏，焦点其实还空着：这一下方向键必须让某个控件接住，
        // 否则用户看到的是"列表会滚、但没有任何描边"，像遥控器半失灵。
        // 只有「上一步是手指」才补——遥控器连按时焦点本来就在控件上，再补就是抢。
        //
        // 这一补必须排在派发**之后**：先派发，Compose 的几何搜索通常已经把焦点落到了
        // 该落的那一行；派发前就补，等于在人家落点之前抢一次，真机上表现为"点一下侧栏、
        // 按↓、再按↑，焦点莫名跳回顶部页签"。所以判据和下面那道确认键兜底一样：
        // 谁都没接住（handled=false）且确实没人持有焦点，才补。
        if (realKey && event.keyCode.isFocusKey() && lastInputWasTouch) {
            lastInputWasTouch = false
            if (!handled && !FocusMemory.hasFocus()) FocusMemory.requestEntry()
        }
        // 「一个控件都没聚焦」时，Compose 的按键链根本走不到页面自己的 onPreviewKeyEvent，
        // 确认键会一路漏到系统——详情页的表现就是"高亮明明在「播放」上，按确定却不播"。
        // 这里补最后一道：谁都没接住、页面上也确实没人持有焦点，就交给本页登记的入口动作。
        // 页面自己接住（handled=true）时绝不重复触发，所以和页内那层是互斥的，不是两套机制。
        val entered = !handled &&
            event.action == KeyEvent.ACTION_DOWN &&
            event.keyCode.isConfirmKey() &&
            !FocusMemory.hasFocus() &&
            FocusMemory.invokeEntry()
        if (event.action == KeyEvent.ACTION_DOWN) {
            Diag.log("key", "code=${event.keyCode} bus=$consumed handled=$handled entry=$entered mode=${inputMode.value}")
        }
        return handled || entered
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 电视上不允许熄屏，播放中和浏览时都不允许。
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // 手机上（同一份 APK）也必须是满屏：状态栏/导航栏压在海报和控制条上既丑又会挡住点击。
        // 电视没有系统栏，这几句是空操作。
        applyImmersive()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // 刘海屏横屏时不要把内容躲进安全区，宁可铺满（播放器场景下黑边比缩画面更难看）
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        // 支持外部直达：adb shell am start ... --es dest detail:BV1xx
        // 电视上没有 adb 的人也能被远程指引敲这一条；手机 ROM 拦截 input 注入时，
        // 这是唯一能把界面推到指定一屏做验收的手段（见 DeepLink）。
        // 遥控器焦点问题没法靠界面截图定位，留一行记录
        FocusMemory.debugSink = {
            Diag.log("focus", it)
        }
        routeRaw.value = intent?.getStringExtra("dest")
        setContent {
            WeftTheme {
                // tick 变化会重建根节点的返回栈：热启动下再敲一次 am start 也能跳到指定页
                val tick = routeTick.intValue
                val raw = routeRaw.value
                CompositionLocalProvider(LocalInputMode provides inputMode.value) {
                    AdaptedDensity {
                        WeftRoot(
                            initial = androidx.compose.runtime.remember(tick, raw) { DeepLink.stack(raw) },
                            reloadKey = tick,
                        )
                    }
                }
            }
        }
        // 首帧时刻 = 冷启动耗时，真机上这一项最直观
        Choreographer.getInstance().postFrameCallback {
            if (Diag.coldStartMs < 0) {
                Diag.coldStartMs = System.currentTimeMillis() - Diag.processStartAt
                Diag.log("boot", "首帧渲染完成 ${Diag.coldStartMs}ms")
            }
        }
    }

    /**
     * 沉浸式要反复施加，不能只在 onCreate 里做一次。
     *
     * MIUI / EMUI 这类 ROM 在 Activity 重新获得窗口焦点时会自己把状态栏拉回来
     * （真机实测：详情页顶部会压出一条显示时间和电量的系统栏），
     * 所以在焦点变化和 onResume 时都补一次。
     */
    private fun applyImmersive() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        routeRaw.value = intent.getStringExtra("dest")
        routeTick.intValue += 1
    }

    override fun onResume() {
        super.onResume()
        applyImmersive()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyImmersive()
    }
}

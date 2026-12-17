package dev.waylon.weft.tv

import android.os.Bundle
import android.view.Choreographer
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import dev.waylon.weft.tv.diag.Diag
import dev.waylon.weft.tv.player.TvKeyBus
import dev.waylon.weft.tv.ui.WeftRoot
import dev.waylon.weft.ui.tokens.WeftTheme

class MainActivity : ComponentActivity() {

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val consumed = TvKeyBus.handler?.invoke(event.keyCode, event.action) ?: false
        return consumed || super.dispatchKeyEvent(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 电视上不允许熄屏，播放中和浏览时都不允许。
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // 支持外部直达：adb shell am start ... --es dest diagnostics
        // 电视上没有 adb 的人也能被远程指引敲这一条。
        val initial = when (intent?.getStringExtra("dest")) {
            "diagnostics", "diag" -> dev.waylon.weft.tv.nav.Destination.Diagnostics
            "account", "login" -> dev.waylon.weft.tv.nav.Destination.Account
            else -> dev.waylon.weft.tv.nav.Destination.Home
        }
        setContent {
            WeftTheme {
                WeftRoot(initial = initial)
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
}

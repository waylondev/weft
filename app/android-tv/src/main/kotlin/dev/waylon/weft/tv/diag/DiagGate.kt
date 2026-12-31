package dev.waylon.weft.tv.diag

import android.content.Context
import androidx.core.content.edit
import dev.waylon.weft.tv.BuildConfig

/**
 * 诊断端口（8388）的开关。
 *
 * 这个端口是「同一局域网内、无鉴权、只读」的完整诊断页，里面有设备型号、IP、
 * 正在看什么标题。它在 debug 包里是开发工具，在正式包里就是一个长期开着的
 * 局域网攻击面——家里有台联网电视，谁在这个网段里都能读到。
 *
 * 所以：正式包默认关，用户主动在「设置 · 诊断」里打开才监听，重启也记得。
 * 开关必须**同步**读到（要在 Application.onCreate 里决定起不起端口，那时
 * JSON store 还没异步加载完），所以单独放一份 SharedPreferences，不塞进设置文件。
 */
object DiagGate {

    private const val PREFS = "weft.diag"
    private const val KEY_PORT = "port_enabled"

    fun enabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_PORT, BuildConfig.DEBUG)

    fun setEnabled(context: Context, on: Boolean) {
        // KTX 的 edit { } 默认 apply()，与原来的异步落盘一致。
        prefs(context).edit { putBoolean(KEY_PORT, on) }
        if (on) DiagServer.start() else DiagServer.stop()
        Diag.log("diag", if (on) "用户开启诊断端口" else "用户关闭诊断端口")
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

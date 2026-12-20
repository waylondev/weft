package dev.waylon.weft.ui.tv

import androidx.compose.runtime.staticCompositionLocalOf

/** 当前输入方式：遥控器/键盘，还是手指。 */
enum class InputMode { Key, Touch }

/**
 * 焦点视觉（反白药丸、外扩光晕、放大、导航焦点条）是为遥控器画的，在手指操作下全部失效。
 *
 * 实测：同一份 APK 装在手机上，进评论页后「返回」按钮自己拿到焦点，
 * 整个按钮被反白成一个白色大药丸、文字几乎看不见；侧边导航也永远给「首页」描一圈边，
 * 哪怕当前页是「我的」。它们不是设计，是遥控器语义漏到了触摸屏上。
 *
 * 所以焦点相关的画法统一由这个 Local 决定；默认 [InputMode.Key]，电视端行为不变。
 */
val LocalInputMode = staticCompositionLocalOf { InputMode.Key }

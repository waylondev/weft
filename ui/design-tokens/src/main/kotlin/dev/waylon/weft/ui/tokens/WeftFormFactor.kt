package dev.waylon.weft.ui.tokens

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * 「这块屏幕是不是手机尺度」。
 *
 * 放在 design-tokens 而不是 app 模块，是因为组件层（导航栏、播放器控制条）需要按它切形态，
 * 而组件层看不见 app 层的 [LocalUiScale]。app 层在压缩密度时把它一起 provide 下来，
 * 组件只读这个布尔值，不需要自己算屏宽——屏宽判定散落在各处，迟早互相打脸。
 */
val LocalCompactUi = staticCompositionLocalOf { false }

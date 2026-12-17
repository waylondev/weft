package dev.waylon.weft.tv.player

/**
 * 遥控器按键兜底通道。
 *
 * Compose 的 key 分发依赖「有焦点节点」，而播放页里焦点可能被 PlayerView 这类原生 View 抢走，
 * 一旦没有任何 Compose 节点持有焦点，方向键/确认键就不会进入 onPreviewKeyEvent。
 * 这里在 Activity 的 dispatchKeyEvent 里先过一遍注册的处理器，保证播放页的遥控器操作永远有效。
 */
object TvKeyBus {
    /** 返回 true 表示已消费。参数为 (keyCode, KeyEvent.action)。 */
    var handler: ((Int, Int) -> Boolean)? = null
}

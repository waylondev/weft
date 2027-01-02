package dev.waylon.weft.tv.player

/**
 * 遥控器按键兜底通道。
 *
 * Compose 的 key 分发依赖「有焦点节点」，而播放页里焦点可能被 PlayerView 这类原生 View 抢走，
 * 一旦没有任何 Compose 节点持有焦点，方向键/确认键就不会进入 onPreviewKeyEvent。
 * 这里在 Activity 的 dispatchKeyEvent 里先过一遍注册的处理器，保证遥控器操作永远有效。
 *
 * 用**栈**而不是单一 handler：首页内容墙、分区面板、播放页常常同时在组合里
 * （从首页进播放页，首页并没有被销毁）。以前是单槽覆盖，播放页一退，首页那层
 * 永远不会被"还回来"——回到首页就只剩一个点不动的内容墙。
 */
object TvKeyBus {
    private val handlers = mutableListOf<(Int, Int) -> Boolean>()
    private val latest = mutableMapOf<(Int, Int) -> Boolean, (Int, Int) -> Boolean>()

    /**
     * 模态焦点直通：全屏错误页 / 对话框等需要 Compose 焦点树接管方向键时置 true。
     *
     * 为 true 时 [dispatch] 不遍历任何播放按键处理器、恒返回 false，Activity 会继续走
     * `super.dispatchKeyEvent`，把按键交给 Compose 焦点导航（重试 / 返回等按钮可正常选焦）；
     * 同时也不会穿透到栈下层的首页内容墙。普通播放态必须保持 false。
     */
    @Volatile
    var focusPassthrough: Boolean = false

    /** 后来的优先：后注册的一层（播放页、面板）盖住下面那层（首页内容墙）。返回 true 表示已消费。 */
    fun dispatch(keyCode: Int, action: Int): Boolean {
        if (focusPassthrough) return false
        for (i in handlers.indices.reversed()) {
            val h = handlers[i]
            if ((latest[h] ?: h).invoke(keyCode, action)) return true
        }
        return false
    }

    /** 注册一层。同一个 lambda 只会有一份记录。 */
    fun push(handler: (Int, Int) -> Boolean, latestVersion: () -> ((Int, Int) -> Boolean) = { handler }) {
        latest[handler] = latestVersion()
        handlers.remove(handler)
        handlers.add(handler)
    }

    /** 更新这一层体内读到的最新状态（Compose 里用 rememberUpdatedState 的值传进来）。 */
    fun update(handler: (Int, Int) -> Boolean, latestVersion: (Int, Int) -> Boolean) {
        latest[handler] = latestVersion
    }

    fun remove(handler: (Int, Int) -> Boolean) {
        handlers.remove(handler)
        latest.remove(handler)
    }

    /** 兼容旧写法（单槽）：等同"只剩这一层"。 */
    var handler: ((Int, Int) -> Boolean)?
        get() = handlers.lastOrNull()
        set(value) {
            handlers.clear()
            latest.clear()
            if (value != null) push(value)
        }
}

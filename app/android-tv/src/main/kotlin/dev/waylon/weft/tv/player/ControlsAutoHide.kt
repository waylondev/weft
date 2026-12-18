package dev.waylon.weft.tv.player

/**
 * 控制条什么时候自己收起来。
 *
 * 原先是 `LaunchedEffect` 里 `delay(5000)` 之后比较一次时间戳，判定条件散在 Compose 里：
 * 暂停时不该收、面板开着不该收、刚按过遥控器不该收——这几条只要错一条，
 * 用户就会觉得"手一停画面就空了"，而真机上极难复现（要卡着秒数按）。
 * 抽成纯判定之后，每种情况都有测试。
 */
object ControlsAutoHide {

    /** 无操作多久之后真的收起。 */
    const val IDLE_MS: Long = 5_000L

    /**
     * 最后一次操作距今超过这个值才算"用户已经不管了"。
     *
     * 比 [IDLE_MS] 略小：倒计时途中用户按了一下（比如又连按了两次快进），
     * 这 5 秒应该重新算起，而不是原定时刻一到就收。
     */
    const val INTERACTION_GRACE_MS: Long = 4_500L

    fun shouldHide(
        nowMs: Long,
        lastInteractionMs: Long,
        controlsVisible: Boolean,
        panelOpen: Boolean,
        playing: Boolean,
    ): Boolean {
        if (!controlsVisible) return false
        // 面板开着是在挑选集/清晰度，收掉控制条会把面板也带走
        if (panelOpen) return false
        // 暂停时用户往往正在走开或者在想，控制条是唯一的操作入口，不能自己消失
        if (!playing) return false
        return nowMs - lastInteractionMs >= INTERACTION_GRACE_MS
    }
}

package dev.waylon.weft.tv.player

import org.junit.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 控制条自动收起。
 *
 * 四种"不该收"的情形各一条：没显示、停着播、面板开着、刚按过。
 * 这些错了都会变成"手一停画面就干净得让人不知所措"，而且只在特定秒数上复现。
 */
class ControlsAutoHideTest {

    private val t0 = 1_000_000L

    private fun hide(
        elapsedMs: Long,
        controlsVisible: Boolean = true,
        panelOpen: Boolean = false,
        playing: Boolean = true,
    ) = ControlsAutoHide.shouldHide(
        nowMs = t0 + elapsedMs,
        lastInteractionMs = t0,
        controlsVisible = controlsVisible,
        panelOpen = panelOpen,
        playing = playing,
    )

    @Test
    fun `hides after the idle window when playing untouched`() {
        assertFalse(hide(0), "刚显示就要收，等于没人看得见控制条")
        assertFalse(hide(4_000), "宽限期之内不能收")
        assertTrue(hide(ControlsAutoHide.IDLE_MS), "播着放着、一直没碰，就该收")
        assertTrue(hide(30_000))
    }

    @Test
    fun `pause keeps the controls on screen`() {
        // 暂停是"我要操作"的信号，控制条是唯一入口，收掉就只剩画面
        assertFalse(hide(30_000, playing = false))
    }

    @Test
    fun `an open panel pins the controls`() {
        // 收控制条会把面板一起带走，用户挑选集挑到一半东西没了
        assertFalse(hide(30_000, panelOpen = true))
        assertFalse(hide(30_000, panelOpen = true, playing = false))
    }

    @Test
    fun `hidden controls are not hidden again`() {
        assertFalse(hide(30_000, controlsVisible = false))
    }

    @Test
    fun `grace window is shorter than the idle window`() {
        // 倒计时途中按了一下，剩余时间不足宽限期，这一次不该收
        assertTrue(ControlsAutoHide.INTERACTION_GRACE_MS < ControlsAutoHide.IDLE_MS)
        assertFalse(
            ControlsAutoHide.shouldHide(
                nowMs = t0 + ControlsAutoHide.IDLE_MS,
                lastInteractionMs = t0 + 1_000,
                controlsVisible = true,
                panelOpen = false,
                playing = true,
            ),
            "倒计时尾声刚按过遥控器，这一次要放过",
        )
    }
}

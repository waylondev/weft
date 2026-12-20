package dev.waylon.weft.tv.player

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 遥控器状态机。
 *
 * 这是真机上最容易"某一种状态组合下不对、但十个手指按不出来"的地方：
 * 面板开着 + 控制条收着 + 按左键，三种状态交叉出七八种组合。
 * 以前只能靠装到盒子上挨个试，现在每条规则都在这里。
 */
class PlayerKeyRouterTest {

    private val idle = PlayerKeyState(
        controlsVisible = false,
        panelOpen = false,
        panelIndex = 0,
        panelCount = 0,
        controlIndex = 0,
        controlCount = 0,
    )

    private val controls = idle.copy(controlsVisible = true, controlIndex = 1, controlCount = 4)
    private val panel = controls.copy(panelOpen = true, panelIndex = 2, panelCount = 5)

    private fun route(key: RemoteKey, state: PlayerKeyState, down: Boolean = true) =
        PlayerKeyRouter.route(key, state, actionDown = down)

    @Test
    fun `non keydown events are ignored so a press is not counted twice`() {
        val result = route(RemoteKey.Right, controls, down = false)
        assertFalse(result.consumed)
        assertNull(result.command)
        assertEquals(controls, result.state, "抬起事件不能改状态")
    }

    @Test
    fun `menu toggles the control bar and closes any panel`() {
        val opened = route(RemoteKey.Menu, idle)
        assertTrue(opened.consumed)
        assertTrue(opened.state.controlsVisible)
        assertTrue(opened.interacted, "碰过遥控器就要推迟自动收起")

        val closed = route(RemoteKey.Menu, panel)
        assertFalse(closed.state.controlsVisible)
        assertFalse(closed.state.panelOpen, "开着面板时按菜单，面板要一起收掉")
    }

    @Test
    fun `back closes the panel and otherwise leaves the page`() {
        val fromPanel = route(RemoteKey.Back, panel)
        assertTrue(fromPanel.consumed)
        assertFalse(fromPanel.state.panelOpen)
        assertTrue(fromPanel.state.controlsVisible, "只该关面板，控制条留着")

        // 控制条亮着也要直接退出：电视用户把"按返回只收控制条"当成返回键坏了
        val fromControls = route(RemoteKey.Back, controls)
        assertFalse(fromControls.consumed, "控制条可见时返回键要交给系统退出播放")

        val atRoot = route(RemoteKey.Back, idle)
        assertFalse(atRoot.consumed, "什么都没开的时候要交回系统，用户才能退出播放页")
    }

    @Test
    fun `right seeks only when no panel is open`() {
        val seek = route(RemoteKey.Right, controls)
        assertEquals(PlayerCommand.Seek(PlayerKeyRouter.SEEK_STEP_MS), seek.command)

        val panelOpen = route(RemoteKey.Right, panel)
        assertTrue(panelOpen.consumed)
        assertNull(panelOpen.command, "挑选集时按右键不该突然快进十秒")
    }

    @Test
    fun `left closes the panel instead of seeking`() {
        val closed = route(RemoteKey.Left, panel)
        assertFalse(closed.state.panelOpen)
        assertNull(closed.command)

        val seekBack = route(RemoteKey.Left, idle)
        assertEquals(PlayerCommand.Seek(-PlayerKeyRouter.SEEK_STEP_MS), seekBack.command)
    }

    @Test
    fun `vertical keys walk inside the panel when it is open`() {
        val down = route(RemoteKey.Down, panel)
        assertEquals(3, down.state.panelIndex)
        assertEquals(panel.controlIndex, down.state.controlIndex, "面板开着时不该动控制条的选择")

        val up = route(RemoteKey.Up, panel)
        assertEquals(1, up.state.panelIndex)
    }

    @Test
    fun `vertical keys clamp at both ends`() {
        val bottom = panel.copy(panelIndex = 4)
        assertEquals(4, route(RemoteKey.Down, bottom).state.panelIndex, "到底就该停住，不能越界")
        val top = panel.copy(panelIndex = 0)
        assertEquals(0, route(RemoteKey.Up, top).state.panelIndex)
    }

    @Test
    fun `vertical keys zap between videos while controls are hidden`() {
        // 看片状态下上下键 = 换视频（电视换台手感），不再只是"把控制条叫出来"
        val down = route(RemoteKey.Down, idle)
        assertEquals(PlayerCommand.SwitchVideo(1), down.command)
        assertTrue(down.interacted)
        assertFalse(down.state.controlsVisible, "换视频不该顺手把控制条拉出来挡画面")

        val up = route(RemoteKey.Up, idle)
        assertEquals(PlayerCommand.SwitchVideo(-1), up.command)
    }

    @Test
    fun `vertical keys walk the control bar when it is visible`() {
        val bar = idle.copy(controlsVisible = true, controlCount = 4, controlIndex = 1)
        val down = route(RemoteKey.Down, bar)
        assertEquals(2, down.state.controlIndex)
        assertNull(down.command)
        assertEquals(0, route(RemoteKey.Up, idle.copy(controlsVisible = true)).state.controlIndex)
    }

    @Test
    fun `center means play pause while controls are hidden`() {
        val result = route(RemoteKey.Center, idle)
        assertEquals(PlayerCommand.TogglePlay, result.command)
    }

    @Test
    fun `center picks the focused entry of whichever layer is on top`() {
        assertEquals(PlayerCommand.ClickControl(1), route(RemoteKey.Center, controls).command)
        assertEquals(PlayerCommand.PickPanelItem(2), route(RemoteKey.Center, panel).command)
    }

    @Test
    fun `play pause always means play pause`() {
        assertEquals(PlayerCommand.TogglePlay, route(RemoteKey.PlayPause, idle).command)
        assertEquals(PlayerCommand.TogglePlay, route(RemoteKey.PlayPause, panel).command)
    }

    @Test
    fun `unknown keys fall through so the shell can handle them`() {
        assertFalse(route(RemoteKey.Other, controls).consumed)
    }
}

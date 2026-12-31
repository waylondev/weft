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

    /** 控制条亮着但还没进选择态：这是"正看着片、碰了一下遥控器"的常态。 */
    private val barOnly = idle.copy(controlsVisible = true, controlIndex = 1, controlCount = 4)

    /** 进了控制条选择态：左右键归按钮。 */
    private val controls = barOnly.copy(onBar = true)
    private val panel = barOnly.copy(panelOpen = true, panelIndex = 2, panelCount = 5)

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
    fun `horizontal keys walk the control bar only once it is entered`() {
        // 控制条是一排水平按钮，进了选择态后左右键必须在这排按钮里走，
        // 否则「弹幕」「清晰度」在电视上按不到
        val right = route(RemoteKey.Right, controls)
        assertEquals(2, right.state.controlIndex)
        assertNull(right.command, "控制条里右键不该同时快进")
        assertTrue(right.interacted)

        val left = route(RemoteKey.Left, controls)
        assertEquals(0, left.state.controlIndex)
        assertNull(left.command)
    }

    @Test
    fun `horizontal keys clamp at both ends of the bar`() {
        val last = controls.copy(controlIndex = 3, controlCount = 4)
        assertEquals(3, route(RemoteKey.Right, last).state.controlIndex)
        val first = controls.copy(controlIndex = 0)
        assertEquals(0, route(RemoteKey.Left, first).state.controlIndex)
    }

    @Test
    fun `right seeks whenever the bar is not entered`() {
        assertEquals(
            PlayerCommand.Seek(PlayerKeyRouter.SEEK_STEP_MS),
            route(RemoteKey.Right, idle).command,
        )
        // 控制条只是亮着（用户按了确定/上键之前）：左右键照样是快进/快退。
        // "播了一会儿快进就不灵了"就是这条被写成"亮着就归按钮"造成的。
        val lit = route(RemoteKey.Right, barOnly)
        assertEquals(PlayerCommand.Seek(PlayerKeyRouter.SEEK_STEP_MS), lit.command)
        assertEquals(barOnly.controlIndex, lit.state.controlIndex, "快进不该顺手挪按钮选择")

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
    fun `down enters the control bar and up layers back to the picture`() {
        // 控制条亮着、焦点在画面层：↓ 必须进入底部按钮行（播放/弹幕/清晰度够得到），
        // 而不是收起控制条、更不能直接切下一个视频（真机投诉：暂停后按下就跳到下一个）。
        val enter = route(RemoteKey.Down, barOnly)
        assertTrue(enter.consumed)
        assertTrue(enter.state.controlsVisible)
        assertTrue(enter.state.onBar)
        assertEquals(0, enter.state.controlIndex, "进入按钮行默认落在最左的播放/暂停")
        assertNull(enter.command, "进入按钮行不该切视频")

        // 已经在按钮行：↓ 退回画面层，控制条保留。
        val out = route(RemoteKey.Down, controls)
        assertTrue(out.state.controlsVisible)
        assertFalse(out.state.onBar)
        assertNull(out.command)

        // 画面层且没有高能行：↑ 吞键，既不收起控制条也不切上一个视频（控制条还亮着）。
        val upBlocked = route(RemoteKey.Up, barOnly)
        assertTrue(upBlocked.consumed)
        assertTrue(upBlocked.state.controlsVisible)
        assertFalse(upBlocked.state.onBar)
        assertNull(upBlocked.command)
    }

    @Test
    fun `up from the picture jumps straight to the hot row when present`() {
        val bar = barOnly.copy(hotCount = 3)
        val up = route(RemoteKey.Up, bar)
        assertTrue(up.state.controlsVisible)
        assertTrue(up.state.onBar)
        assertTrue(up.state.onHotRow, "画面层 ↑ 有高能时刻时直达高能行")
    }

    @Test
    fun `center while playing pauses and lands focus on the play button`() {
        // 电视上"确定"就是播放/暂停，肌肉记忆级的一下。
        // 播放中按确定 = 暂停：控制条常显，焦点必须直接落到「播放/暂停」按钮，
        // 否则用户暂停后按右键想选清晰度，却因为还在画面层而变成快进（同一键两种效果）。
        val result = route(RemoteKey.Center, idle.copy(playing = true))
        assertEquals(PlayerCommand.TogglePlay, result.command)
        assertTrue(result.state.controlsVisible, "按了就得给反馈：画面亮起控制条")
        assertTrue(result.state.onBar, "暂停后直接进入按钮选择态")
        assertEquals(0, result.state.controlIndex, "焦点落在最左的播放/暂停按钮")
        assertFalse(result.state.onHotRow)
        assertTrue(result.interacted)

        val lit = route(RemoteKey.Center, barOnly.copy(playing = true))
        assertEquals(PlayerCommand.TogglePlay, lit.command)
        assertTrue(lit.state.onBar)
    }

    @Test
    fun `center while paused resumes playback and returns to the picture layer`() {
        // 暂停态在画面层（用户曾按 DOWN 退出按钮行）按确定 = 恢复播放，
        // 焦点回画面层：左右重新是快进/快退，控制条随后自动收起。
        val pausedPicture = idle.copy(
            controlsVisible = true,
            playing = false,
            onBar = false,
        )
        val result = route(RemoteKey.Center, pausedPicture)
        assertEquals(PlayerCommand.TogglePlay, result.command)
        assertTrue(result.state.controlsVisible)
        assertFalse(result.state.onBar, "恢复播放后回到画面层，左右恢复快进")
        assertFalse(result.state.onHotRow)
    }

    @Test
    fun `center on the focused play button activates it instead of re-routing`() {
        // 暂停后焦点已在按钮行（onBar=true）：确定走 ClickControl(0) 激活播放/暂停，
        // 不再走画面层的 TogglePlay 分支，两条路径不重复、不打架。
        val pausedBar = controls.copy(playing = false, controlIndex = 0)
        assertEquals(PlayerCommand.ClickControl(0), route(RemoteKey.Center, pausedBar).command)
    }

    @Test
    fun `center picks the focused entry of whichever layer is on top`() {
        assertEquals(PlayerCommand.ClickControl(1), route(RemoteKey.Center, controls).command)
        assertEquals(PlayerCommand.PickPanelItem(2), route(RemoteKey.Center, panel).command)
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

    @Test
    fun `up from the buttons lands on the hot moments row and center jumps`() {
        // 电视上唯一能跳到「高能」的路径：控制条里再按上键爬到那一行
        val bar = idle.copy(controlsVisible = true, controlCount = 4, hotCount = 3, onBar = true)
        val up = route(RemoteKey.Up, bar)
        assertTrue(up.state.controlsVisible, "爬到高能行时控制条不能收起来")
        assertTrue(up.state.onHotRow)

        val second = route(RemoteKey.Right, up.state)
        assertEquals(1, second.state.hotIndex)
        assertTrue(second.state.onHotRow, "左右键在高能行里选时间点")

        assertEquals(PlayerCommand.JumpHot(1), route(RemoteKey.Center, second.state).command)
    }

    @Test
    fun `down from the hot row goes back to the buttons instead of hiding the bar`() {
        val onHot = idle.copy(
            controlsVisible = true, controlCount = 4, hotCount = 3, onHotRow = true, onBar = true,
        )
        val down = route(RemoteKey.Down, onHot)
        assertTrue(down.state.controlsVisible)
        assertFalse(down.state.onHotRow)
        assertEquals(PlayerCommand.ClickControl(0), route(RemoteKey.Center, down.state).command)
    }

    @Test
    fun `without hot moments up from the buttons returns to the picture layer`() {
        // 短视频、直播没有高能行：按钮行按 ↑ 回到画面层（控制条保留），不直接消失，避免误触。
        val bar = idle.copy(controlsVisible = true, controlCount = 4, hotCount = 0, onBar = true)
        val up = route(RemoteKey.Up, bar)
        assertTrue(up.state.controlsVisible)
        assertFalse(up.state.onBar)
        assertFalse(up.state.onHotRow)
    }

    @Test
    fun `hot row index stays inside its bounds`() {
        val onHot = idle.copy(
            controlsVisible = true, controlCount = 4, hotCount = 3, onHotRow = true,
            hotIndex = 2, onBar = true,
        )
        assertEquals(2, route(RemoteKey.Right, onHot).state.hotIndex)
        assertEquals(0, route(RemoteKey.Left, onHot.copy(hotIndex = 0)).state.hotIndex)
    }
}

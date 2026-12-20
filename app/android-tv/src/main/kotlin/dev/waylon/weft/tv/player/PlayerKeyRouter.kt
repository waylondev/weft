package dev.waylon.weft.tv.player

/**
 * 播放页的遥控器状态机（纯逻辑，不认识 Android）。
 *
 * 为什么从 Compose 里搬出来：这块逻辑决定了电视上每一次按键的手感——
 * 按 BACK 是关面板、收控制条还是退出页面，面板开着时按右键该不该跳进度，
 * 按下键在面板里走还是在控制条上走。它以前写在 `DisposableEffect` 的 when 分支里，
 * 只能靠装到盒子上一个个按过去验证；抽成纯函数之后，九种键 × 各种状态都由单测钉住。
 *
 * 规则刻意保持"跟手"而不是"聪明"：
 * 1. 面板优先于控制条：面板开着时上下键只在面板里走，右键不跳进度（否则用户挑选集时突然快进十秒）；
 * 2. 控制条亮着时左右键在这排按钮里走、上下键把它收起来；只有收起状态左右才是快退/快进；
 * 3. BACK：面板开着先关面板，其余一律交回系统退出播放（用户把"只收控制条"当成返回键坏了）；
 * 4. 控制条收起时按确认 = 播放/暂停，展开时按确认 = 点当前控件——同一个键两种含义，由可见性决定。
 */
enum class RemoteKey { Menu, PlayPause, Back, Left, Right, Up, Down, Center, Other }

/** 处理一次按键之前需要知道的界面状态。 */
data class PlayerKeyState(
    val controlsVisible: Boolean,
    val panelOpen: Boolean,
    val panelIndex: Int = 0,
    val panelCount: Int = 0,
    val controlIndex: Int = 0,
    val controlCount: Int = 0,
)

/** 需要播放器执行的动作。状态更新由调用方落地。 */
sealed interface PlayerCommand {
    data object TogglePlay : PlayerCommand
    data class Seek(val deltaMs: Long) : PlayerCommand
    data class PickPanelItem(val index: Int) : PlayerCommand
    data class ClickControl(val index: Int) : PlayerCommand

    /**
     * 换一个视频（-1 上一个 / +1 下一个）。
     *
     * 电视遥控器只有上下左右，没有"下一个视频"这种专用键。控制条收起时把上下键
     * 让给换视频，是照电视换台的肌肉记忆来设计的：想看下一个就直接往下按，
     * 而不是先按出控制条、再用方向键在一排小按钮里找「下一集」。
     */
    data class SwitchVideo(val delta: Int) : PlayerCommand
}

data class PlayerKeyResult(
    val consumed: Boolean,
    val state: PlayerKeyState,
    val command: PlayerCommand? = null,
    /** 用户碰了遥控器：调用方据此推迟控制条自动收起。 */
    val interacted: Boolean = false,
)

object PlayerKeyRouter {

    /** 方向键单次跳转。电视上没有精细拖拽，十秒一跳最接近"看到刚才那句台词"。 */
    const val SEEK_STEP_MS: Long = 10_000

    fun route(
        key: RemoteKey,
        state: PlayerKeyState,
        actionDown: Boolean = true,
    ): PlayerKeyResult {
        // 只认按下：长按系统会连发 DOWN，正好等于"连按快进"，而 UP 事件重复处理会让一次按键算两次
        if (!actionDown) return PlayerKeyResult(consumed = false, state = state)

        return when (key) {
            RemoteKey.Menu -> PlayerKeyResult(
                consumed = true,
                state = state.copy(controlsVisible = !state.controlsVisible, panelOpen = false),
                interacted = true,
            )

            RemoteKey.PlayPause -> PlayerKeyResult(
                consumed = true,
                state = state,
                command = PlayerCommand.TogglePlay,
            )

            // 返回键只关面板，其余情况一律交回系统退出播放。
            // 早先的实现会在"控制条可见"时只把控制条收起来，用户在电视上按一下返回、
            // 画面还在放，就断定"返回键坏了"——这正是反复被投诉的那条。
            // 控制条本来就会 5 秒自动收起，不需要返回键替它做这件事。
            RemoteKey.Back -> if (state.panelOpen) {
                PlayerKeyResult(true, state.copy(panelOpen = false))
            } else {
                PlayerKeyResult(consumed = false, state = state)
            }

            // 控制条是一排横着摆的按钮，左右键必须在这排按钮里走。
            // 早先不管控制条是否展开，左右键一律当快进/快退，结果是一排水平按钮只能靠上下键翻，
            // 电视用户永远按不到「弹幕」「清晰度」——这就是"弹幕点了没反应"的根子。
            RemoteKey.Right -> when {
                state.panelOpen -> PlayerKeyResult(consumed = true, state = state)
                state.controlsVisible -> PlayerKeyResult(
                    consumed = true,
                    state = state.copy(
                        controlIndex = clamp(state.controlIndex + 1, state.controlCount),
                    ),
                    interacted = true,
                )
                else -> PlayerKeyResult(true, state, PlayerCommand.Seek(SEEK_STEP_MS))
            }

            RemoteKey.Left -> when {
                state.panelOpen -> PlayerKeyResult(true, state.copy(panelOpen = false))
                state.controlsVisible -> PlayerKeyResult(
                    consumed = true,
                    state = state.copy(
                        controlIndex = clamp(state.controlIndex - 1, state.controlCount),
                    ),
                    interacted = true,
                )
                else -> PlayerKeyResult(true, state, PlayerCommand.Seek(-SEEK_STEP_MS))
            }

            // 上下键：面板里翻条目 / 控制条亮着时收起来回到画面 / 看片时换视频（换台手感）。
            // 控制条用上下键"翻按钮"是错的：一排水平按钮配上下翻，手柄上按十次也记不住。
            RemoteKey.Down -> if (state.panelOpen) {
                PlayerKeyResult(
                    consumed = true,
                    state = state.copy(panelIndex = clamp(state.panelIndex + 1, state.panelCount)),
                )
            } else if (state.controlsVisible) {
                PlayerKeyResult(
                    consumed = true,
                    state = state.copy(controlsVisible = false),
                    interacted = true,
                )
            } else {
                PlayerKeyResult(true, state, PlayerCommand.SwitchVideo(1), interacted = true)
            }

            RemoteKey.Up -> if (state.panelOpen) {
                PlayerKeyResult(
                    consumed = true,
                    state = state.copy(panelIndex = (state.panelIndex - 1).coerceAtLeast(0)),
                )
            } else if (state.controlsVisible) {
                PlayerKeyResult(
                    consumed = true,
                    state = state.copy(controlsVisible = false),
                    interacted = true,
                )
            } else {
                PlayerKeyResult(true, state, PlayerCommand.SwitchVideo(-1), interacted = true)
            }

            // 收起状态下的确认键 = 叫出控制条，跟云视听/YouTube TV 一致。
            // 老遥控器（小米新款）根本没有 MENU 键，如果确认键只做播放/暂停，
            // 用户就再也叫不出「弹幕」「清晰度」这一排按钮，只能按返回退出。
            RemoteKey.Center -> when {
                !state.controlsVisible -> PlayerKeyResult(
                    consumed = true,
                    state = state.copy(controlsVisible = true, controlIndex = 0),
                    interacted = true,
                )

                state.panelOpen -> PlayerKeyResult(
                    consumed = true,
                    state = state,
                    command = PlayerCommand.PickPanelItem(state.panelIndex),
                )

                else -> PlayerKeyResult(
                    consumed = true,
                    state = state,
                    command = PlayerCommand.ClickControl(state.controlIndex),
                )
            }

            RemoteKey.Other -> PlayerKeyResult(consumed = false, state = state)
        }
    }

    /** 空列表时索引留在 0，不越界也不变成 -1。 */
    private fun clamp(index: Int, count: Int): Int =
        index.coerceIn(0, (count - 1).coerceAtLeast(0))
}

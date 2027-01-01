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
 * 2. 方向键按屏幕空间分层：观看态（控制条收起）左右是快退/快进、上下是换视频；控制条展开后
 *    焦点始终落在可见的按钮行或高能行，左右在当前行内移动，上下只在高能行↔按钮行之间移动；
 *    按钮行已是最底一排，再按上/下原地停住，绝不顺手换台——避免"正在选按钮却被切走"的
 *    两种效果冲突（真机投诉）。展开态换台走行内显式「上一个/下一个」按钮，或恢复播放、
 *    控制条收起后再用上下键；
 * 3. BACK：面板开着先关面板，其余一律交回系统退出播放（用户把"只收控制条"当成返回键坏了）；
 * 4. 控制条收起时按确认 = 播放/暂停，展开时按确认 = 点当前控件——同一个键两种含义，由可见性决定。
 */
enum class RemoteKey { Menu, PlayPause, Back, Left, Right, Up, Down, Center, Other }

/** 处理一次按键之前需要知道的界面状态。 */
data class PlayerKeyState(
    val controlsVisible: Boolean,
    /**
     * 按键前是否正在播放。
     *
     * 画面层按确定 = 播放/暂停：正在播放时这一下是「暂停」，控制条常显，焦点直接进按钮行，
     * 左右键立刻能选清晰度/弹幕；已暂停时这一下是「恢复播放」，焦点回画面层，左右恢复快进。
     * 这样「暂停后按右键想选按钮却在快进」的二义性被消除，且不依赖具体视频源。
     */
    val playing: Boolean = true,
    val panelOpen: Boolean,
    val panelIndex: Int = 0,
    val panelCount: Int = 0,
    val controlIndex: Int = 0,
    val controlCount: Int = 0,
    /** 进度条上方那条「高能 · 弹幕最密的三处」有几个时间点。 */
    val hotCount: Int = 0,
    val hotIndex: Int = 0,
    /** 焦点是不是已经爬到高能那一行了（按钮行 ↔ 高能行，靠上下键切换）。 */
    val onHotRow: Boolean = false,
    /**
     * 焦点是否在底部按钮行（播放/暂停、弹幕、清晰度……）。
     *
     * 左右键有两个都想抢的含义——快进/快退，和在按钮行里换按钮，靠这一位区分：
     * 默认在画面层（[onBar] = false），左右永远是快进/快退；画面层按 ↓ 进入按钮行
     * （[onBar] = true）后，左右才在按钮间移动，再按 ↑/↓ 在高能行与画面层之间逐层返回。
     */
    val onBar: Boolean = false,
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

    /**
     * 跳到第 index 个「高能时刻」。
     *
     * 这一行明明画在进度条上方、也写着时间点，但以前它压根不在按键状态机里：
     * 遥控器怎么按都落不上去，等于一块纯装饰。电视上没有第二只手去点它。
     */
    data class JumpHot(val index: Int) : PlayerCommand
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
            RemoteKey.Menu -> {
                val opening = !state.controlsVisible
                PlayerKeyResult(
                    consumed = true,
                    state = state.copy(
                        controlsVisible = opening,
                        panelOpen = false,
                        onHotRow = false,
                        // 唤出控制条就把焦点落到播放键：条亮着却没有高亮，左右键语义会不明。
                        onBar = opening,
                        controlIndex = if (opening) 0 else state.controlIndex,
                    ),
                    interacted = true,
                )
            }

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
                state.panelOpen -> PlayerKeyResult(true, state.copy(onHotRow = false))
                state.onBar && state.onHotRow && state.hotCount > 0 -> PlayerKeyResult(
                    consumed = true,
                    state = state.copy(hotIndex = clamp(state.hotIndex + 1, state.hotCount)),
                    interacted = true,
                )
                state.onBar -> PlayerKeyResult(
                    consumed = true,
                    state = state.copy(
                        controlIndex = clamp(state.controlIndex + 1, state.controlCount),
                    ),
                    interacted = true,
                )
                // 不在选择态：左右一律是快进/快退，控制条亮着也一样。
                else -> PlayerKeyResult(true, state, PlayerCommand.Seek(SEEK_STEP_MS))
            }

            RemoteKey.Left -> when {
                state.panelOpen -> PlayerKeyResult(true, state.copy(panelOpen = false, onHotRow = false))
                state.onBar && state.onHotRow && state.hotCount > 0 -> PlayerKeyResult(
                    consumed = true,
                    state = state.copy(hotIndex = clamp(state.hotIndex - 1, state.hotCount)),
                    interacted = true,
                )
                state.onBar -> PlayerKeyResult(
                    consumed = true,
                    state = state.copy(
                        controlIndex = clamp(state.controlIndex - 1, state.controlCount),
                    ),
                    interacted = true,
                )
                else -> PlayerKeyResult(true, state, PlayerCommand.Seek(-SEEK_STEP_MS))
            }

            // 上下键按屏幕空间分层，方向必须和界面位置一致（电视遥控器的肌肉记忆）：
            //   高能行（进度条上方）
            //   画面层（控制条亮着但未选按钮，左右仍是快进/快退）
            //   底部按钮行（播放/暂停、弹幕、清晰度……）
            // 控制条可见时：↓ 一路向底部按钮行，↑ 一路向高能行/画面；只有控制条隐藏时，
            // 上下才让给「换视频」（电视换台手感）。
            RemoteKey.Down -> if (state.panelOpen) {
                PlayerKeyResult(
                    consumed = true,
                    state = state.copy(panelIndex = clamp(state.panelIndex + 1, state.panelCount)),
                )
            } else if (state.controlsVisible && state.onBar && state.onHotRow) {
                // 高能行 ↓ = 回底部按钮行，仍在选择态（逐层退，不是一把跳出去）。
                PlayerKeyResult(
                    consumed = true,
                    state = state.copy(onHotRow = false),
                    interacted = true,
                )
            } else if (state.controlsVisible && state.onBar) {
                // 按钮行已是屏幕最底部的可聚焦层：↓ 没有更下面的控件，原地停住（不换台、不收起、
                // 不丢焦点）。换台只在控制条收起的观看态用 ↑/↓（电视换台肌肉记忆），或用行内
                // 显式的「上一个/下一个」按钮——避免用户用左右选按钮时按到上下却被直接切走。
                PlayerKeyResult(
                    consumed = true,
                    state = state,
                    interacted = true,
                )
            } else if (state.controlsVisible) {
                // 画面层（条亮着但焦点还没进按钮行）↓ = 进入底部按钮行，落到播放/暂停。
                // 旧实现这里是「收起控制条」，再按一次才切下一个视频，用户感知为
                // 「暂停后按下去直接跳到下一个视频、底部按钮永远够不到」。
                PlayerKeyResult(
                    consumed = true,
                    state = state.copy(onBar = true, controlIndex = 0, onHotRow = false),
                    interacted = true,
                )
            } else {
                // 控制条已收起：↓ 换台（下一个视频）。
                PlayerKeyResult(true, state, PlayerCommand.SwitchVideo(1), interacted = true)
            }

            RemoteKey.Up -> if (state.panelOpen) {
                PlayerKeyResult(
                    consumed = true,
                    state = state.copy(panelIndex = (state.panelIndex - 1).coerceAtLeast(0)),
                )
            } else if (state.controlsVisible && state.onBar && state.onHotRow) {
                // 高能行已是最上一排可聚焦控件：再按 ↑ 原地吞键，不把焦点送进没有高亮框的
                // 画面层（用户会以为焦点丢了）；要回按钮行按 ↓。
                PlayerKeyResult(consumed = true, state = state, interacted = true)
            } else if (state.controlsVisible && state.onBar) {
                // 按钮行 ↑：有高能时刻先上高能行；没有就按换台习惯切上一个，焦点留在按钮行。
                if (state.hotCount > 0) {
                    PlayerKeyResult(
                        consumed = true,
                        state = state.copy(onHotRow = true),
                        interacted = true,
                    )
                } else {
                    // 没有高能行：按钮行 ↑ 已到最上一排，原地停住、焦点不离开可见按钮（不换台、
                    // 不退回没有高亮框的画面层）。换台走观看态 ↑/↓ 或显式「上一个」按钮。
                    PlayerKeyResult(
                        consumed = true,
                        state = state,
                        interacted = true,
                    )
                }
            } else if (state.controlsVisible) {
                // 画面层 ↑：有高能时刻直接上高能行；没有则吞键（控制条还亮着，不能换视频）。
                if (state.hotCount > 0) {
                    PlayerKeyResult(
                        consumed = true,
                        state = state.copy(onBar = true, onHotRow = true),
                        interacted = true,
                    )
                } else {
                    PlayerKeyResult(consumed = true, state = state, interacted = true)
                }
            } else {
                // 控制条已收起：↑ 换台（上一个视频）。
                PlayerKeyResult(true, state, PlayerCommand.SwitchVideo(-1), interacted = true)
            }

            // 收起状态下的确认键 = 叫出控制条，跟云视听/YouTube TV 一致。
            // 老遥控器（小米新款）根本没有 MENU 键，如果确认键只做播放/暂停，
            // 用户就再也叫不出「弹幕」「清晰度」这一排按钮，只能按返回退出。
            RemoteKey.Center -> when {
                state.panelOpen -> PlayerKeyResult(
                    consumed = true,
                    state = state,
                    command = PlayerCommand.PickPanelItem(state.panelIndex),
                )

                state.onHotRow && state.hotCount > 0 -> PlayerKeyResult(
                    consumed = true,
                    state = state,
                    command = PlayerCommand.JumpHot(state.hotIndex),
                )

                // 进了控制条：确定 = 按选中那枚按钮。
                state.onBar -> PlayerKeyResult(
                    consumed = true,
                    state = state,
                    command = PlayerCommand.ClickControl(state.controlIndex),
                )

                // 其余情况（画面 / 控制条只是亮着）：确定就是播放/暂停。
                // 电视上这是肌肉记忆级的一下，不该先亮一排按钮让用户再按一次。
                //
                // 焦点层按「这一下是暂停还是恢复」确定，而不是一律留在画面层：
                // 播放中按确定 = 暂停，控制条常显，直接进按钮行，左右立刻能选清晰度/弹幕；
                // 暂停中按确定 = 恢复播放，回画面层，左右恢复快进/快退。
                else -> {
                    val pausing = state.playing
                    PlayerKeyResult(
                        consumed = true,
                        // 播放中按确定 = 暂停：控制条常显、焦点直接落播放键，左右立刻能选控件。
                        // 暂停中在画面层按确定 = 恢复：收起控制条回到观看态，UP/DOWN 立即换台、
                        // 左右恢复快进，不停在一条半透明的控制条上。
                        state = if (pausing) {
                            state.copy(
                                controlsVisible = true,
                                onBar = true,
                                onHotRow = false,
                                controlIndex = 0,
                            )
                        } else {
                            state.copy(
                                controlsVisible = false,
                                onBar = false,
                                onHotRow = false,
                            )
                        },
                        command = PlayerCommand.TogglePlay,
                        interacted = true,
                    )
                }
            }

            RemoteKey.Other -> PlayerKeyResult(consumed = false, state = state)
        }
    }

    /** 空列表时索引留在 0，不越界也不变成 -1。 */
    private fun clamp(index: Int, count: Int): Int =
        index.coerceIn(0, (count - 1).coerceAtLeast(0))
}

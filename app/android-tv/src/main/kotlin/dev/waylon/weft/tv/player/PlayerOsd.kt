package dev.waylon.weft.tv.player

/**
 * 控制条（OSD）上到底有哪几个按钮、按什么顺序、写什么字。
 *
 * 之前是 `buildList { add(...) if (...) add(...) }` 直接写在 Compose 里，
 * 结果是"哪一种片子该出现哪个按钮"这件事没有地方能测：
 * 没有字幕却冒出个"字幕 关"、弹幕关着还留着"弹幕样式"、直播时出现只有点播才有的档位……
 * 在真机上要恰好播到那种片子才看得见，回归全靠运气。
 *
 * 这里只描述"有哪些槽位"和"写什么"，图标与点击行为仍留在界面层。
 */
enum class OsdSlot {
    PlayPause,
    Quality,
    Speed,
    DanmakuToggle,
    More,
    Exit,
}

data class OsdFlags(
    val playing: Boolean,
    /** 片源自带字幕轨，或我们自绘了字幕文档。任一存在才给字幕入口。 */
    val hasSubtitles: Boolean,
    /** 当前字幕是否开着（自绘字幕也算开）。 */
    val subtitleOn: Boolean,
    /** 这条片源有弹幕。没有弹幕的片子不该出现弹幕开关。 */
    val hasDanmaku: Boolean,
    val danmakuEnabled: Boolean,
)

object PlayerOsd {

    fun slots(flags: OsdFlags): List<OsdSlot> = buildList {
        // 播放/暂停放最左：遥控器连按左键就能盲按到
        add(OsdSlot.PlayPause)
        // 不再放 ±10 秒按钮：进度条本身就能拖，手机上还有左右三分之一双击快进/快退，
        // 摆两个按钮只占地方。遥控器侧仍保留 ← → 键，不需要按钮充当遥控器的键盘。
        add(OsdSlot.Quality)
        add(OsdSlot.Speed)
        // 弹幕开关常驻：B 站点播几乎都有弹幕，而"弹幕还没加载出来时按钮不存在"
        // 会让用户以为这版根本没有弹幕开关。打开时再拉一遍数据即可。
        add(OsdSlot.DanmakuToggle)
        // 低频设定（画面比例 / 字幕 / 弹幕样式）收进「更多」：底栏只留随时会按的项，
        // 而且按钮数量不再随片源变化，位置固定才形成肌肉记忆。
        add(OsdSlot.More)
        add(OsdSlot.Exit)
    }

    /** 槽位文案。界面层与测试共用一份，避免同一句话写两遍然后各说各的。 */
    fun label(
        slot: OsdSlot,
        flags: OsdFlags,
        qualityText: String,
        speedText: String,
        aspectText: String,
    ): String = when (slot) {
        OsdSlot.PlayPause -> if (flags.playing) "暂停" else "播放"
        OsdSlot.Quality -> "清晰度 $qualityText"
        OsdSlot.Speed -> "倍速 $speedText"
        OsdSlot.DanmakuToggle -> if (flags.danmakuEnabled) "弹幕 开" else "弹幕 关"
        OsdSlot.More -> "更多"
        OsdSlot.Exit -> "退出"
    }
}

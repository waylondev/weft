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
    SeekBack,
    SeekForward,
    Quality,
    Speed,
    Subtitle,
    Aspect,
    DanmakuToggle,
    DanmakuStyle,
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
        add(OsdSlot.SeekBack)
        add(OsdSlot.SeekForward)
        add(OsdSlot.Quality)
        add(OsdSlot.Speed)
        if (flags.hasSubtitles) add(OsdSlot.Subtitle)
        add(OsdSlot.Aspect)
        if (flags.hasDanmaku) {
            add(OsdSlot.DanmakuToggle)
            // 样式面板只在弹幕开着时才有意义；关着弹幕去调字号是空操作
            if (flags.danmakuEnabled) add(OsdSlot.DanmakuStyle)
        }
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
        OsdSlot.SeekBack, OsdSlot.SeekForward -> "10 秒"
        OsdSlot.Quality -> "清晰度 $qualityText"
        OsdSlot.Speed -> "倍速 $speedText"
        OsdSlot.Subtitle -> if (flags.subtitleOn) "字幕 开" else "字幕 关"
        OsdSlot.Aspect -> "画面 $aspectText"
        OsdSlot.DanmakuToggle -> if (flags.danmakuEnabled) "弹幕 开" else "弹幕 关"
        OsdSlot.DanmakuStyle -> "弹幕样式"
        OsdSlot.Exit -> "退出"
    }
}

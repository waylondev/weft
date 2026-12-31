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
    /**
     * 当前源是否实现了弹幕能力（DanmakuProvider）。
     *
     * 注意这是「源支持」而不是「弹幕列表已加载」：B 站弹幕可能还在异步拉取，但开关入口
     * 要一直在；PeerTube / Archive / A站（暂无弹幕适配器）这类源根本没有弹幕，就不该放一个
     * 点了永远空转的「弹幕 开」假按钮——能力门控与 DanmakuProvider「不实现就缺席」一致。
     */
    val danmakuSupported: Boolean,
    val danmakuEnabled: Boolean,
    /**
     * 是否提供倍速入口。可寻址点播为 true；直播等无回看能力的内容为 false，
     * 隐藏倍速槽，播放控制器同时把速率强制回 1x（倍速对直播流无意义，还可能造成缓冲异常）。
     */
    val speedSupported: Boolean = true,
)

object PlayerOsd {

    fun slots(flags: OsdFlags): List<OsdSlot> = buildList {
        // 播放/暂停放最左：遥控器连按左键就能盲按到
        add(OsdSlot.PlayPause)
        // 不再放 ±10 秒按钮：进度条本身就能拖，手机上还有左右三分之一双击快进/快退，
        // 摆两个按钮只占地方。遥控器侧仍保留 ← → 键，不需要按钮充当遥控器的键盘。
        add(OsdSlot.Quality)
        // 倍速只在可寻址点播上出现；直播隐藏，避免一个改了也没意义的按钮占底栏。
        if (flags.speedSupported) add(OsdSlot.Speed)
        // 弹幕入口只在源真的实现了弹幕能力时出现：能力相同的源之间槽位顺序固定，
        // 不做"弹幕还没加载就先藏起来"的闪烁；无能力源直接缺席，不放假开关。
        if (flags.danmakuSupported) add(OsdSlot.DanmakuToggle)
        // 低频设定（画面比例 / 字幕 / 弹幕样式）收进「更多」：底栏只留随时会按的项。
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

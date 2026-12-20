package dev.waylon.weft.tv.player

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 控制条按钮表。
 *
 * 这里每一条对应的都是"在真机上要恰好播到某一种片子才看得见"的问题：
 * 没有字幕的片子出现字幕按钮、弹幕关着仍留着样式入口、播放/退出不在两端导致盲按落空。
 */
class PlayerOsdTest {

    private fun flags(
        playing: Boolean = true,
        hasSubtitles: Boolean = false,
        subtitleOn: Boolean = false,
        hasDanmaku: Boolean = false,
        danmakuEnabled: Boolean = false,
    ) = OsdFlags(playing, hasSubtitles, subtitleOn, hasDanmaku, danmakuEnabled)

    @Test
    fun `plain video gets the baseline buttons only`() {
        val slots = PlayerOsd.slots(flags())
        assertEquals(
            listOf(
                OsdSlot.PlayPause,
                OsdSlot.Quality,
                OsdSlot.Speed,
                OsdSlot.Aspect,
                OsdSlot.DanmakuToggle,
                OsdSlot.Exit,
            ),
            slots,
            "没字幕没弹幕的片子，多一个按钮都是噪音",
        )
    }

    @Test
    fun `subtitle slot appears between speed and aspect`() {
        val slots = PlayerOsd.slots(flags(hasSubtitles = true))
        assertEquals(OsdSlot.Subtitle, slots[3], "字幕是仅次于画质/倍速的常用项，别藏到末尾")
        assertEquals(OsdSlot.Aspect, slots[4])
    }

    @Test
    fun `subtitle slot hides when the video has none`() {
        assertFalse(OsdSlot.Subtitle in PlayerOsd.slots(flags(hasSubtitles = false)))
    }

    @Test
    fun `danmaku style only exists while danmaku is on`() {
        val off = PlayerOsd.slots(flags(hasDanmaku = true, danmakuEnabled = false))
        assertTrue(OsdSlot.DanmakuToggle in off)
        assertFalse(OsdSlot.DanmakuStyle in off, "弹幕关着，样式入口是空操作")

        val on = PlayerOsd.slots(flags(hasDanmaku = true, danmakuEnabled = true))
        assertTrue(OsdSlot.DanmakuStyle in on)
        // 样式紧跟开关，别让遥控器多按好几下
        assertEquals(on.indexOf(OsdSlot.DanmakuToggle) + 1, on.indexOf(OsdSlot.DanmakuStyle))
    }

    @Test
    fun `danmaku toggle stays even before the list is fetched`() {
        // 弹幕还没加载时按钮消失，用户会以为这一版没有弹幕开关
        assertTrue(OsdSlot.DanmakuToggle in PlayerOsd.slots(flags(hasDanmaku = false)))
    }

    @Test
    fun `seek buttons are gone, keyboard and progress bar own seeking`() {
        val labels = PlayerOsd.slots(flags(hasSubtitles = true, danmakuEnabled = true))
            .map { PlayerOsd.label(it, flags(hasSubtitles = true, danmakuEnabled = true), "720p", "1x", "适应") }
        assertFalse(labels.any { it.contains("10 秒") }, "进度条 + 左右双击/方向键已经覆盖快进快退")
    }

    @Test
    fun `play and exit anchor both ends`() {
        // 遥控器往左扫到底必须是播放/暂停、往右扫到底必须是退出，玩家才敢盲按
        listOf(
            flags(),
            flags(hasSubtitles = true, hasDanmaku = true, danmakuEnabled = true),
        ).forEach { f ->
            val slots = PlayerOsd.slots(f)
            assertEquals(OsdSlot.PlayPause, slots.first())
            assertEquals(OsdSlot.Exit, slots.last())
        }
    }

    @Test
    fun `slots never repeat`() {
        val slots = PlayerOsd.slots(flags(hasSubtitles = true, hasDanmaku = true, danmakuEnabled = true))
        assertEquals(slots.size, slots.toSet().size, "重复槽位会让左右键按两次才挪一格")
    }

    @Test
    fun `labels follow the current state`() {
        val playing = flags(playing = true)
        assertEquals("暂停", PlayerOsd.label(OsdSlot.PlayPause, playing, "1080p", "1.0x", "适应"))
        assertEquals(
            "播放",
            PlayerOsd.label(OsdSlot.PlayPause, playing.copy(playing = false), "1080p", "1.0x", "适应"),
        )
        assertEquals("清晰度 1080p", PlayerOsd.label(OsdSlot.Quality, playing, "1080p", "1.0x", "适应"))
        assertEquals("倍速 1.5x", PlayerOsd.label(OsdSlot.Speed, playing, "1080p", "1.5x", "适应"))
        assertEquals("画面 适应", PlayerOsd.label(OsdSlot.Aspect, playing, "1080p", "1.0x", "适应"))
        assertEquals(
            "字幕 开",
            PlayerOsd.label(
                OsdSlot.Subtitle,
                playing.copy(hasSubtitles = true, subtitleOn = true),
                "1080p", "1.0x", "适应",
            ),
        )
        assertEquals(
            "弹幕 关",
            PlayerOsd.label(OsdSlot.DanmakuToggle, playing.copy(hasDanmaku = true), "1080p", "1.0x", "适应"),
        )
        assertEquals("退出", PlayerOsd.label(OsdSlot.Exit, playing, "1080p", "1.0x", "适应"))
    }
}

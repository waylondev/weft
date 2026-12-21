package dev.waylon.weft.tv.player

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 控制条按钮表。
 *
 * 这里每一条对应的都是"在真机上要恰好播到某一种片子才看得见"的问题：
 * 按钮数量随片源伸缩导致位置漂移、低频项占着底栏、播放/退出不在两端导致盲按落空。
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
                OsdSlot.DanmakuToggle,
                OsdSlot.More,
                OsdSlot.Exit,
            ),
            slots,
            "底栏只留随时会按的六项，其余全部进「更多」",
        )
    }

    @Test
    fun `bar length never changes with the source`() {
        // 位置固定才形成肌肉记忆：有字幕、有弹幕都不该让底栏长出一个按钮
        val combos = listOf(
            flags(),
            flags(hasSubtitles = true, subtitleOn = true),
            flags(hasDanmaku = true, danmakuEnabled = true),
            flags(hasSubtitles = true, subtitleOn = true, hasDanmaku = true, danmakuEnabled = true),
        )
        combos.forEach { f ->
            assertEquals(6, PlayerOsd.slots(f).size, "底栏长度必须恒定")
        }
        // 字幕、画面比例、弹幕样式都已从底栏拆掉（枚举里不再有对应槽位），
        // 只保留「更多」这一个入口，底栏因此恒为六格。
        assertEquals(1, PlayerOsd.slots(flags(hasSubtitles = true)).count { it == OsdSlot.More })
    }

    @Test
    fun `danmaku toggle stays even before the list is fetched`() {
        // 弹幕还没加载时按钮消失，用户会以为这一版没有弹幕开关
        assertTrue(OsdSlot.DanmakuToggle in PlayerOsd.slots(flags(hasDanmaku = false)))
    }

    @Test
    fun `seek buttons are gone, keyboard and progress bar own seeking`() {
        val f = flags(hasSubtitles = true, danmakuEnabled = true)
        val labels = PlayerOsd.slots(f).map { PlayerOsd.label(it, f, "720p", "1x", "适应") }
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
        assertEquals(
            "弹幕 关",
            PlayerOsd.label(OsdSlot.DanmakuToggle, playing.copy(hasDanmaku = true), "1080p", "1.0x", "适应"),
        )
        assertEquals("更多", PlayerOsd.label(OsdSlot.More, playing, "1080p", "1.0x", "适应"))
        assertEquals("退出", PlayerOsd.label(OsdSlot.Exit, playing, "1080p", "1.0x", "适应"))
    }
}

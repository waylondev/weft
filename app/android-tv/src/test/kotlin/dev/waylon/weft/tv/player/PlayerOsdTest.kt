package dev.waylon.weft.tv.player

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 控制条按钮表。
 *
 * 这里每一条对应的都是"在真机上要恰好播到某一种片子才看得见"的问题：
 * 按钮数量随片源伸缩导致位置漂移、低频项占着底栏、播放/退出不在两端导致盲按落空，
 * 以及「源根本没有弹幕能力却放一个永远空转的弹幕开关」这种假入口。
 */
class PlayerOsdTest {

    private fun flags(
        playing: Boolean = true,
        hasSubtitles: Boolean = false,
        subtitleOn: Boolean = false,
        danmakuSupported: Boolean = false,
        danmakuEnabled: Boolean = false,
        speedSupported: Boolean = true,
        canPrev: Boolean = false,
        canNext: Boolean = false,
    ) = OsdFlags(
        playing = playing,
        hasSubtitles = hasSubtitles,
        subtitleOn = subtitleOn,
        danmakuSupported = danmakuSupported,
        danmakuEnabled = danmakuEnabled,
        speedSupported = speedSupported,
        canPrev = canPrev,
        canNext = canNext,
    )

    @Test
    fun `source without danmaku capability gets the five baseline buttons`() {
        // PeerTube / Archive 等未实现 DanmakuProvider 的源：不放假弹幕按钮，底栏五格。
        val slots = PlayerOsd.slots(flags())
        assertEquals(
            listOf(
                OsdSlot.PlayPause,
                OsdSlot.Quality,
                OsdSlot.Speed,
                OsdSlot.More,
                OsdSlot.Exit,
            ),
            slots,
            "无弹幕能力的源只留随时会按的五项，弹幕入口缺席而不是置灰占位",
        )
        assertFalse(OsdSlot.DanmakuToggle in slots)
    }

    @Test
    fun `non seekable live content hides the speed slot but keeps both anchors`() {
        // 直播无 DVR 回看：倍速对直播流无意义，槽位缺席；播放/退出两端锚定不变，遥控器焦点导航不塌。
        val slots = PlayerOsd.slots(flags(speedSupported = false))
        assertFalse(OsdSlot.Speed in slots)
        assertEquals(OsdSlot.PlayPause, slots.first())
        assertEquals(OsdSlot.Exit, slots.last())
        // 点播默认仍保留倍速，不影响既有底栏。
        assertTrue(OsdSlot.Speed in PlayerOsd.slots(flags()))
    }

    @Test
    fun `danmaku capable source always keeps six slots regardless of loading or toggle`() {
        // 同一弹幕能力的源内，槽位不随弹幕列表是否加载、开关是否打开而伸缩，位置固定成肌肉记忆。
        val combos = listOf(
            flags(danmakuSupported = true, danmakuEnabled = false),
            flags(danmakuSupported = true, danmakuEnabled = true),
            flags(hasSubtitles = true, subtitleOn = true, danmakuSupported = true, danmakuEnabled = true),
            flags(hasSubtitles = true, subtitleOn = true, danmakuSupported = true, danmakuEnabled = false),
        )
        combos.forEach { f ->
            val slots = PlayerOsd.slots(f)
            assertEquals(6, slots.size, "弹幕能力源底栏长度必须恒定为六格")
            assertTrue(OsdSlot.DanmakuToggle in slots, "弹幕入口在列表加载前/关闭时都要保留")
        }
        // 字幕、画面比例、弹幕样式都已从底栏拆掉（枚举里不再有对应槽位），只保留「更多」这一个入口。
        assertEquals(
            1,
            PlayerOsd.slots(flags(hasSubtitles = true, danmakuSupported = true)).count { it == OsdSlot.More },
        )
    }

    @Test
    fun `subtitle capability never changes the bar length`() {
        // 字幕入口收在「更多」：有没有字幕轨都不该让底栏长出按钮。
        val without = PlayerOsd.slots(flags(danmakuSupported = true))
        val withSubs = PlayerOsd.slots(flags(hasSubtitles = true, subtitleOn = true, danmakuSupported = true))
        assertEquals(without, withSubs)
    }

    @Test
    fun `seek buttons are gone, keyboard and progress bar own seeking`() {
        val f = flags(hasSubtitles = true, danmakuSupported = true, danmakuEnabled = true)
        val labels = PlayerOsd.slots(f).map { PlayerOsd.label(it, f, "720p", "1x", "适应") }
        assertFalse(labels.any { it.contains("10 秒") }, "进度条 + 左右双击/方向键已经覆盖快进快退")
    }

    @Test
    fun `prev next slots appear only with a real queue and sit after play`() {
        // 没有真实队列（只有当前一项）：不渲染上/下一个，避免点了没反应的占位按钮。
        val empty = PlayerOsd.slots(flags())
        assertFalse(OsdSlot.Prev in empty)
        assertFalse(OsdSlot.Next in empty)

        // 队列中间：两枚都在，顺序紧跟播放键，且不挪动两端锚点。
        val middle = PlayerOsd.slots(flags(canPrev = true, canNext = true))
        assertEquals(
            listOf(
                OsdSlot.PlayPause, OsdSlot.Prev, OsdSlot.Next,
                OsdSlot.Quality, OsdSlot.Speed, OsdSlot.More, OsdSlot.Exit,
            ),
            middle,
        )
        assertEquals(OsdSlot.PlayPause, middle.first())
        assertEquals(OsdSlot.Exit, middle.last())

        // 队首只有"下一个"、队尾只有"上一个"：边界方向缺席而不是置灰占位。
        val head = PlayerOsd.slots(flags(canNext = true))
        assertFalse(OsdSlot.Prev in head)
        assertTrue(OsdSlot.Next in head)
        val tail = PlayerOsd.slots(flags(canPrev = true))
        assertTrue(OsdSlot.Prev in tail)
        assertFalse(OsdSlot.Next in tail)
    }

    @Test
    fun `prev next labels are stable`() {
        val f = flags(canPrev = true, canNext = true)
        assertEquals("上一个", PlayerOsd.label(OsdSlot.Prev, f, "1080p", "1x", "适应"))
        assertEquals("下一个", PlayerOsd.label(OsdSlot.Next, f, "1080p", "1x", "适应"))
    }

    @Test
    fun `play and exit anchor both ends for every capability combination`() {
        // 遥控器往左扫到底必须是播放/暂停、往右扫到底必须是退出，玩家才敢盲按；
        // 弹幕按钮的有无只能改变中间槽位，不能挪动两端。
        listOf(
            flags(),
            flags(hasSubtitles = true, danmakuSupported = true, danmakuEnabled = true),
        ).forEach { f ->
            val slots = PlayerOsd.slots(f)
            assertEquals(OsdSlot.PlayPause, slots.first())
            assertEquals(OsdSlot.Exit, slots.last())
        }
    }

    @Test
    fun `slots never repeat`() {
        val slots = PlayerOsd.slots(
            flags(hasSubtitles = true, danmakuSupported = true, danmakuEnabled = true),
        )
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
            PlayerOsd.label(
                OsdSlot.DanmakuToggle,
                playing.copy(danmakuSupported = true, danmakuEnabled = false),
                "1080p",
                "1.0x",
                "适应",
            ),
        )
        assertEquals(
            "弹幕 开",
            PlayerOsd.label(
                OsdSlot.DanmakuToggle,
                playing.copy(danmakuSupported = true, danmakuEnabled = true),
                "1080p",
                "1.0x",
                "适应",
            ),
        )
        assertEquals("更多", PlayerOsd.label(OsdSlot.More, playing, "1080p", "1.0x", "适应"))
        assertEquals("退出", PlayerOsd.label(OsdSlot.Exit, playing, "1080p", "1.0x", "适应"))
    }
}

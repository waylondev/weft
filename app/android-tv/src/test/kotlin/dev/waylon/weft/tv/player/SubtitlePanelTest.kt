package dev.waylon.weft.tv.player

import dev.waylon.weft.core.model.SubtitleTrack
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 字幕面板。
 *
 * 重点守住一条：**任何时刻最多只有一行是选中的**。
 * 多语言轨的片子（内嵌中日/中英）很容易出现"两三个勾"，那行代码不测就会退回去。
 */
class SubtitlePanelTest {

    private fun track(language: String, label: String = "") =
        SubtitleTrack(url = "https://example.invalid/$language.vtt", language = language, label = label)

    @Test
    fun `no subtitle at all still offers an off row`() {
        // 这种片子本来就不该有字幕入口（由 PlayerOsd 拦掉），真递进来也只给一行"关闭"，
        // 绝不能出现空面板——空面板在遥控器上是一片死区，按什么都没反馈
        val entries = SubtitlePanel.entries(emptyList(), emptyList(), enabled = true, customIndex = -1, embeddedLanguage = null)
        assertEquals(1, entries.size)
        assertEquals(SubtitleKind.Off, entries.first().kind)
    }

    @Test
    fun `two embedded tracks never both look selected`() {
        val embedded = listOf(track("zh-Hans", "简体中文"), track("ja", "日本語"))
        val entries = SubtitlePanel.entries(
            documents = emptyList(),
            embedded = embedded,
            enabled = true,
            customIndex = -1,
            embeddedLanguage = "ja",
        )
        val chosen = entries.filter { it.selected }
        assertEquals(1, chosen.size, "两条内置轨同时打勾，用户根本不知道在放哪条")
        assertEquals("日本語", chosen.first().label)
        assertEquals("ja", chosen.first().language)
    }

    @Test
    fun `single embedded track shows as selected when unlocked`() {
        val embedded = listOf(track("zh-Hans", "简体中文"))
        val language = SubtitlePanel.effectiveEmbeddedLanguage(embedded, enabled = true, customIndex = -1, locked = null)
        assertEquals("zh-Hans", language, "只有一条轨却没勾，用户会以为字幕坏了")
        val entries = SubtitlePanel.entries(emptyList(), embedded, enabled = true, customIndex = -1, language)
        assertTrue(entries.single { it.kind == SubtitleKind.Embedded }.selected)
    }

    @Test
    fun `turn off wins over a locked language`() {
        assertEquals(
            null,
            SubtitlePanel.effectiveEmbeddedLanguage(
                listOf(track("zh-Hans"), track("ja")),
                enabled = false,
                customIndex = -1,
                locked = "zh-Hans",
            ),
            "字幕关了就不该再有任何内置轨被点亮",
        )
    }

    @Test
    fun `custom document wins over embedded`() {
        val entries = SubtitlePanel.entries(
            documents = listOf(SubtitleDocument("中文字幕 · 128 句"), SubtitleDocument("英文字幕 · 120 句")),
            embedded = listOf(track("zh-Hans")),
            enabled = false, // 选自绘字幕时内置轨是关的
            customIndex = 1,
            embeddedLanguage = null,
        )
        val chosen = entries.filter { it.selected }
        assertEquals(1, chosen.size)
        assertEquals("英文字幕 · 120 句", chosen.first().label)
        assertEquals(SubtitleKind.Custom, chosen.first().kind)
        assertEquals(1, chosen.first().index)
        assertFalse(entries.first().selected, "选了自绘字幕，关闭那一行就不该还亮着")
    }

    @Test
    fun `order is off then custom then embedded`() {
        val entries = SubtitlePanel.entries(
            documents = listOf(SubtitleDocument("自绘 · 10 句")),
            embedded = listOf(track("zh-Hans", "简体中文")),
            enabled = true,
            customIndex = -1,
            embeddedLanguage = "zh-Hans",
        )
        assertEquals(
            listOf(SubtitleKind.Off, SubtitleKind.Custom, SubtitleKind.Embedded),
            entries.map { it.kind },
            "关闭必须在最上面，选自绘在内置之前",
        )
    }

    @Test
    fun `blank track metadata falls back to readable text`() {
        assertEquals("默认字幕", SubtitlePanel.trackLabel(track("", "")))
        assertEquals("zh-Hans", SubtitlePanel.trackLabel(track("zh-Hans", "")))
        assertEquals("简体中文", SubtitlePanel.trackLabel(track("zh-Hans", "简体中文")))
    }

    @Test
    fun `no embedded track means no locked language`() {
        assertNull(SubtitlePanel.effectiveEmbeddedLanguage(emptyList(), enabled = true, customIndex = -1, locked = "zh-Hans"))
    }
}

package dev.waylon.weft.ui.tv

import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.MediaItem
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SectionRowBadgeTest {

    private fun item(badge: String?, id: String = "v1") = MediaItem(
        id = MediaId("bilibili", id),
        title = "t-$id",
        badge = badge,
    )

    @Test
    fun `整行同一个来源时不挂角标`() {
        val items = listOf(item("B站", "a"), item("B站", "b"), item("B站", "c"))
        assertFalse(shouldShowBadges(items))
    }

    @Test
    fun `一行里来源不同才挂角标`() {
        val items = listOf(item("B站", "a"), item("Archive", "b"))
        assertTrue(shouldShowBadges(items))
    }

    @Test
    fun `没有角标的条目不影响判定`() {
        val items = listOf(item("B站", "a"), item(null, "b"), item("  ", "c"))
        assertFalse(shouldShowBadges(items))
    }

    @Test
    fun `空行不挂角标`() {
        assertFalse(shouldShowBadges(emptyList()))
    }
}

package dev.waylon.weft.tv.ui

import dev.waylon.weft.core.model.Episode
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 直播播单「左分组 / 右频道」的分组与过滤规则。
 *
 * 分组聚合是纯函数：上游 M3U 的 group-title 缺失、空白、重复顺序都在这里收口，
 * 不把这些分支散进 Composable，遥控器焦点与过滤状态也因此可测。
 */
class ChannelGroupsTest {

    private fun ep(id: String, group: String? = null) =
        Episode(id = id, title = id, index = 0, subtitle = group)

    @Test
    fun `空播单只有全部且计数为零`() {
        val groups = buildChannelGroups(emptyList())
        assertEquals(1, groups.size)
        assertEquals(GROUP_ALL, groups.single().key)
        assertEquals(0, groups.single().count)
        assertTrue(channelsForGroup(emptyList(), GROUP_ALL).isEmpty())
    }

    @Test
    fun `缺失或空白分组归入未分类`() {
        val groups = buildChannelGroups(listOf(ep("a"), ep("b", "  "), ep("c", null)))
        val ungrouped = groups.first { it.key == GROUP_UNGROUPED }
        assertEquals("未分类", ungrouped.label)
        assertEquals(3, ungrouped.count)
    }

    @Test
    fun `分组按首次出现排序且全部计数为频道总数`() {
        val eps = listOf(
            ep("1", "新闻"),
            ep("2", "体育"),
            ep("3", "新闻"),
            ep("4", "电影"),
        )
        val groups = buildChannelGroups(eps)
        assertEquals(
            listOf(GROUP_ALL, "新闻", "体育", "电影"),
            groups.map { it.key },
        )
        assertEquals(4, groups.first().count)
        assertEquals(2, groups.first { it.key == "新闻" }.count)
        assertEquals(1, groups.first { it.key == "体育" }.count)
        assertEquals(1, groups.first { it.key == "电影" }.count)
    }

    @Test
    fun `按分组过滤保持原顺序，全部返回完整列表`() {
        val eps = listOf(ep("1", "新闻"), ep("2", "体育"), ep("3", "新闻"))
        assertEquals(listOf("1", "3"), channelsForGroup(eps, "新闻").map { it.id })
        assertEquals(listOf("1", "2", "3"), channelsForGroup(eps, GROUP_ALL).map { it.id })
        assertTrue(channelsForGroup(eps, "不存在的分组").isEmpty())
    }
}

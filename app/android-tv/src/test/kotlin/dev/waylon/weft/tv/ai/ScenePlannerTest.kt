package dev.waylon.weft.tv.ai

import dev.waylon.weft.core.ai.SearchIntent
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.MediaItem
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 片单装配。
 *
 * 这里测的不是"排得好看"，而是三条会影响信任的规则：
 * 搜不到就不出现、同一个视频不重复、一行都没有就不占位。
 */
class ScenePlannerTest {

    private fun item(id: String, title: String = id) =
        MediaItem(id = MediaId("bilibili", id), title = title)

    private fun intent(word: String) = SearchIntent(keywords = word)

    @Test
    fun `rows follow the intent order and skip empty results`() = runTest {
        val rows = ScenePlanner.build(
            listOf(intent("猫"), intent("没有结果的词"), intent("狗")),
        ) { intent ->
            when (intent.keywords) {
                "猫" -> listOf(item("a"), item("b"))
                "狗" -> listOf(item("c"))
                else -> emptyList()
            }
        }
        assertEquals(listOf("猫", "狗"), rows.map { it.intent.keywords }, "搜不到词不占位")
        assertEquals(2, rows[0].items.size)
    }

    @Test
    fun `a failing search only loses its own row`() = runTest {
        val rows = ScenePlanner.build(listOf(intent("猫"), intent("会失败"), intent("狗"))) { intent ->
            if (intent.keywords == "会失败") error("网络断了") else listOf(item(intent.keywords))
        }
        assertEquals(listOf("猫", "狗"), rows.map { it.intent.keywords })
    }

    @Test
    fun `same video never appears twice across rows`() = runTest {
        val shared = item("hot")
        val rows = ScenePlanner.build(listOf(intent("放松"), intent("治愈"))) { intent ->
            when (intent.keywords) {
                "放松" -> listOf(shared, item("only-a"))
                else -> listOf(shared, item("only-b"))
            }
        }
        assertEquals(2, rows.size)
        assertEquals(listOf("hot", "only-a"), rows[0].items.map { it.id.value })
        assertEquals(listOf("only-b"), rows[1].items.map { it.id.value }, "撞到同一条热门时后一行让位")
    }

    @Test
    fun `a row made entirely of already-seen items disappears`() = runTest {
        val rows = ScenePlanner.build(listOf(intent("a"), intent("b"))) { listOf(item("same")) }
        assertEquals(1, rows.size, "第二行全是重复内容时，不留一行空白占着屏幕")
    }

    @Test
    fun `caps rows and items per row`() = runTest {
        val intents = (1..9).map { intent("词$it") }
        val rows = ScenePlanner.build(intents) { intent ->
            (1..30).map { item("${intent.keywords}-$it") }
        }
        assertEquals(ScenePlanner.MAX_ROWS, rows.size)
        assertTrue(rows.all { it.items.size == ScenePlanner.MAX_PER_ROW })
    }

    @Test
    fun `all failed searches produce an empty plan, not a fake one`() = runTest {
        val rows = ScenePlanner.build(listOf(intent("a"), intent("b"))) { error("boom") }
        assertTrue(rows.isEmpty(), "全搜不到就是空片单，界面自己说没搜到，不能补占位")
    }

    @Test
    fun `blank intent is skipped without calling search`() = runTest {
        var calls = 0
        ScenePlanner.build(listOf(SearchIntent(keywords = "  "), intent("猫"))) {
            calls++
            listOf(item("x"))
        }
        assertEquals(1, calls, "空词不该浪费一次请求")
    }
}

package dev.waylon.weft.tv.ai

import dev.waylon.weft.core.ai.SearchIntent
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.model.ProviderError
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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

    @Test
    fun `a blocked search is reported as blocked, not as an empty word`() = runTest {
        val outcome = ScenePlanner.planStreaming(
            intents = listOf(intent("猫"), intent("被拦"), intent("没有")),
            search = { intent ->
                when (intent.keywords) {
                    "猫" -> listOf(item("a"))
                    "被拦" -> throw ProviderError.RateLimited(message = "风控拦截")
                    else -> emptyList()
                }
            },
            onRow = {},
        )
        assertEquals(listOf("猫"), outcome.rows.map { it.intent.keywords })
        assertEquals(1, outcome.failures.size, "只有真抛错的词才算失败")
        assertTrue(outcome.failures.single().blocked, "412 要和\"搜不到\"分开报")
    }

    @Test
    fun `rows are handed over one by one, in intent order`() = runTest {
        val handed = mutableListOf<String>()
        val outcome = ScenePlanner.planStreaming(
            intents = listOf(intent("一"), intent("二"), intent("三")),
            search = { intent -> listOf(item(intent.keywords)) },
            onRow = { row -> handed += row.intent.keywords },
        )
        assertEquals(listOf("一", "二", "三"), handed, "每排出一行立刻交出，顺序仍是模型给的顺序")
        assertEquals(3, outcome.rows.size)
    }

    @Test
    fun `a cancelled wave stops searching further waves`() = runTest {
        val intents = (1..9).map { intent("词$it") }
        var calls = 0
        ScenePlanner.planStreaming(
            intents = intents,
            search = { intent ->
                calls++
                (1..ScenePlanner.MAX_PER_ROW).map { item("${intent.keywords}-$it") }
            },
            onRow = {},
        )
        // 发车按波走：排满第 5 行时，同一波里已经发出的那一路收不回来，
        // 但之后的波一个都不会再发。所以请求数少于词数，且不超过 MAX_ROWS + 一波。
        assertTrue(calls < intents.size, "够 MAX_ROWS 行就不再往下搜（实际 $calls 次 / ${intents.size} 个词）")
        assertTrue(calls <= ScenePlanner.MAX_ROWS + ScenePlanner.WAVE, "最多多打一波的量")
    }

    @Test
    fun `a timed out search loses only its own row`() = runTest {
        // 超时是 CancellationException 的子类，最容易被误当成"页面被关掉"而中断整轮；
        // 真机上的表现就是永远停在"正在编排"。这里把它钉住。
        val outcome = ScenePlanner.planStreaming(
            intents = listOf(intent("慢"), intent("快")),
            search = { intent ->
                if (intent.keywords == "慢") withTimeout(10) { delay(5_000) }
                listOf(item(intent.keywords))
            },
            onRow = {},
        )
        assertEquals(listOf("快"), outcome.rows.map { it.intent.keywords }, "超时只丢自己那一行")
        assertEquals(1, outcome.failures.size)
        assertFalse(outcome.failures.single().blocked, "超时不是风控")
    }
}

package dev.waylon.weft.tv.ui

import dev.waylon.weft.ui.tv.FocusRecovery
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 「补落点」的时序与放弃条件。
 *
 * 这块以前是三处裸 `delay + repeat` 循环（换页 / 同页重选 / 页内入口），
 * 每一次焦点回归都只能靠真机手感发现。这里把三件最容易反复出事的事固定下来：
 * 1. 一拿到落点必须**立刻**收手，不能继续往用户正在用的焦点上怼；
 * 2. 拿不到要有上限，超了就把选择权还给用户，而不是无限抢；
 * 3. 节奏（先快后稳）不许随手改——改了这里会红。
 */
class FocusRecoveryTest {

    @Test
    fun `stops as soon as the content area takes the focus`() = runTest {
        var focus = false
        var demands = 0
        val pauses = mutableListOf<Long>()

        val result = FocusRecovery.PageChange.recover(
            pause = { pauses += it },
            demand = {
                demands++
                if (demands == 1) focus = true // 第一次就接住了
            },
            hasContentFocus = { focus },
        )

        assertEquals(FocusRecovery.Stop.Landed, result.stop)
        assertEquals(1, demands, "接住之后不许再要第二次，那会把焦点从用户手里拽回来")
        // 先等动画、再清焦点、再等稳住：这两段不能省，否则会跟换页动画抢
        assertEquals(listOf(90L, 240L), pauses)
    }

    @Test
    fun `keeps asking while the page has nothing, then lands`() = runTest {
        var demands = 0
        var focus = false

        val result = FocusRecovery.PageChange.recover(
            pause = { },
            demand = {
                demands++
                if (demands == 3) focus = true
            },
            hasContentFocus = { focus },
        )

        assertEquals(FocusRecovery.Stop.Landed, result.stop)
        assertEquals(3, demands)
    }

    @Test
    fun `gives up at the budget instead of fighting the user forever`() = runTest {
        val pauses = mutableListOf<Long>()

        val result = FocusRecovery.PageChange.recover(
            pause = { pauses += it },
            demand = { },
            hasContentFocus = { false }, // 页面永远不接
        )

        assertEquals(FocusRecovery.Stop.Exhausted, result.stop)
        assertEquals(FocusRecovery.PageChange.maxAsks, result.asks)
        assertEquals(1_830L, result.elapsedMs, "换页补落点的总耐心是 1.83s，和真机调出来的手感一致")
        assertEquals(1_830L, pauses.sum())
        // 节奏：90 起步、240 稳住、之后每 150 追问
        assertEquals(90L, pauses.first())
        assertEquals(240L, pauses[1])
        assertTrue(pauses.drop(2).all { it == 150L })
    }

    @Test
    fun `an async page without an entry never gets asked twice`() = runTest {
        // 详情页这类要等接口的页面：数据回来之前页面上没有"主操作"，
        // 补落点无处可落。以前会在这里跑满 11 轮 clearFocus(force)，
        // 把用户刚按下的焦点抢走再还回去；现在一次都不发。
        var demands = 0
        val pauses = mutableListOf<Long>()

        val result = FocusRecovery.PageChange.recover(
            pause = { pauses += it },
            demand = { demands++ },
            hasContentFocus = { false },
            hasEntry = { false },
        )

        assertEquals(FocusRecovery.Stop.NoEntry, result.stop)
        assertEquals(0, demands, "没有入口就别清焦点")
        assertEquals(listOf(90L), pauses, "只等换页动画那一下，之后立刻收手")
    }

    @Test
    fun `nav reselect is quicker than a page change`() {
        assertEquals(1_160L, FocusRecovery.NavReselect.budgetMs)
        assertTrue(FocusRecovery.NavReselect.budgetMs < FocusRecovery.PageChange.budgetMs)
        // 旧实现是 160 + 5×160（最后一次等待没有任何后续动作，白等）；这里收成 800：同样问 5 次，少一段空等
        assertEquals(800L, FocusRecovery.PageEntry.budgetMs, "页内入口只等首屏数据，不该等满两秒")
    }

    @Test
    fun `shouldAsk is the single place that decides`() {
        val p = FocusRecovery.PageChange
        // 已经有落点：一次都不该再问
        assertFalse(p.shouldAsk(asksDone = 1, hasContentFocus = true, elapsedMs = 0))
        // 名额用满
        assertFalse(p.shouldAsk(asksDone = p.maxAsks, hasContentFocus = false, elapsedMs = 0))
        // 超预算
        assertFalse(p.shouldAsk(asksDone = 1, hasContentFocus = false, elapsedMs = p.budgetMs + 1))
        // 还能问
        assertTrue(p.shouldAsk(asksDone = 1, hasContentFocus = false, elapsedMs = p.budgetMs))
    }

    @Test
    fun `page entry with no focus information still stops at its own budget`() = runTest {
        var demands = 0
        val result = FocusRecovery.PageEntry.recover(
            pause = { },
            demand = { demands++ },
            // 页内入口这一层拿不到"内容区是否已落点"，只能问满为止——但必须有满的时候
            hasContentFocus = { false },
        )
        assertEquals(FocusRecovery.Stop.Exhausted, result.stop)
        assertEquals(5, demands)
    }
}

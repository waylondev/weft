package dev.waylon.weft.tv.ui

import kotlin.test.assertEquals
import org.junit.Test

/**
 * 热搜榜按行配对的名次测试：锁住「左右连续、逐行递增」，
 * 防止回退成先填满左列再填右列（首屏被最近搜索挤占、左列底部折到屏外时，
 * 右列却从更后的名次开始，看起来像缺了一个号）。
 */
class HotRankRowsTest {

    private val words = (1..11).map { "词$it" }

    @Test
    fun twoColumns_evenCount_pairsContiguousRanksByRow() {
        val rows = hotRankRows(words.take(10), columns = 2)

        assertEquals(5, rows.size)
        assertEquals(
            listOf(
                listOf(1 to "词1", 2 to "词2"),
                listOf(3 to "词3", 4 to "词4"),
                listOf(5 to "词5", 6 to "词6"),
                listOf(7 to "词7", 8 to "词8"),
                listOf(9 to "词9", 10 to "词10"),
            ),
            rows,
        )
    }

    @Test
    fun twoColumns_oddCount_lastRowHasSingleRankAndRanksAreComplete() {
        val rows = hotRankRows(words, columns = 2)

        assertEquals(6, rows.size)
        assertEquals(listOf(11 to "词11"), rows.last())
        // 展平后名次严格 1..11，不重不漏
        assertEquals((1..11).toList(), rows.flatten().map { it.first })
        // 名次与关键词一一对应
        rows.flatten().forEach { (rank, keyword) ->
            assertEquals("词$rank", keyword)
        }
    }

    @Test
    fun oneColumn_eachRowSingleAndSequential() {
        val rows = hotRankRows(words.take(3), columns = 1)

        assertEquals(
            listOf(listOf(1 to "词1"), listOf(2 to "词2"), listOf(3 to "词3")),
            rows,
        )
    }

    @Test
    fun empty_returnsNoRows() {
        assertEquals(emptyList(), hotRankRows(emptyList(), columns = 2))
    }
}

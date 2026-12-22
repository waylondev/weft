package dev.waylon.weft.tv.ui

import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.store.HistoryEntry
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WatchedFilterTest {

    private fun item(bvid: String) = MediaItem(
        id = MediaId("bilibili", bvid),
        title = "视频 $bvid",
    )

    private fun history(
        bvid: String,
        positionMs: Long,
        durationMs: Long,
    ) = HistoryEntry(
        providerId = "bilibili",
        mediaId = bvid,
        title = "视频 $bvid",
        positionMs = positionMs,
        durationMs = durationMs,
    )

    @Test
    fun `播过的都进 seen，不管看了多少`() {
        val keys = WatchedFilter.seenKeys(
            listOf(
                history("BV1", 258_000, 260_000), // 几乎看完
                history("BV2", 120_000, 600_000), // 只看了两分钟
            ),
        )
        assertTrue("bilibili:BV1" in keys)
        assertTrue("bilibili:BV2" in keys, "播过就算见过，接续的地方是「继续观看」")
    }

    @Test
    fun `首页过滤去掉所有播过的条目`() {
        val items = listOf(item("BV1"), item("BV2"), item("BV3"))
        val seen = WatchedFilter.seenKeys(
            listOf(
                history("BV1", 259_000, 260_000),
                history("BV3", 10_000, 260_000),
            ),
        )
        val left = WatchedFilter.visible(items, seen).map { it.id.value }
        assertEquals(listOf("BV2"), left)
    }

    @Test
    fun `没有历史时原样返回`() {
        val items = listOf(item("BV1"), item("BV2"))
        assertEquals(items, WatchedFilter.visible(items, emptySet()))
    }

    @Test
    fun `脏历史（空标题）不参与过滤`() {
        // 老版本写入的调试直达记录没有标题，不能因为它把正常内容藏起来
        val dirty = HistoryEntry(
            providerId = "bilibili",
            mediaId = "BV9",
            title = "",
            positionMs = 100,
            durationMs = 100,
        )
        assertTrue(WatchedFilter.seenKeys(listOf(dirty)).isEmpty())
    }
}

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
    fun `看完的视频被判为已看`() {
        val keys = WatchedFilter.keys(listOf(history("BV1", 258_000, 260_000)))
        assertTrue("bilibili:BV1" in keys)
    }

    @Test
    fun `看了两分钟就退出来的不算看过`() {
        // 中途退出说明还想看，首页要留着它，否则用户再也找不回来
        val keys = WatchedFilter.keys(listOf(history("BV2", 120_000, 600_000)))
        assertTrue(keys.isEmpty(), "只看了一部分不该被藏起来，实际 $keys")
    }

    @Test
    fun `首页过滤只去掉已看的条目`() {
        val items = listOf(item("BV1"), item("BV2"), item("BV3"))
        val watched = WatchedFilter.keys(
            listOf(
                history("BV1", 259_000, 260_000),
                history("BV3", 10_000, 260_000),
            ),
        )
        val left = WatchedFilter.visible(items, watched).map { it.id.value }
        assertEquals(listOf("BV2", "BV3"), left)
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
        assertTrue(WatchedFilter.keys(listOf(dirty)).isEmpty())
    }
}

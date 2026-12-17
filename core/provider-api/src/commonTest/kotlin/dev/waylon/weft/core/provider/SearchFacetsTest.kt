package dev.waylon.weft.core.provider

import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.MediaItem
import kotlin.test.Test
import kotlin.test.assertEquals

class SearchFacetsTest {

    private fun item(provider: String, value: String) = MediaItem(
        id = MediaId(provider, value),
        title = "$provider-$value",
    )

    @Test
    fun countsKeepRegistrationOrderAndDropEmptySources() {
        val items = listOf(
            item("bili", "1"),
            item("bili", "2"),
            item("peertube", "3"),
        )
        // archive 一条没命中，就不该出现在筛选条上（点了必然是空页）
        assertEquals(
            listOf("bili" to 2, "peertube" to 1),
            SearchFacets.countBySource(items, order = listOf("bili", "archive", "peertube")),
        )
    }

    @Test
    fun unknownSourcesAreAppendedNotDropped() {
        val items = listOf(item("bili", "1"), item("mystery", "2"))
        assertEquals(
            listOf("bili" to 1, "mystery" to 1),
            SearchFacets.countBySource(items, order = listOf("bili")),
        )
    }

    @Test
    fun filterBySource() {
        val items = listOf(item("bili", "1"), item("peertube", "2"), item("bili", "3"))
        assertEquals(listOf("bili-1", "bili-3"), SearchFacets.filter(items, "bili").map { it.title })
        assertEquals(3, SearchFacets.filter(items, null).size)
        assertEquals(emptyList(), SearchFacets.filter(items, "archive"))
    }
}

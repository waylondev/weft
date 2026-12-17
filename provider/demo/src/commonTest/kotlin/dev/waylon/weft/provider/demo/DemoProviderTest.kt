package dev.waylon.weft.provider.demo

import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.Quality
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DemoProviderTest {

    private val provider = DemoProvider()

    @Test
    fun home_exposesTwoSectionsWithSixItems() = runTest {
        val sections = provider.home()
        assertEquals(2, sections.size)
        assertEquals(6, sections.sumOf { it.items.size })
    }

    @Test
    fun everyItemResolvesToPlayableCandidates() = runTest {
        DemoCatalog.items.forEach { item ->
            val spec = provider.resolve(MediaId(provider.id, item.id), Quality.AUTO)
            assertTrue(spec.candidates.isNotEmpty(), "item ${item.id} 无候选")
        }
    }

    @Test
    fun search_matchesTitleCaseInsensitively() = runTest {
        val hits = provider.search("big buck", 1).items
        assertEquals(2, hits.size)
        assertTrue(hits.all { it.title.contains("big buck", ignoreCase = true) })
        assertTrue(provider.search("  ", 1).items.isEmpty())
    }

    @Test
    fun unknownIdRaisesNotFound() = runTest {
        assertFailsWith<dev.waylon.weft.core.model.ProviderError.NotFound> {
            provider.detail(MediaId(provider.id, "nope"))
        }
    }
}

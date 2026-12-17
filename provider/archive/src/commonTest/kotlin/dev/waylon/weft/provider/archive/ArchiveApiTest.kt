package dev.waylon.weft.provider.archive

import dev.waylon.weft.core.model.Container
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ArchiveApiTest {

    private val searchFixture = """
        {
          "responseHeader": {"status": 0},
          "response": {
            "numFound": 2,
            "start": 0,
            "docs": [
              {"identifier": "night_of_the_living_dead", "title": "Night of the Living Dead",
               "year": "1968", "creator": "George A. Romero", "downloads": 12345,
               "description": "<p>A classic.</p>", "subject": ["Horror", "Public Domain"]},
              {"identifier": "metropolis", "title": ["Metropolis"], "year": "1927-01-10",
               "downloads": "999", "subject": "Sci-Fi; Silent"}
            ]
          }
        }
    """.trimIndent()

    private val metadataFixture = """
        {
          "metadata": {"identifier": "night_of_the_living_dead"},
          "files": [
            {"name": "night_512kb.mp4", "format": "MPEG4", "size": "300000000"},
            {"name": "night.mp4", "format": "h.264", "size": "900000000", "height": "720"},
            {"name": "night.ogv", "format": "Ogg Video"},
            {"name": "night_thumb.jpg", "format": "JPEG Thumb"}
          ]
        }
    """.trimIndent()

    @Test
    fun parseSearch_handlesArrayAndStringFields() {
        val docs = ArchiveApi.parseSearch(searchFixture)
        assertEquals(2, docs.size)
        assertEquals("Night of the Living Dead", docs[0].title)
        assertEquals(1968, docs[0].year)
        assertEquals(listOf("Horror", "Public Domain"), docs[0].subjects)
        assertTrue(docs[0].summary!!.startsWith("A classic"))
        assertEquals(1927, docs[1].year)
        assertEquals(listOf("Sci-Fi", "Silent"), docs[1].subjects)
    }

    @Test
    fun parseFiles_keepsOnlyMp4AndSortsByHeight() {
        val candidates = ArchiveApi.parseFiles(metadataFixture)
        assertEquals(2, candidates.size)
        assertEquals(720, candidates.first().height)
        assertTrue(candidates.first().url.endsWith("/night.mp4"))
        assertEquals(Container.PROGRESSIVE, candidates.first().container)
    }

    @Test
    fun parseFiles_returnsEmptyWhenNoMp4() {
        val body = """{"files": [{"name": "a.ogv", "format": "Ogg Video"}]}"""
        assertTrue(ArchiveApi.parseFiles(body).isEmpty())
    }

    @Test
    fun percentEncode_escapesReservedCharacters() {
        assertEquals("a%20b", ArchiveApi.percentEncode("a b"))
        assertEquals("x%26y", ArchiveApi.percentEncode("x&y"))
        assertEquals("a-b_c.d~e", ArchiveApi.percentEncode("a-b_c.d~e"))
    }

    @Test
    fun posterUrl_usesImageService() {
        assertEquals("https://archive.org/services/img/metropolis", ArchiveApi.posterUrl("metropolis"))
    }
}

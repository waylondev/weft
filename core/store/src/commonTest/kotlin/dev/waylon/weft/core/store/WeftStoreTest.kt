package dev.waylon.weft.core.store

import dev.waylon.weft.core.model.Quality
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun tempRoot(): okio.Path =
    "/tmp/weft-store-test-${Random.nextLong()}".toPath()

private fun entry(id: String, position: Long = 1_000) = HistoryEntry(
    providerId = "demo",
    mediaId = id,
    title = "title-$id",
    positionMs = position,
    durationMs = 10_000,
)

class WeftStoreTest {

    @Test
    fun recordProgress_isPersistedAcrossInstances() = runTest {
        val root = tempRoot()
        val store = WeftStore(root, nowMs = { 42L })
        store.load()
        store.recordProgress(entry("a"))

        val reopened = WeftStore(root, nowMs = { 43L })
        reopened.load()
        val restored = reopened.history.value.single()
        assertEquals("a", restored.mediaId)
        assertEquals(42L, restored.updatedAt)
    }

    @Test
    fun recordProgress_deduplicatesAndKeepsLatestFirst() = runTest {
        val store = WeftStore(tempRoot(), nowMs = { 1L })
        store.load()
        store.recordProgress(entry("a", 1_000))
        store.recordProgress(entry("b", 2_000))
        store.recordProgress(entry("a", 5_000))

        val history = store.history.value
        assertEquals(2, history.size)
        assertEquals("a", history.first().mediaId)
        assertEquals(5_000, history.first().positionMs)
    }

    @Test
    fun toggleFavorite_flipsState() = runTest {
        val store = WeftStore(tempRoot(), nowMs = { 7L })
        store.load()
        val favorite = FavoriteEntry("demo", "x", "X")
        assertTrue(store.toggleFavorite(favorite))
        assertTrue("demo:x" in store.favoriteKeys())
        assertEquals(false, store.toggleFavorite(favorite))
        assertTrue(store.favoriteKeys().isEmpty())
    }

    @Test
    fun settings_surviveReload() = runTest {
        val root = tempRoot()
        val store = WeftStore(root, nowMs = { 1L })
        store.load()
        store.updateSettings { it.copy(maxQuality = Quality.HD, autoplayNext = false) }
        store.addPlaylist("我的播单", "https://example.com/list.m3u")

        val reopened = WeftStore(root, nowMs = { 1L })
        reopened.load()
        assertEquals(Quality.HD, reopened.settings.value.maxQuality)
        assertEquals(false, reopened.settings.value.autoplayNext)
        assertEquals(1, reopened.settings.value.playlists.size)
    }

    @Test
    fun history_removalAndClear() = runTest {
        val store = WeftStore(tempRoot(), nowMs = { 1L })
        store.load()
        store.recordProgress(entry("a"))
        store.recordProgress(entry("b"))
        store.removeHistory("demo:a")
        assertNull(store.history.value.firstOrNull { it.mediaId == "a" })
        store.clearHistory()
        assertTrue(store.history.value.isEmpty())
    }
}

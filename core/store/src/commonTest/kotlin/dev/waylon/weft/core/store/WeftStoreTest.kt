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
    fun legacyDebugPlaceholder_isNotRecordedNorShown() = runTest {
        val store = WeftStore(tempRoot(), nowMs = { 7L })
        store.load()
        // 老版本 play: 路由没有标题，回退成「调试直达」写进了历史
        store.recordProgress(entry("x").copy(title = "调试直达"))
        store.recordProgress(entry("y").copy(title = "  "))
        store.recordProgress(entry("z"))
        assertEquals(listOf("z"), store.history.value.map { it.mediaId })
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
    fun removeFavorite_isIdempotentAndNeverReAdds() = runTest {
        val store = WeftStore(tempRoot(), nowMs = { 7L })
        store.load()
        val favorite = FavoriteEntry("demo", "x", "X")
        assertTrue(store.toggleFavorite(favorite))

        // 第一次删除：确实移除并返回 true。
        assertTrue(store.removeFavorite(favorite))
        assertTrue(store.favoriteKeys().isEmpty())

        // 重复删除（快速双击 / 状态滞后 / 并发二次触发）：返回 false，且不会把收藏重新加回来。
        assertEquals(false, store.removeFavorite(favorite))
        assertTrue(store.favoriteKeys().isEmpty())

        // 删除一个本就不存在的 key 是 no-op，不影响其它收藏。
        store.toggleFavorite(FavoriteEntry("demo", "y", "Y"))
        assertEquals(false, store.removeFavorite(FavoriteEntry("demo", "x", "X")))
        assertEquals(setOf("demo:y"), store.favoriteKeys())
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

    @Test
    fun recentSearch_dedupesAndKeepsNewestFirst() = runTest {
        val store = WeftStore(tempRoot(), nowMs = { 1L })
        store.load()
        store.pushRecentSearch("三体")
        store.pushRecentSearch("流浪地球")
        store.pushRecentSearch("  三体  ")

        val recent = store.settings.value.recentSearches
        assertEquals(listOf("三体", "流浪地球"), recent)
    }

    @Test
    fun recentSearch_ignoresBlankAndCapsAtLimit() = runTest {
        val store = WeftStore(tempRoot(), nowMs = { 1L })
        store.load()
        store.pushRecentSearch("   ")
        assertTrue(store.settings.value.recentSearches.isEmpty())

        repeat(AppSettings.RECENT_SEARCH_LIMIT + 4) { index -> store.pushRecentSearch("kw$index") }
        val recent = store.settings.value.recentSearches
        assertEquals(AppSettings.RECENT_SEARCH_LIMIT, recent.size)
        // 最新的在最前，最老的被挤掉
        assertEquals("kw${AppSettings.RECENT_SEARCH_LIMIT + 3}", recent.first())
        assertNull(recent.firstOrNull { it == "kw0" })
    }

    @Test
    fun recentSearch_surviveReloadAndCanBeCleared() = runTest {
        val root = tempRoot()
        val store = WeftStore(root, nowMs = { 1L })
        store.load()
        store.pushRecentSearch("纪录片")
        store.pushRecentSearch("动画")

        val reopened = WeftStore(root, nowMs = { 1L })
        reopened.load()
        assertEquals(listOf("动画", "纪录片"), reopened.settings.value.recentSearches)

        reopened.removeRecentSearch("动画")
        assertEquals(listOf("纪录片"), reopened.settings.value.recentSearches)
        reopened.clearRecentSearches()
        assertTrue(reopened.settings.value.recentSearches.isEmpty())
    }

    @Test
    fun firstWriteBeforeLoad_runsMigrationAndPersists() = runTest {
        val root = tempRoot()
        val store = WeftStore(root, nowMs = { 1L })
        // 故意不先 load()：启动加载未完成时的首次写，旧 ensureLoaded 只读盘不迁移，
        // 一次性迁移标记会停在 false 且不落盘。
        store.setDanmakuEnabled(true)

        val reopened = WeftStore(root, nowMs = { 1L })
        reopened.load()
        assertTrue(reopened.settings.value.demoSourcePurged)
        assertTrue(reopened.settings.value.danmakuAreaTuned)
        assertTrue(reopened.settings.value.danmakuEnabled, "写入的设置不应被迁移覆盖")
    }

    @Test
    fun stashThenRecordProgress_mergesWithoutLosingKey() = runTest {
        val store = WeftStore(tempRoot(), nowMs = { 1L })
        store.load()

        store.stashProgress(entry("a"))
        store.recordProgress(entry("b"))

        // B 置顶，无锁 stash 的 A 不被 recordProgress 的旧快照整表覆盖。
        assertEquals(listOf("demo:b", "demo:a"), store.history.value.map { it.key })
    }
}

class ResumePositionTest {

    private fun entry(position: Long, duration: Long) = HistoryEntry(
        providerId = "bilibili",
        mediaId = "BV1",
        title = "t",
        positionMs = position,
        durationMs = duration,
    )

    @Test
    fun finishedEntryStartsFromBeginning() {
        // 播完写成 position=duration 是最容易犯的错：留着会让这条内容一点就结束
        assertEquals(0L, entry(600_000, 600_000).resumePosition())
        // 离片尾 5 秒内也算看完
        assertEquals(0L, entry(597_000, 600_000).resumePosition())
    }

    @Test
    fun normalPositionIsKept() {
        assertEquals(120_000L, entry(120_000, 600_000).resumePosition())
    }

    @Test
    fun missingDurationFallsBackToStart() {
        assertEquals(0L, entry(120_000, 0).resumePosition())
        assertEquals(0L, entry(0, 600_000).resumePosition())
    }
}

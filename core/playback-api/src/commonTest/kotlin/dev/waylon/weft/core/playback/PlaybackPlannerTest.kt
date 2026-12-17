package dev.waylon.weft.core.playback

import dev.waylon.weft.core.model.Container
import dev.waylon.weft.core.model.PlaybackCandidate
import dev.waylon.weft.core.model.PlaybackPrefs
import dev.waylon.weft.core.model.PlaybackSpec
import dev.waylon.weft.core.model.Quality
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private fun candidate(
    url: String,
    height: Int,
    container: Container = Container.HLS,
    codec: String? = "avc1.64001f",
    bandwidth: Int = height * 1000,
) = PlaybackCandidate(url = url, container = container, videoCodec = codec, height = height, bandwidth = bandwidth)

class PlaybackPlannerTest {

    @Test
    fun plan_sortsByHeightDescending() {
        val spec = PlaybackSpec(listOf(candidate("a", 480), candidate("b", 1080), candidate("c", 720)))
        val plan = PlaybackPlanner.plan(spec, PlaybackPrefs())
        assertEquals(listOf("b", "c", "a"), plan.map { it.url })
    }

    @Test
    fun plan_respectsQualityCeiling() {
        val spec = PlaybackSpec(listOf(candidate("a", 480), candidate("b", 1080)))
        val plan = PlaybackPlanner.plan(spec, PlaybackPrefs(maxQuality = Quality.HD))
        assertEquals(listOf("a"), plan.map { it.url })
    }

    @Test
    fun plan_neverReturnsEmptyWhenCeilingFiltersEverything() {
        val spec = PlaybackSpec(listOf(candidate("only1080", 1080)))
        val plan = PlaybackPlanner.plan(spec, PlaybackPrefs(maxQuality = Quality.SD), deviceMaxHeight = 720)
        assertEquals(listOf("only1080"), plan.map { it.url })
    }

    @Test
    fun plan_dropsAv1ByDefault() {
        val spec = PlaybackSpec(listOf(candidate("av1", 1080, codec = "av01.0.08M"), candidate("avc", 720)))
        val plan = PlaybackPlanner.plan(spec, PlaybackPrefs())
        assertEquals(listOf("avc"), plan.map { it.url })
    }

    @Test
    fun plan_prefersHlsOnEqualHeight() {
        val spec = PlaybackSpec(
            listOf(
                candidate("mp4", 720, container = Container.PROGRESSIVE),
                candidate("hls", 720, container = Container.HLS),
            ),
        )
        val plan = PlaybackPlanner.plan(spec, PlaybackPrefs())
        assertEquals("hls", plan.first().url)
    }

    @Test
    fun plan_deduplicatesSameUrl() {
        val spec = PlaybackSpec(listOf(candidate("same", 720), candidate("same", 720)))
        assertEquals(1, PlaybackPlanner.plan(spec, PlaybackPrefs()).size)
    }

    @Test
    fun classify_mapsFailuresToRecovery() {
        assertEquals(Recovery.NEXT_CANDIDATE, PlaybackPlanner.classify(PlaybackFailure.CODEC_UNSUPPORTED))
        assertEquals(Recovery.RETRY_SAME, PlaybackPlanner.classify(PlaybackFailure.NETWORK))
        assertEquals(Recovery.FATAL, PlaybackPlanner.classify(PlaybackFailure.DRM))
        assertTrue(PlaybackPlanner.plan(PlaybackSpec(listOf(candidate("x", 720))), PlaybackPrefs()).isNotEmpty())
    }
}

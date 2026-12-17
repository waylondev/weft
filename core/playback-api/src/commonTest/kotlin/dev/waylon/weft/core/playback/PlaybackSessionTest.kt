package dev.waylon.weft.core.playback

import dev.waylon.weft.core.model.Container
import dev.waylon.weft.core.model.PlaybackCandidate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlaybackSessionTest {

    private fun candidate(url: String) = PlaybackCandidate(url = url, container = Container.HLS)

    private fun session(vararg urls: String) =
        PlaybackSession().ready(urls.map { candidate(it) })

    @Test
    fun emptyPlanIsFailed() {
        val s = PlaybackSession().ready(emptyList())
        assertEquals(PlaybackSession.Phase.Failed, s.phase)
    }

    @Test
    fun networkErrorRetriesSameCandidateOnceThenAdvances() {
        val start = session("a", "b")

        val retried = start.onFailure(PlaybackFailure.NETWORK)
        assertEquals(0, retried.index)
        assertEquals(1, retried.attempt)
        assertFalse(retried.canRetryCurrent)

        val advanced = retried.onFailure(PlaybackFailure.NETWORK)
        assertEquals(1, advanced.index)
        assertEquals(0, advanced.attempt)
        assertEquals(PlaybackSession.Phase.Ready, advanced.phase)
    }

    @Test
    fun codecErrorGoesStraightToNextCandidate() {
        val next = session("1080p", "720p").onFailure(PlaybackFailure.CODEC_UNSUPPORTED)
        assertEquals(1, next.index)
        assertEquals(0, next.attempt)
    }

    @Test
    fun exhaustingAllCandidatesEndsInFailure() {
        val s = session("only").onFailure(PlaybackFailure.HTTP_CLIENT_ERROR)
        assertEquals(PlaybackSession.Phase.Failed, s.phase)
        assertEquals(PlaybackFailure.HTTP_CLIENT_ERROR, s.failure)
    }

    @Test
    fun drmStopsImmediatelyWithoutBurningCandidates() {
        val s = session("a", "b").onFailure(PlaybackFailure.DRM)
        assertEquals(PlaybackSession.Phase.Failed, s.phase)
        assertEquals(0, s.index) // 不该把候选列表白白试穿
    }

    @Test
    fun selectIgnoresOutOfRange() {
        val s = session("a", "b")
        assertEquals(0, s.select(5).index)
        assertEquals(1, s.select(1).index)
    }

    @Test
    fun endedDecidesBetweenAutoplayAndEnding() {
        val s = session("a", "b")
        assertEquals(EndDecision.Next, s.onEnded(autoplayEnabled = true, hasNextEpisode = true))
        assertEquals(EndDecision.ShowEnded, s.onEnded(autoplayEnabled = false, hasNextEpisode = true))
        assertEquals(EndDecision.ShowEnded, s.onEnded(autoplayEnabled = true, hasNextEpisode = false))
    }

    @Test
    fun readyResetsProgressOnReload() {
        val s = session("a", "b").onFailure(PlaybackFailure.NETWORK).ready(listOf(candidate("a")))
        assertEquals(0, s.index)
        assertEquals(0, s.attempt)
        assertEquals(PlaybackSession.Phase.Ready, s.phase)
        assertTrue(s.current != null)
    }
}

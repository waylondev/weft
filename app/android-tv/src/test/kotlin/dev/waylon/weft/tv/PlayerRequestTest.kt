package dev.waylon.weft.tv

import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.tv.di.PlayerEpisode
import dev.waylon.weft.tv.di.PlayerRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 连播链条的唯一判定点。之前"自动下一集"是设置里有、代码里没有，
 * 现在把它的推进规则钉在测试里。
 */
class PlayerRequestTest {

    private fun request(episodeId: String?, vararg ids: String) = PlayerRequest(
        mediaId = MediaId("bilibili", "BV1"),
        episodeId = episodeId,
        title = "t",
        episodes = ids.map { PlayerEpisode(it, "第 $it 话") },
    )

    @Test
    fun advancesToNextEpisodeAndResetsPosition() {
        val next = request("1", "1", "2", "3").next()

        assertEquals("2", next?.episodeId)
        assertEquals(0L, next?.positionMs) // 新一集必须从头，不能继承上一集的进度
        // 片名不能被分集名顶掉：连播后标题仍是「t · 第 2 话」
        assertEquals("t · 第 2 话", next?.title)
        assertEquals("t", next?.mediaTitle)
        assertEquals("第 2 话", next?.episodeTitle)
    }

    @Test
    fun genericEpisodeDoesNotPolluteTitle() {
        val req = PlayerRequest(
            mediaId = MediaId("bilibili", "BV1"),
            episodeId = null,
            title = "舞蹈合集",
            mediaTitle = "舞蹈合集",
            episodeTitle = null,
            episodes = listOf(PlayerEpisode("1", "正片")),
        )
        assertEquals("舞蹈合集", req.title)
        assertNull(req.next())
    }

    @Test
    fun lastEpisodeHasNoNext() {
        assertNull(request("3", "1", "2", "3").next())
    }

    @Test
    fun singleEpisodeContentHasNoNext() {
        assertNull(request("1", "1").next())
        assertNull(request(null, "1").next())
    }

    @Test
    fun unknownCurrentEpisodeDoesNotGuess() {
        // episodes 里找不到当前集时不猜"第一个"，宁可停在结束画面
        assertNull(request("999", "1", "2").next())
    }

    @Test
    fun nextKeepsTheEpisodeListIntact() {
        val next = request("1", "1", "2", "3").next()
        assertEquals(3, next?.episodes?.size)
    }
}

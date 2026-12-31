package dev.waylon.weft.provider.peertube

import dev.waylon.weft.core.model.Container
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PeerTubeApiTest {

    @Test
    fun parseVideos_usesUrlHostForFederatedResults() {
        // sepiasearch 的结果分散在多个实例上，host 必须从 url 里取，不能写死
        val body = """
            {"total":2,"data":[
              {"uuid":"u1","name":"A","url":"https://tilvids.com/videos/watch/u1",
               "thumbnailPath":"/lazy-static/thumbnails/a.jpg","duration":120,"views":10,
               "publishedAt":"2024-03-01T00:00:00.000Z","isLive":false,
               "channel":{"displayName":"Chan A"}},
              {"uuid":"u2","name":"B","url":"https://framatube.org/videos/watch/u2","isLive":false}
            ]}
        """.trimIndent()

        val videos = PeerTubeApi.parseVideos(body, fallbackHost = null)

        assertEquals(listOf("tilvids.com", "framatube.org"), videos.map { it.host })
        assertEquals("https://tilvids.com/lazy-static/thumbnails/a.jpg", videos.first().thumbnailUrl)
        assertEquals(2024, videos.first().year)
        assertEquals("2024-03-01T00:00:00.000Z", videos.first().publishedAt)
        assertEquals("Chan A", videos.first().channel)
        // 第二个缺 thumbnailPath/duration，不能因此丢掉整条
        assertEquals("B", videos[1].name)
        assertNull(videos[1].thumbnailUrl)
    }

    @Test
    fun parseVideos_fallsBackToInstanceHostWhenUrlMissing() {
        val body = """{"data":[{"uuid":"u1","name":"A"}]}"""
        assertEquals("tilvids.com", PeerTubeApi.parseVideos(body, "tilvids.com").single().host)
        // 既没有 url 也没有兜底 host：无法定位取流地址，只能丢
        assertTrue(PeerTubeApi.parseVideos(body, null).isEmpty())
    }

    @Test
    fun parseListing_readsTotalForPaging() {
        val body = """
            {"total":3253,"data":[
              {"uuid":"u1","name":"A","url":"https://tilvids.com/videos/watch/u1"}
            ]}
        """.trimIndent()
        val listing = PeerTubeApi.parseListing(body, "tilvids.com")
        assertEquals(3253L, listing.total)
        assertEquals(1, listing.items.size)
    }

    @Test
    fun parseVideos_malformedBodyThrowsUpstreamChanged() {
        val error = runCatching { PeerTubeApi.parseVideos("<html>502</html>", "x.com") }.exceptionOrNull()
        assertTrue(error is dev.waylon.weft.core.model.ProviderError.UpstreamChanged)
    }

    @Test
    fun parseDetail_prefersHlsAndSkipsAudioOnlyFiles() {
        val body = """
            {"uuid":"u1","name":"片名","description":"简介","duration":1522,
             "publishedAt":"2023-01-01T00:00:00.000Z","isLive":false,
             "thumbnailPath":"/lazy-static/t.jpg","channel":{"displayName":"频道"},
             "files":[{"resolution":{"id":0,"label":"Audio only"},"fileUrl":"https://h/audio.m4a"},
                      {"resolution":{"id":480,"label":"480p"},"fileUrl":"https://h/480.mp4"}],
             "streamingPlaylists":[{"type":1,"playlistUrl":"https://h/master.m3u8",
               "files":[{"resolution":{"id":480}},{"resolution":{"id":720}}]}]}
        """.trimIndent()

        val detail = PeerTubeApi.parseDetail(body, "tilvids.com")

        assertEquals(Container.HLS, detail.candidates.first().container)
        assertEquals("https://h/master.m3u8", detail.candidates.first().url)
        // HLS 的高度取分片里最高的那个，供播放器降级时参考
        assertEquals(720, detail.candidates.first().height)
        // 纯音频不是视频候选；480p 作为 HLS 失败时的兜底
        assertEquals(1, detail.candidates.count { it.container == Container.PROGRESSIVE })
        assertEquals("https://h/480.mp4", detail.candidates.last().url)
        assertEquals(1522_000L, detail.durationSec?.times(1000L))
    }

    @Test
    fun parseDetail_throwsWhenNoPlayableFile() {
        val body = """{"uuid":"u1","name":"转码中","files":[],"streamingPlaylists":[]}"""
        val error = runCatching { PeerTubeApi.parseDetail(body, "tilvids.com") }.exceptionOrNull()
        assertTrue(error is dev.waylon.weft.core.model.ProviderError.NotFound)
    }

    @Test
    fun mediaIdRoundTrip() {
        val video = PtVideo(
            host = "framatube.org",
            uuid = "abc-123",
            name = "x",
            channel = null,
            thumbnailUrl = null,
            durationSec = null,
            views = null,
            year = null,
            publishedAt = null,
            isLive = false,
        )
        assertEquals("framatube.org|abc-123", video.mediaValue)
        assertEquals("framatube.org" to "abc-123", PtVideo.decode(video.mediaValue))
        // 坏 id 必须返回 null，而不是拼出一个会打到错误站点的地址
        assertNull(PtVideo.decode("nohost"))
        assertNull(PtVideo.decode("|uuid"))
        assertNull(PtVideo.decode("host|"))
    }

    @Test
    fun hostOf_parsesVideoUrlsOnly() {
        assertEquals("tilvids.com", PeerTubeApi.hostOf("https://tilvids.com/videos/watch/x"))
        assertNull(PeerTubeApi.hostOf("/videos/watch/x"))
        assertNull(PeerTubeApi.hostOf("https:///videos"))
    }

    @Test
    fun listingUrl_appendsCategoryOneOfOnlyForCategory() {
        val category = PeerTubeApi.listingUrl("tilvids.com", "-trending", 20, 0, 15)
        assertTrue(category.contains("categoryOneOf=15"))
        assertTrue(category.contains("sort=-trending"))

        val all = PeerTubeApi.listingUrl("tilvids.com", "-trending", 20, 20, null)
        assertTrue(!all.contains("categoryOneOf"))
        assertTrue(all.contains("start=20"))
    }

    @Test
    fun parseDetail_readsCategoryId() {
        val body = """
            {"uuid":"u1","name":"片名","category":{"id":15,"label":"Science & Technology"},
             "files":[{"resolution":{"id":480},"fileUrl":"https://h/480.mp4"}]}
        """.trimIndent()
        assertEquals(15, PeerTubeApi.parseDetail(body, "tilvids.com").categoryId)
    }

    @Test
    fun sectionQuery_mapsHotAndCategoryAndRejectsLegacyRanks() {
        val hot = PeerTubeProvider.sectionQuery(PeerTubeProvider.KEY_HOT)
        assertEquals("-trending", hot?.sort)
        assertNull(hot?.categoryId)

        val cat = PeerTubeProvider.sectionQuery(PeerTubeProvider.categoryKey(15))
        assertEquals("-trending", cat?.sort)
        assertEquals(15, cat?.categoryId)

        // 旧的排序榜 key 已下线：不能再被当成有效分区，否则会请求一个不存在的分类
        assertNull(PeerTubeProvider.sectionQuery("recent"))
        assertNull(PeerTubeProvider.sectionQuery("popular"))
        assertNull(PeerTubeProvider.sectionQuery("cat-notanumber"))
    }
}

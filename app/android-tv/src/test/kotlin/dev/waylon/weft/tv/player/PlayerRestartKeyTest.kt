package dev.waylon.weft.tv.player

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/**
 * 播放器重建键的回归测试。
 *
 * 真机缺陷：直播「下一个」换台后标题/HUD 已切到新频道，画面仍停在上一台。
 * 根因是重启键只含 (index, attempt, loading)：M3U 缓存命中时新 VM 的
 * loading=true→false 在首帧组合前被合并，换台前后键值完全相同，
 * PlayerEngine 的 DisposableEffect 不重建 ExoPlayer。键必须包含内容身份。
 */
class PlayerRestartKeyTest {

    private fun key(
        episodeId: String? = "pl#1",
        url: String? = "https://cdn.example.com/1/index.m3u8",
        index: Int = 0,
        attempt: Int = 0,
        loading: Boolean = false,
        mediaId: String = "playlist",
    ) = playerRestartKey(mediaId, episodeId, index, attempt, loading, url)

    @Test
    fun `换台后即使 index attempt loading 完全相同，重启键也必须变化`() {
        val before = key(episodeId = "pl#1", url = "https://cdn.example.com/1/index.m3u8")
        val after = key(episodeId = "pl#2", url = "https://cdn.example.com/2/index.m3u8")
        assertNotEquals(before, after)
    }

    @Test
    fun `换台只变 episodeId 时键也变化（地址尚未解析的加载态）`() {
        val before = key(episodeId = "pl#1", url = null, loading = true)
        val after = key(episodeId = "pl#2", url = null, loading = true)
        assertNotEquals(before, after)
    }

    @Test
    fun `同一频道同一播放地址的重复组合键稳定，避免无谓重建`() {
        assertEquals(key(), key())
    }

    @Test
    fun `同频道候选地址变化（清晰度降级或换源）必须重建播放器`() {
        val before = key(url = "https://cdn.example.com/1/1080.m3u8")
        val after = key(url = "https://cdn.example.com/1/720.m3u8")
        assertNotEquals(before, after)
    }

    @Test
    fun `重试次数变化必须重建播放器`() {
        val before = key(attempt = 0)
        val after = key(attempt = 1)
        assertNotEquals(before, after)
    }
}

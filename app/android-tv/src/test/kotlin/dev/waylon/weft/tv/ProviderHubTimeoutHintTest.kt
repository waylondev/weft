package dev.waylon.weft.tv

import dev.waylon.weft.core.model.Capability
import dev.waylon.weft.core.model.FeedPage
import dev.waylon.weft.core.model.FeedSection
import dev.waylon.weft.core.model.MediaDetail
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.PlaybackSpec
import dev.waylon.weft.core.model.ProviderError
import dev.waylon.weft.core.model.Quality
import dev.waylon.weft.core.provider.ProviderHub
import dev.waylon.weft.core.provider.VideoProvider
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 统一超时层必须把源声明的 [VideoProvider.timeoutHint] 透传成
 * [ProviderError.Timeout.userMessage]；未声明时保持 null，由 UI 回退通用文案。
 *
 * 回归背景：364 真机上 fastly 订阅配置地址不可达，外层 homeTimeout 与内层配置超时同为 12s
 * 且外层先取消，内层更具体的引导被覆盖，用户只看到无差别「内容源响应超时」。
 */
class ProviderHubTimeoutHintTest {

    private class SlowProvider(
        private val hint: String? = null,
    ) : VideoProvider {
        override val id: String = "slow"
        override val displayName: String = "慢源"
        override val capabilities: Set<Capability> = emptySet()
        override val timeoutHint: String? = hint

        override suspend fun home(): List<FeedSection> = emptyList()

        override suspend fun search(query: String, page: Int): FeedPage = FeedPage(emptyList())

        override suspend fun detail(id: MediaId): MediaDetail = throw NotImplementedError()

        override suspend fun resolve(id: MediaId, quality: Quality): PlaybackSpec =
            throw NotImplementedError()

        override suspend fun section(key: String, page: Int): FeedPage? {
            delay(1_000)
            return FeedPage(emptyList())
        }
    }

    private fun hub(provider: VideoProvider, timeoutMs: Long = 50L): ProviderHub =
        ProviderHub(
            providers = listOf(provider),
            enabledIds = { setOf(provider.id) },
            homeTimeoutMs = timeoutMs,
        )

    @Test
    fun timeoutCarriesProviderDeclaredHint() = runBlocking {
        val outcome = hub(SlowProvider(hint = "去源管理检查 / 更换订阅地址"))
            .section("slow", "k", 1)

        assertTrue(outcome is ProviderHub.SectionResult.Failure)
        val error = (outcome as ProviderHub.SectionResult.Failure).error
        assertTrue(error is ProviderError.Timeout)
        assertEquals(
            "去源管理检查 / 更换订阅地址",
            (error as ProviderError.Timeout).userMessage,
        )
    }

    @Test
    fun timeoutWithoutHintKeepsNullForGenericFallback() = runBlocking {
        val outcome = hub(SlowProvider()).section("slow", "k", 1)

        val error = (outcome as ProviderHub.SectionResult.Failure).error
        assertTrue(error is ProviderError.Timeout)
        assertNull((error as ProviderError.Timeout).userMessage)
    }
}

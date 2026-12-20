package dev.waylon.weft.core.provider

import dev.waylon.weft.core.model.Capability
import dev.waylon.weft.core.model.CommentPage
import dev.waylon.weft.core.model.FeedPage
import dev.waylon.weft.core.model.FeedSection
import dev.waylon.weft.core.model.MediaDetail
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.PlaybackSpec
import dev.waylon.weft.core.model.Quality

/**
 * 视频源契约。实现者只允许依赖 core:model 与本模块，
 * 禁止引入 UI 或播放实现，保证 provider 可以在任意端复用。
 */
interface VideoProvider {

    /** 稳定标识，参与 MediaId 拼接，发布后不可修改。 */
    val id: String

    /** 设置页展示名。 */
    val displayName: String

    val capabilities: Set<Capability>

    /** 首页分区。允许返回空列表（例如播单尚未导入）。 */
    suspend fun home(): List<FeedSection>

    /**
     * 首页某个分区的续页：page 从 2 开始（第 1 页由 [home] 给出）。
     *
     * 默认返回空页：没有分页能力的源，滑到底自然停住，不需要每个 provider 都写一遍。
     * 首页横排要的是「滑到底自动接上下一批」，不是把首屏一口气塞到几十条——
     * 一次要 40 条既慢又白占内存，用户往往只看前十条。
     */
    suspend fun sectionPage(sectionKey: String, page: Int): FeedPage = FeedPage(emptyList())

    suspend fun search(query: String, page: Int): FeedPage

    suspend fun detail(id: MediaId): MediaDetail

    suspend fun resolve(id: MediaId, quality: Quality): PlaybackSpec

    suspend fun auth(): AuthFlow = AuthFlow.None

    /**
     * 评论。默认空实现：不是每个源都有评论区，没有的时候详情页自然不显示入口，
     * 而不是让五个 provider 都写一个 `return CommentPage()`。
     */
    suspend fun comments(id: MediaId, page: Int = 1): CommentPage = CommentPage()
}

/** 认证形态。当前版本只用到 [None]，其余为后续 provider 预留。 */
sealed interface AuthFlow {
    data object None : AuthFlow

    data class Credentials(val fields: List<CredentialField>) : AuthFlow

    data class DevicePairing(val code: String, val pollIntervalMs: Long) : AuthFlow

    data class QrCode(val imageUrl: String) : AuthFlow
}

data class CredentialField(
    val key: String,
    val label: String,
    val secret: Boolean = false,
    val default: String = "",
)

/** 设置页需要的只读元信息，不触发网络。 */
data class ProviderDescriptor(
    val id: String,
    val displayName: String,
    val capabilities: Set<Capability>,
)

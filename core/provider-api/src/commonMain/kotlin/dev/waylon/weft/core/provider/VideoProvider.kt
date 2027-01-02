package dev.waylon.weft.core.provider

import dev.waylon.weft.core.model.Capability
import dev.waylon.weft.core.model.CommentPage
import dev.waylon.weft.core.model.FeedPage
import dev.waylon.weft.core.model.FeedSection
import dev.waylon.weft.core.model.FeedSectionRef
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

    /**
     * 该源在统一超时（首屏 / 搜索 / 详情等）内没有响应时，展示给用户的可操作提示；
     * 默认 null，由界面使用通用「内容源响应超时」文案。
     *
     * 源用它声明自己特有的排查指引（例如订阅地址失效时引导去「源管理」检查 / 更换），
     * 公共超时层只透传该字符串，不按源 id 写分支（见 ProviderBranchGuardTest）。
     */
    val timeoutHint: String? get() = null

    /** 首页分区。允许返回空列表（例如播单尚未导入）。 */
    suspend fun home(): List<FeedSection>

    /**
     * 分区目录：只给"有哪些类别"，必须不发网络请求。
     *
     * 首页现在的形态是「先选类别，再看这一类的内容」，所以类别必须能瞬间拿到；
     * 默认空表示这个源不支持分类浏览，聚合层退回 [home] 并整页渲染。
     */
    fun catalog(): List<FeedSectionRef> = emptyList()

    /**
     * 现取某个分区的一页（page 从 1 开始）。`null` = 不认识这个 key。
     *
     * 和 [sectionPage] 的区别：那个是"第 1 页已经由 home 给了，只要续页"；
     * 这个是"第 1 页也现取"，首页按需加载一个分区就靠它。
     */
    suspend fun section(key: String, page: Int): FeedPage? = null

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
     *
     * [cursor] 是上一页 [CommentPage.nextCursor] 原样回传的不透明令牌，首页传 null；
     * 不同源的游标形态不同（页码、递减整数都有），接口层不解释它。
     */
    suspend fun comments(
        id: MediaId,
        cursor: String? = null,
        sort: CommentSort = CommentSort.Hot,
    ): CommentPage = CommentPage()
}

/**
 * 评论排序。只有两档，别再加"楼层/时间倒序"这类上游给不了的选项。
 *
 * [Hot] 上游要「大家最认可的那几条」，[Newest] 要「刚发出来的」——B 站分别对应
 * `mode=3` 与 `mode=2`（实测带 `buvid3` 可通，返回评论的 `ctime` 严格倒序）。
 * 不支持排序的源忽略这个参数即可，UI 只在源声明 [Capability.COMMENT] 且给得出两档时
 * 才摆切换。
 */
enum class CommentSort { Hot, Newest }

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

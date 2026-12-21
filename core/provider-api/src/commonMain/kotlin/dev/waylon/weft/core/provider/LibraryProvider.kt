package dev.waylon.weft.core.provider

import dev.waylon.weft.core.model.FeedPage

/**
 * 「我的库」：稍后再看、收藏夹。
 *
 * 单独成接口而不是塞进 [VideoProvider]：这两个功能只有在登录后才有意义，
 * 未登录的源（演示源、M3U 播单）根本不存在这些概念。做成可选能力，
 * UI 侧用 `hub.library(id) != null` 判断，就不会出现「点了报 401」的入口。
 */
interface LibraryProvider {

    /** 稍后再看。未登录时实现方应抛 [dev.waylon.weft.core.model.ProviderError.AuthRequired]。 */
    suspend fun watchLater(page: Int = 1): FeedPage

    /** 收藏夹目录。没有收藏夹时返回空列表，不报错。 */
    suspend fun folders(): List<LibraryFolder>

    /** 某个收藏夹里的内容。 */
    suspend fun folderItems(folderId: String, page: Int = 1): FeedPage

    /**
     * 观看历史（云端）。
     *
     * 默认空实现：只有真正有历史能力的源才覆盖它，UI 侧据此决定要不要显示这个页签。
     * 返回 null 表示「这个源没有历史」——区别于「有历史但为空」。
     */
    suspend fun history(page: Int = 1): FeedPage? = null

    /**
     * 我点赞过的内容（云端）。
     *
     * 和 [history] 一样默认 null：只有能拿到「点赞列表」的源才覆盖它，
     * UI 据此决定要不要显示这一栏。null = 这个源没有点赞列表，空列表 = 有但还没点赞。
     */
    suspend fun likes(page: Int = 1): FeedPage? = null
}

/**
 * 收藏夹目录项。
 *
 * 只留界面上要用的四个字段：打开收藏夹只需要 id，卡片上要显示名字、条数和封面。
 */
data class LibraryFolder(
    val id: String,
    val title: String,
    val count: Int,
    val coverUrl: String? = null,
)

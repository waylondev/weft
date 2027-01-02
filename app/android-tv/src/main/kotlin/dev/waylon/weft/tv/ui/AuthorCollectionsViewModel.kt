package dev.waylon.weft.tv.ui

import dev.waylon.weft.core.model.FeedPage
import dev.waylon.weft.core.provider.ProviderHub

/**
 * 作者的合集 / 系列聚合页：卡片是合集摘要（角标区分「合集 / 系列」），
 * 点击进入 [CollectionViewModel] 对应的分集页。
 *
 * 分页 / 四态 / 去重复用 [PagedFeedViewModel]，取数接到 [ProviderHub.authorCollections]；
 * 源不支持该能力时 Hub 返回空页，详情页根本不会出现进入本页的入口。
 */
class AuthorCollectionsViewModel(
    hub: ProviderHub,
    providerId: String,
    private val authorId: String,
    val title: String,
) : PagedFeedViewModel(hub, providerId) {

    override suspend fun loadPage(page: Int, limit: Int): FeedPage =
        hub.authorCollections(providerId, authorId, page, limit)
}

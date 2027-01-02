package dev.waylon.weft.tv.ui

import dev.waylon.weft.core.model.Capability
import dev.waylon.weft.core.model.FeedPage
import dev.waylon.weft.core.provider.ProviderHub

/**
 * 合集页：一个合集内的有序视频，页码分页。
 *
 * 分页 / 四态 / 去重 / 续页重试全部在 [PagedFeedViewModel]，这里只把取数接到
 * [ProviderHub.collectionPage]。合集 id 对公共层不透明：UGC 合集为 `<mid>_<seasonId>`，
 * 视频系列为 `series_<mid>_<seriesId>`（编码规则见 BiliProvider）。
 */
class CollectionViewModel(
    hub: ProviderHub,
    providerId: String,
    private val collectionId: String,
    val title: String,
) : PagedFeedViewModel(hub, providerId) {

    override suspend fun loadPage(page: Int, limit: Int): FeedPage =
        hub.collectionPage(providerId, collectionId, page, limit)

    /** 从合集 id 反解作者 mid，供合集页顶部「TA 的合集 / 系列」兜底入口使用；坏 id 为 null。 */
    val authorId: String? = run {
        val mid = if (collectionId.startsWith(SERIES_PREFIX)) {
            collectionId.removePrefix(SERIES_PREFIX).substringBefore('_')
        } else {
            collectionId.substringBefore('_')
        }
        mid.takeIf { it.toLongOrNull() != null }
    }

    /** 「TA 的合集 / 系列」入口仅对声明了作者合集能力的源显示，不支持的源不放假入口。 */
    val authorCollectionSupported: Boolean =
        hub.supports(providerId, Capability.AUTHOR_COLLECTION)

    private companion object {
        const val SERIES_PREFIX = "series_"
    }
}

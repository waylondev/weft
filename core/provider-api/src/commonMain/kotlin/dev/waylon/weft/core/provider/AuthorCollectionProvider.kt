package dev.waylon.weft.core.provider

import dev.waylon.weft.core.model.FeedPage

/**
 * 作者（UP 主 / 频道）名下「合集 / 系列」聚合的可选能力。
 *
 * 与 [CollectionProvider] 的分工：后者翻的是**某一个合集内部**的视频分集；
 * 本能力返回的是**某个作者名下的合集 / 系列清单**，卡片点击后再进入
 * [CollectionProvider] 的分集页。列表项用 [dev.waylon.weft.core.model.MediaItem]
 * 承载合集摘要：`id.value` 是可直接回传 [CollectionProvider.collectionPage] 的源内合集标识，
 * `badge` 标「合集 / 系列」，`subtitle` 标集数；没有视频的播放量 / 时长，这些字段留空。
 *
 * 能力缺失（源未实现）时 [ProviderHub.authorCollections] 返回空页，详情页不出现作者入口，
 * 不放假按钮、不设登录墙。
 */
interface AuthorCollectionProvider {
    suspend fun authorCollections(authorId: String, page: Int = 1, limit: Int = 20): FeedPage
}

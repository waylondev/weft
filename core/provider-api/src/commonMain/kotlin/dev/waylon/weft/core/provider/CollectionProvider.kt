package dev.waylon.weft.core.provider

import dev.waylon.weft.core.model.FeedPage

/**
 * 「合集 / 播单」浏览——单独的**可选**能力接口，不塞进 [VideoProvider]。
 *
 * 一个合集是一组有序视频（如 B 站 UGC season）。[collectionId] 由详情页
 * `CollectionInfo.id` 原样带回，对公共层是不透明字符串；公共列表 / 分页 / 焦点 / 四态
 * 全部复用现有内核，不按 providerId 写分支。
 *
 * 分页约定与 [RelatedProvider] / [FeedPage] 一致：
 * - [collectionPage] 返回某一页，[FeedPage.nextPage] 是下一页页码，`null` 表示到底；
 * - 上游成功但无内容返回空页 + `nextPage=null`；网络 / 超时 / 上游业务异常应向上抛，
 *   由调用方区分「首屏失败」与「翻页尾部重试」，不得吞成空页冒充「已经到底」；
 * - 只有上游真实支持页码分页的源才返回非 null 下一页，禁止用「再请求第一页」伪造翻页。
 */
interface CollectionProvider {

    /**
     * 取合集 [collectionId] 的第 [page] 页（从 1 开始），每页期望 [limit] 条。
     */
    suspend fun collectionPage(collectionId: String, page: Int = 1, limit: Int = 20): FeedPage
}

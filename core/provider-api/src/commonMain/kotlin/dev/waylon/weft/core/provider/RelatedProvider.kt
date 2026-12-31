package dev.waylon.weft.core.provider

import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.RelatedPage

/**
 * "看了这个的人还在看"——单独的**可选**能力接口，不塞进 [VideoProvider]。
 *
 * 只有部分源能给出相关推荐；单独接口 + `as? RelatedProvider` 让"不支持"是显式能力缺失，
 * 而不是每个源都被迫实现一个返回空列表的方法，导致入口到底有没有数据变得不可知。
 *
 * 分页约定（全源一致，AGENTS.md §3.3-8 / §4.1）：
 * - [relatedPage] 返回某一页，[RelatedPage.nextPage] 是下一页页码，`null` 表示到底；
 * - 官方接口没有分页游标（如 B站 archive/related）的源，诚实只给第 1 页且 `nextPage=null`，
 *   UI 不触底加载、不造假；只有真实支持偏移 / 游标的源（如 PeerTube 同分类流的 `start`）
 *   才返回非 null 的下一页；
 * - 上游成功但无内容、或该源已知的业务降级（如 B站风控 `code!=0`）返回空页 + `nextPage=null`；
 *   网络 / 超时等传输异常应向上抛，由调用方决定首屏隐藏还是翻页尾部重试，
 *   不得把传输异常吞成空页冒充"到底"；拿不到分类等"无法构造推荐"也按空页处理。
 */
interface RelatedProvider {

    /**
     * 取 [id] 的相关推荐第 [page] 页（从 1 开始），每页期望 [limit] 条。
     * 相关度由源自己决定；不支持分页的源忽略页码，恒返回 [RelatedPage.nextPage] = null。
     */
    suspend fun relatedPage(id: MediaId, page: Int = 1, limit: Int = 12): RelatedPage
}

package dev.waylon.weft.provider.bilibili

import dev.waylon.weft.core.provider.SearchFilter
import dev.waylon.weft.core.provider.SearchSort

/**
 * 把通用检索约束翻成 B 站的搜索参数。
 *
 * 单独抽出来是因为这里的映射一旦错了，表现是"排序没生效"——用户看不出原因，
 * 只会觉得这个功能是假的。所以每个映射都进测试。
 */
internal object BiliSearchParams {

    /** 排序 → order 参数。综合用 B 站默认（不带 order）。 */
    fun order(sort: SearchSort): String? = when (sort) {
        SearchSort.Relevance -> null
        SearchSort.Views -> "click"
        SearchSort.Latest -> "pubdate"
        SearchSort.Danmaku -> "dm"
    }

    /** 组装进 WBI 签名的额外参数；默认筛选返回空 map，保证请求与"没有筛选"逐字节一致。 */
    fun extraParams(filter: SearchFilter): Map<String, String> = buildMap {
        order(filter.sort)?.let { put("order", it) }
        // tids 是 B 站的分区过滤参数；不传就是全站。
        filter.categoryId?.let { put("tids", it.toString()) }
    }
}

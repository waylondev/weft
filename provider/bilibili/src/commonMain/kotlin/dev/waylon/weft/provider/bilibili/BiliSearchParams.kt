package dev.waylon.weft.provider.bilibili

import dev.waylon.weft.core.provider.SearchFilter
import dev.waylon.weft.core.provider.SearchSort

/**
 * 把通用检索约束翻成 B 站的搜索参数。
 *
 * 单独抽出来是因为这里的映射一旦错了，表现是"筛选没生效"——用户看不出原因，
 * 只会觉得这个功能是假的。所以每个档位边界都进测试。
 *
 * B 站 `duration` 只给四档：1=10 分钟内、2=10-30、3=30-60、4=60 以上。
 * 我们取"不超出用户上限的最小档"：用户要 20 分钟以内 → 档 2（10-30），
 * 服务端返回里仍会有 25 分钟的视频，由调用方的精确过滤再削一遍。
 */
internal object BiliSearchParams {

    const val DURATION_WITHIN_10M = 1
    const val DURATION_10_TO_30M = 2
    const val DURATION_30_TO_60M = 3
    const val DURATION_OVER_60M = 4

    /** 时长上限 → 档位。null 表示不限（不带这个参数）。 */
    fun durationBucket(maxDurationSec: Int?): Int? = when {
        maxDurationSec == null -> null
        maxDurationSec <= 10 * 60 -> DURATION_WITHIN_10M
        maxDurationSec <= 30 * 60 -> DURATION_10_TO_30M
        maxDurationSec <= 60 * 60 -> DURATION_30_TO_60M
        // 超过一小时还设上限没有意义：B 站最长档是"60 以上"，再筛等于没筛
        else -> null
    }

    /** 排序 → order 参数。综合用 B 站默认（不带 order）。 */
    fun order(sort: SearchSort): String? = when (sort) {
        SearchSort.Relevance -> null
        SearchSort.Views -> "click"
        SearchSort.Latest -> "pubdate"
        SearchSort.Danmaku -> "dm"
    }

    /** 组装进 WBI 签名的额外参数；默认筛选返回空 map，保证请求与"没有筛选"逐字节一致。 */
    fun extraParams(filter: SearchFilter): Map<String, String> = buildMap {
        durationBucket(filter.maxDurationSec)?.let { put("duration", it.toString()) }
        order(filter.sort)?.let { put("order", it) }
        // tids 是 B 站的分区过滤参数；不传就是全站。
        filter.categoryId?.let { put("tids", it.toString()) }
    }
}

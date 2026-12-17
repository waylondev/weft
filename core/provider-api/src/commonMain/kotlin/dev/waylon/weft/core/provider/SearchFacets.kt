package dev.waylon.weft.core.provider

import dev.waylon.weft.core.model.MediaItem

/**
 * 跨源搜索的分面。
 *
 * 多源结果混在一屏时，用户第一反应是「这个源到底有没有」——如果只能整体浏览，
 * 他就得滚动几十张卡才能确认 B 站没货。所以每个源的命中数要单独算出来，
 * 让他一键只看某个源。
 *
 * 放在 core 而不是 UI：这是聚合语义的一部分，任何前端（TV / 手机 / 未来 CLI）
 * 都该得到同一套数字，不该各自数一遍。
 */
object SearchFacets {

    /**
     * 按 providerId 统计命中数，只保留有命中的源，保持传入顺序。
     *
     * 不排序：顺序应当由调用方（源注册顺序）决定——按数量排会让筛选条
     * 在翻页时不断跳位置，遥控器上很难点。
     */
    fun countBySource(items: List<MediaItem>, order: List<String>): List<Pair<String, Int>> {
        val counts = items.groupingBy { it.id.providerId }.eachCount()
        val known = order.mapNotNull { id -> counts[id]?.takeIf { it > 0 }?.let { id to it } }
        // 未在 order 里的源（理论上不该出现）补在末尾，不能悄悄丢掉结果
        val unknown = counts
            .filterKeys { it !in order }
            .map { (id, count) -> id to count }
            .sortedByDescending { it.second }
        return known + unknown
    }

    /** 按源过滤；[providerId] 为 null 表示不过滤（全部）。 */
    fun filter(items: List<MediaItem>, providerId: String?): List<MediaItem> =
        if (providerId == null) items else items.filter { it.id.providerId == providerId }
}

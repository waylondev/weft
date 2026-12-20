package dev.waylon.weft.tv.ui

import dev.waylon.weft.core.model.FeedSection
import dev.waylon.weft.core.model.MediaItem

/**
 * 首页该先给用户看什么。
 *
 * 原来首页的分区顺序完全等于"源注册顺序"，而这个顺序里有 `demo`——一个装着
 * Big Buck Bunny 这种测试片的演示源。结果真机上第一屏是一张 2008 年的开源测试片，
 * 上面盖着巨大的英文字，而用户真正想看的 B 站内容在屏幕外。功能全在，但第一印象是废的。
 *
 * 真机第二轮又暴露了第二层问题：即便换成了真实内容，门面仍然可能是**直播间封面**。
 * 直播间封面是一张塞满弹幕截图、表情包、贴纸的图，拉满整屏后既糊又乱，
 * 标题压在上面读不进来；点播视频的封面是精心构图的剧照，天然适合做大图。
 *
 * 于是三条规则，和渲染无关，所以能直接测：
 * 1. **演示源永远排最后**：它是样例，不是内容；
 * 2. **点播排在直播前面**：电视打开的第一屏该先是作品，再是"此刻正在播"；
 * 3. **门面优先挑点播里有图的**：点播有图 → 点播 → 直播有图 → 直播 → 演示源。
 */
object HomeOrdering {

    /** 演示源的 id。它的分区不该出现在首页前排。 */
    const val DEMO_PROVIDER: String = "demo"

    fun sections(all: List<FeedSection>, demoProvider: String = DEMO_PROVIDER): List<FeedSection> {
        // 三段稳定分组：真实点播 → 真实直播 → 演示源。组内保持源给的相对顺序。
        val vod = all.filter { !isDemo(it, demoProvider) && !isLive(it) }
        val live = all.filter { !isDemo(it, demoProvider) && isLive(it) }
        val demo = all.filter { isDemo(it, demoProvider) }
        return vod + live + demo
    }

    /**
     * 首屏门面。
     *
     * 优先级：点播有图 → 点播第一条 → 直播有图 → 直播第一条 → 演示源有图 → 演示源第一条 → null。
     * "有图"指 backdrop 或 poster 至少一个非空：两者都没有时，Hero 只能画渐变，
     * 那一屏等于告诉用户"你的应用连封面都加载不出来"。
     */
    fun hero(all: List<FeedSection>, demoProvider: String = DEMO_PROVIDER): MediaItem? {
        val ordered = sections(all, demoProvider)
        val vod = ordered.filter { !isDemo(it, demoProvider) && !isLive(it) }
        val live = ordered.filter { !isDemo(it, demoProvider) && isLive(it) }
        val demo = ordered.filter { isDemo(it, demoProvider) }
        return vod.firstNotNullOfOrNull { it.firstWithArt() }
            ?: vod.firstNotNullOfOrNull { it.items.firstOrNull() }
            ?: live.firstNotNullOfOrNull { it.firstWithArt() }
            ?: live.firstNotNullOfOrNull { it.items.firstOrNull() }
            ?: demo.firstNotNullOfOrNull { it.firstWithArt() }
            ?: demo.firstNotNullOfOrNull { it.items.firstOrNull() }
    }

    /**
     * 首屏推荐位（多条轮播）。
     *
     * 只给一条「精选」是错的：一条大图占掉半屏，用户却没有任何可换的选择，
     * 那条恰好不合口味时整个首屏就废了。这里按分区轮流各取一张有图的，
     * 保证轮播里既有热门也有排行，题材不重复。
     */
    fun heroes(all: List<FeedSection>, limit: Int = 5, demoProvider: String = DEMO_PROVIDER): List<MediaItem> {
        if (limit <= 0) return emptyList()
        val ordered = sections(all, demoProvider)
        val pool = ordered.filter { !isDemo(it, demoProvider) && !isLive(it) } +
            ordered.filter { !isDemo(it, demoProvider) && isLive(it) }
        val picked = LinkedHashSet<MediaItem>()
        // 第一轮：每个分区一张有图的；第二轮：还没凑够就按顺序补每区第一条。
        pool.forEach { section -> section.firstWithArt()?.let { picked += it } }
        if (picked.size < limit) pool.forEach { section -> section.items.firstOrNull()?.let { picked += it } }
        return picked.take(limit)
    }

    fun providerOf(section: FeedSection): String = section.key.substringBefore('/')

    fun isDemo(section: FeedSection, demoProvider: String = DEMO_PROVIDER): Boolean =
        providerOf(section) == demoProvider

    /**
     * 直播分区判定：以条目自己的 `live` 标记为准（源最清楚）；
     * 分区为空时退回 key，避免空分区被判成点播而挤到前排。
     */
    fun isLive(section: FeedSection): Boolean =
        section.items.firstOrNull()?.live ?: section.key.contains("live")

    private fun FeedSection.firstWithArt(): MediaItem? = items.firstOrNull { it.hasArt() }

    private fun MediaItem.hasArt(): Boolean =
        !backdropUrl.isNullOrBlank() || !posterUrl.isNullOrBlank()
}

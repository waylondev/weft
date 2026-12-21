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
     * 这不是"把第一行的第一条放大"，那是把列表复制一遍，用户往下滑一次就会撞见同一张封面。
     * 拿它当门面必须满足三个条件，否则不如不要：
     * 1. **必须是作品，不是直播**：直播封面是弹幕、表情包、贴纸拼出来的图，拉满一屏又糊又乱；
     * 2. **必须有横向大图**：只有竖版封面的条目放大后上下留空，看起来像加载失败；
     * 3. **不能是碎片**：一分半以内的切片没有"今晚看这个"的分量，放大只是噪音。
     *
     * 在满足条件的候选里按天轮换：同一批内容不会天天霸占首屏，用户隔天打开能看到新面孔，
     * 同时又保留确定性和可测性（同一天同一份数据给同一张）。
     */
    fun heroes(
        all: List<FeedSection>,
        limit: Int = 5,
        dayIndex: Int = 0,
        demoProvider: String = DEMO_PROVIDER,
    ): List<MediaItem> {
        if (limit <= 0) return emptyList()
        val ordered = sections(all, demoProvider)
        val vod = ordered.filter { !isDemo(it, demoProvider) && !isLive(it) }
        val picked = LinkedHashSet<MediaItem>()
        // 每个分区贡献一张，选谁按日期轮换，避免"永远是各区的第一条"。
        vod.forEach { section ->
            val candidates = section.items.filter { it.isHeroGrade() }
            if (candidates.isNotEmpty()) {
                val index = Math.floorMod(dayIndex + section.key.hashCode(), candidates.size)
                picked += candidates[index]
            }
        }
        // 键不够就回到"有图即可"，但依然不动直播。
        if (picked.size < limit) {
            vod.forEach { section ->
                section.items.firstOrNull { it.hasArt() }?.let { picked += it }
            }
        }
        // 实在没有点播可挑（例如只挂了播单源），才让直播兜底，保证首屏不空。
        if (picked.isEmpty()) {
            ordered.filter { !isDemo(it, demoProvider) }
                .forEach { section -> section.items.firstOrNull { it.hasArt() }?.let { picked += it } }
        }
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

    /** 能当首屏门面的条目：作品、有横图、不是碎片。 */
    private fun MediaItem.isHeroGrade(): Boolean {
        if (live) return false
        if (backdropUrl.isNullOrBlank()) return false
        val duration = durationMs ?: return true
        return duration >= HERO_MIN_DURATION_MS
    }

    /** 一分半以内的切片不足以撑"今晚看这个"的门面。 */
    private const val HERO_MIN_DURATION_MS = 90_000L
}

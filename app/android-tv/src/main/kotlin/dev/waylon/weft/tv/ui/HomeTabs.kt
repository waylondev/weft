package dev.waylon.weft.tv.ui

import dev.waylon.weft.core.model.FeedSection

/**
 * 首页的一级切分：推荐 / 热门。
 *
 * 为什么不把 9 个分区各占一行堆在首页上（旧做法）：
 * 一屏 3 行，九个分区就是三屏，用户每次打开都要面对"我到底该看哪一行"；
 * 而其中八个是"同一批片子按类别切一刀"，本来就该让人选类别，不该替他全铺开。
 * 现在首页只有两个一级页签——「推荐」是综合热门流，「热门」是分区选择 + 该分区排行榜。
 * 数据来源完全没变，仍然复用各源给的 `home()` 分区，只是展示从"行列表"变成"一屏一区"。
 */
object HomeTabs {

    const val RECOMMEND = "recommend"
    const val HOT = "hot"

    /** 综合热门流：key 以 `popular` 结尾的那一条（`bili/popular` 也认）。 */
    fun isRecommend(section: FeedSection): Boolean =
        section.key.substringAfterLast('/') == "popular"

    fun recommendOf(sections: List<FeedSection>): FeedSection? =
        sections.firstOrNull(::isRecommend)

    /** 其余分区都归到「热门」下面选：B 站各分区排行、直播、其他源（播单/archive）。 */
    fun hotOf(sections: List<FeedSection>): List<FeedSection> =
        sections.filterNot(::isRecommend)

    /**
     * 分区 chip 上的短标签。
     *
     * 源给的标题是运营视角（"哔哩哔哩 · 热门""动画排行"），chip 上放不下也不该带前缀：
     * 用户在选的是类别，不是"哪个源的第几行"。
     */
    fun labelOf(section: FeedSection): String {
        val bare = section.title.substringAfter("· ").trim().ifEmpty { section.title.trim() }
        return when {
            bare.endsWith("排行") -> bare.removeSuffix("排行")
            bare == "正在直播" -> "直播"
            bare.isEmpty() -> section.key.substringAfterLast('/')
            else -> bare
        }
    }
}

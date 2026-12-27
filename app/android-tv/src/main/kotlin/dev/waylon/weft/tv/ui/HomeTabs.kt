package dev.waylon.weft.tv.ui

import dev.waylon.weft.core.model.FeedKeys
import dev.waylon.weft.core.model.FeedSection

/**
 * 首页的一级切分：推荐 / 热门。
 *
 * 为什么不把 9 个分区各占一行堆在首页上（旧做法）：
 * 一屏 3 行，九个分区就是三屏，用户每次打开都要面对"我到底该看哪一行"；
 * 而其中八个是"同一批片子按类别切一刀"，本来就该让人选类别，不该替他全铺开。
 * 现在首页只有两个一级页签——「推荐」是源自己的推荐流，「热门」是分区选择 + 该分区内容。
 * 数据来源仍然复用各源的分区，只是展示从"行列表"变成"一屏一区"。
 */
object HomeTabs {

    const val RECOMMEND = "recommend"
    const val HOT = "hot"

    /**
     * 推荐流：key 尾是 `recommend` 的那一条（`bili/recommend` 也认）。
     *
     * 这里刻意**不**把 `popular` 当推荐：热门榜是全站同一个榜单，谁打开都一样；
     * 推荐流是每个人不一样的、重开就换一批。用热门冒充推荐，等于把"给你挑的"换成"给所有人排的"，
     * 用户是能感觉出来的——所以拿不到推荐就宁可空着，也不拿热门顶。
     */
    fun isRecommend(section: FeedSection): Boolean =
        FeedKeys.local(section.key) == RECOMMEND

    fun recommendOf(sections: List<FeedSection>): FeedSection? =
        sections.firstOrNull(::isRecommend)

    /** 其余分区都归到「热门」下面选：B 站各分区排行、直播、其他源（播单/archive）。 */
    fun hotOf(sections: List<FeedSection>): List<FeedSection> =
        sections.filterNot(::isRecommend)

    /** 分区属于哪个源：优先用 section 自带的 providerId，老数据回落到 key 前缀。 */
    fun sourceOf(section: FeedSection): String =
        section.providerId.ifBlank { section.key.substringBefore('/') }

    /**
     * 把分区按源切开，源内相邻、源序按分区表首次出现的顺序（不另排序）。
     *
     * 为什么必须切开：B 站二十来个分区和 A 站十来个频道是两套完全不同的类目体系，
     * 平铺成一张表以后「鬼畜」（B 站）和「搞笑」（A 站）看着像同级，其实是两个站的东西，
     * 用户在里头挑等于在两个目录之间跳。一个源一张表，选源是第一步。
     */
    fun groupBySource(sections: List<FeedSection>): List<Pair<String, List<FeedSection>>> =
        sections.groupBy(::sourceOf).map { (source, list) -> source to list }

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
            bare.isEmpty() -> FeedKeys.local(section.key)
            else -> bare
        }
    }
}

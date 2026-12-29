package dev.waylon.weft.core.model

/**
 * 一条评论。
 *
 * 字段刻意只保留"在电视上能看清、能用上"的部分：三米外看评论，长文和图片都不重要，
 * 作者、正文、点赞数、楼层数就足够判断"这条值不值得读"。
 */
data class MediaComment(
    val id: String,
    val author: String,
    val avatarUrl: String? = null,
    val text: String,
    val likes: Int = 0,
    /** 该评论下的回复数，界面上用它决定是否显示"3 条回复"。 */
    val replies: Int = 0,
    val postedAtSec: Long? = null,
)

/** 一页评论。[nextCursor] 是上游不透明分页游标，为空表示到底了。 */
data class CommentPage(
    val items: List<MediaComment> = emptyList(),
    val total: Int = 0,
    val nextCursor: String? = null,
) {
    val isEmpty: Boolean get() = items.isEmpty()
}

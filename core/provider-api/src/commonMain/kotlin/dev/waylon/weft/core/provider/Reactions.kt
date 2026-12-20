package dev.waylon.weft.core.provider

import dev.waylon.weft.core.model.MediaId

/**
 * 互动：点赞 / 取消点赞。
 *
 * 和三连一样，这件事只有登录态的源才有意义，所以做成可选接口而不是塞进 [VideoProvider]。
 * 界面按 `provider is ReactionProvider` 决定要不要出现点赞按钮——没实现的源不假装有。
 *
 * 实现方约定：**永不抛异常**。返回 null 表示"这次没成功/不知道结果"，
 * 界面就保持原状，绝不因为点赞失败弹一张错误页。
 */
interface ReactionProvider {

    /** 当前是否已点赞；null = 取不到（未登录 / 接口失败）。 */
    suspend fun isLiked(id: MediaId): Boolean?

    /** 设置点赞状态，成功返回 true。 */
    suspend fun setLiked(id: MediaId, liked: Boolean): Boolean
}

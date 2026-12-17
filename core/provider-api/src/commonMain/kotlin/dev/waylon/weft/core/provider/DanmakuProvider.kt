package dev.waylon.weft.core.provider

import dev.waylon.weft.core.model.DanmakuComment
import dev.waylon.weft.core.model.MediaId

/**
 * 可选能力：为某个视频提供弹幕。
 *
 * 与 [SearchDiscovery] 同理——不实现就缺席，不做假兜底。
 * 返回空列表表示「这个内容确实没有弹幕」，抛异常表示「拿不到」，
 * 上层对两者的处理不同：前者不提示，后者可以说一句。
 */
interface DanmakuProvider {

    suspend fun danmaku(id: MediaId): List<DanmakuComment>
}

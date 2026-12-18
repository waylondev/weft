package dev.waylon.weft.core.provider

import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.MediaItem

/**
 * "看了这个的人还在看"——单独的接口，不塞进 [VideoProvider]。
 *
 * 理由：这是**可选**能力，且只有部分源能给出。塞进主接口会让每个 provider 都被迫
 * 实现一个空方法，久而久之大家就学会"随便返回空列表"，入口到底有没有数据变成不可知。
 * 单独接口 + `as? RelatedProvider` 判断，语义是明确的。
 */
interface RelatedProvider {

    /**
     * 与 [id] 相关的其他内容，按源自己的相关度排序。
     * 失败一律返回空列表：相关推荐是"有就看、没有就算了"的东西，不能影响详情页本身。
     */
    suspend fun related(id: MediaId, limit: Int = 12): List<MediaItem>
}

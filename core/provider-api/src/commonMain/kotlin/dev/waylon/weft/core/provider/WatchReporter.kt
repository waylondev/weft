package dev.waylon.weft.core.provider

import dev.waylon.weft.core.model.MediaId

/**
 * 观看进度回写：把「在 weft 看了多少」同步到源自己的云端历史。
 *
 * 为什么做成可选接口而不是塞进 [VideoProvider]：本地进度（[dev.waylon.weft.core.store.WeftStore]）
 * 是所有源都有的；能写回用户账号的只有登录态的源。UI/播放器按
 * `provider is WatchReporter` 判断，未实现的源就只存本地，不会假装同步了。
 *
 * 实现方约定：**永不抛异常**。进度上报失败最多是少一条云端历史，
 * 绝不能因此打断播放或弹错误。
 */
interface WatchReporter {

    /**
     * @param mediaId 正在看的内容
     * @param episodeId 分 P / 分集标识（播放器手上的那个），null 表示单集
     * @param positionSec 已看到第几秒
     * @param durationSec 总时长（秒），0 表示未知
     */
    suspend fun reportProgress(
        mediaId: MediaId,
        episodeId: String?,
        positionSec: Int,
        durationSec: Int,
    )
}

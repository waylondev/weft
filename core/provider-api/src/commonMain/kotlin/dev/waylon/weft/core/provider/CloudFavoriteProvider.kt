package dev.waylon.weft.core.provider

import dev.waylon.weft.core.model.MediaId

/**
 * 云端收藏写入（可选能力）。
 *
 * 本地收藏是全源唯一事实源（离线可用、各源统一）；这个接口只负责把用户在 Weft
 * 点「收藏 / 取消收藏」这一下，同步到该源自己的云端收藏夹（目前仅 B 站默认收藏夹）。
 *
 * 刻意不做：后台自动拉云端覆盖本地、收藏夹选择与管理、多端自动合并。
 * 实现方约定**永不抛异常**：返回 true 表示云端写入成功，false 表示没成功 / 未登录；
 * 本地收藏结果不受影响，界面只在失败时给一句弱提示。
 */
interface CloudFavoriteProvider {

    /** 同步收藏状态：[added] = true 加入云端收藏，false 从云端移除。成功返回 true。 */
    suspend fun setCloudFavorite(id: MediaId, added: Boolean): Boolean
}

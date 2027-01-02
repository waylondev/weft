package dev.waylon.weft.tv.ui

import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.provider.CloudFavoriteProvider
import dev.waylon.weft.core.provider.ProviderHub
import dev.waylon.weft.core.store.WeftStore

/**
 * 收藏动作的云端 best-effort 同步：详情页心形与「我的-收藏」单条删除共用同一套规则，
 * 保证两个入口对「收藏 / 取消收藏是否同步到源云端收藏夹」的行为完全一致。
 *
 * 本地收藏是全源唯一事实源：本方法只在本地写入之后调用，云端成败都不回滚本地；
 * 未登录或该源不支持云端收藏时静默返回 null；云端失败返回一句可直接展示的弱提示。
 * 只依赖 [CloudFavoriteProvider] 能力接口，不按具体源 id 写分支——新接入的云收藏源自动生效。
 *
 * 刻意不检查源开关：收藏是全源本地数据，即使源在源管理里被关闭，其收藏仍可在「我的」
 * 单条删除，此时「取消收藏」仍应同步到云端，避免本地删了、云端收藏夹还留着。
 */
internal object FavoriteCloudSync {

    /**
     * @param added 本地本次变更后是否为「已收藏」：true 加入云端，false 从云端移除。
     * @return 需要就地提示的失败文案；null 表示无需提示（未登录 / 不支持 / 同步成功）。
     */
    suspend fun sync(
        hub: ProviderHub,
        store: WeftStore,
        mediaId: MediaId,
        added: Boolean,
    ): String? {
        val cloud = hub.provider(mediaId.providerId) as? CloudFavoriteProvider ?: return null
        val loggedIn = !store.settings.value.providerSessions[mediaId.providerId].isNullOrBlank()
        if (!loggedIn) return null
        val ok = runCatching { cloud.setCloudFavorite(mediaId, added) }.getOrDefault(false)
        if (ok) return null
        return if (added) "已收藏，云端同步未成功" else "已取消，云端同步未成功"
    }
}

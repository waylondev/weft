package dev.waylon.weft.tv.analytics

import dev.waylon.weft.core.analytics.WeftAnalytics
import dev.waylon.weft.core.store.AppSettings
import dev.waylon.weft.core.store.FavoriteEntry
import dev.waylon.weft.core.store.HistoryEntry
import dev.waylon.weft.core.store.WeftStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * 业务层与采集模块之间**唯一**的适配点：只读订阅本地统一层 [WeftStore]，把状态变化
 * diff 成通用事件交给 [WeftAnalytics]。
 *
 * 为什么这样不算「埋点」：
 * - 不修改任何 ViewModel / Repository / Composable，也不在点击逻辑里插调用；
 * - 只观察已有的 StateFlow（history / favorites / settings），是纯旁路只读订阅；
 * - 采集什么由本文件的白名单决定，凭证（providerSessions）、AI 密钥、播单 URL 等
 *   敏感字段一律不读、不上报（本模块也没有网络能力）。
 *
 * 首次发射只建立基线，不把升级前已有的收藏/历史/设置误报成「新增」。
 */
object AnalyticsBridge {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun start(store: WeftStore) {
        scope.launch {
            // 等本地 JSON 加载完成再订阅：加载前的空列表 / 默认设置只是占位，
            // 若拿它当基线，load 完成后的存量收藏、历史与设置会被误判成「新增 / 修改」。
            store.isLoaded.first { loaded -> loaded }
            launch { observeHistory(store.history) }
            launch { observeFavorites(store.favorites) }
            launch { observeSettings(store.settings) }
        }
    }

    // ── 观看历史：新内容出现 + 进度跨越 25% 里程碑（避免每 10 秒写一条） ──────────────

    private suspend fun observeHistory(flow: StateFlow<List<HistoryEntry>>) {
        var previous: Map<String, HistoryEntry>? = null
        // 每个 key 已上报到的进度档位（0=未到 25%，1..4 = 25/50/75/100%）。
        val reportedTier = HashMap<String, Int>()

        flow.collect { currentList ->
            val current = currentList.associateBy { it.key }
            val old = previous
            if (old != null) {
                // 一次性清空（用户手动清空历史）；普通裁剪只会挤掉最旧一条，不会清空。
                if (current.isEmpty() && old.isNotEmpty()) {
                    WeftAnalytics.track("history_clear")
                    reportedTier.clear()
                }
                current.forEach { (key, entry) ->
                    val oldEntry = old[key]
                    if (oldEntry == null) {
                        reportedTier[key] = tierOf(entry.progress)
                        WeftAnalytics.track(
                            "history_view",
                            entry.baseProps() + mapOf(
                                "positionMs" to entry.positionMs.toString(),
                                "durationMs" to entry.durationMs.toString(),
                            ),
                        )
                    } else {
                        val tier = tierOf(entry.progress)
                        val lastTier = reportedTier[key] ?: tierOf(oldEntry.progress)
                        if (tier > lastTier) {
                            reportedTier[key] = tier
                            WeftAnalytics.track(
                                "progress",
                                entry.baseProps() + mapOf(
                                    "tier" to tier.toString(),
                                    "ratio" to "%.2f".format(entry.progress),
                                    "positionMs" to entry.positionMs.toString(),
                                    "durationMs" to entry.durationMs.toString(),
                                ),
                            )
                        }
                    }
                }
            } else {
                current.forEach { (key, entry) -> reportedTier[key] = tierOf(entry.progress) }
            }
            previous = current
        }
    }

    // ── 收藏：新增 / 取消（一次性清空单独标记） ─────────────────────────────────────

    private suspend fun observeFavorites(flow: StateFlow<List<FavoriteEntry>>) {
        var previous: Map<String, FavoriteEntry>? = null

        flow.collect { currentList ->
            val current = currentList.associateBy { it.key }
            val old = previous
            if (old != null) {
                if (current.isEmpty() && old.isNotEmpty()) {
                    WeftAnalytics.track("favorite_clear", mapOf("count" to old.size.toString()))
                } else {
                    current.keys.filterNot { it in old }.forEach { key ->
                        val entry = current.getValue(key)
                        WeftAnalytics.track("favorite_add", entry.baseProps())
                    }
                    old.keys.filterNot { it in current }.forEach { key ->
                        val entry = old.getValue(key)
                        WeftAnalytics.track("favorite_remove", entry.baseProps())
                    }
                }
            }
            previous = current
        }
    }

    // ── 设置：仅非敏感偏好白名单；搜索词新增；源开关变化 ────────────────────────────

    private suspend fun observeSettings(flow: StateFlow<AppSettings>) {
        var previous: AppSettings? = null

        flow.collect { current ->
            val old = previous
            if (old != null) {
                fun changed(key: String, oldValue: String, newValue: String) {
                    if (oldValue != newValue) {
                        WeftAnalytics.track(
                            "setting_change",
                            mapOf("key" to key, "from" to oldValue, "value" to newValue),
                        )
                    }
                }

                changed("quality", old.maxQuality.name, current.maxQuality.name)
                changed("autoplayNext", old.autoplayNext.toString(), current.autoplayNext.toString())
                changed("danmakuEnabled", old.danmakuEnabled.toString(), current.danmakuEnabled.toString())
                changed("danmakuFontScale", old.danmakuFontScale.toString(), current.danmakuFontScale.toString())
                changed("danmakuOpacity", old.danmakuOpacity.toString(), current.danmakuOpacity.toString())
                changed("danmakuAreaRatio", old.danmakuAreaRatio.toString(), current.danmakuAreaRatio.toString())
                changed("playbackSpeed", old.playbackSpeed.toString(), current.playbackSpeed.toString())
                changed(
                    "searchScopeProvider",
                    old.searchScopeProvider ?: "all",
                    current.searchScopeProvider ?: "all",
                )

                // 最近搜索词置顶/新增：只上报新出现的词（去重置顶不会重复报）。
                current.recentSearches.filterNot { it in old.recentSearches }.forEach { query ->
                    WeftAnalytics.track("search", mapOf("query" to query))
                }

                // 源开关：只比较 providerEnabled 里实际被改动的条目。
                val allProviders = old.providerEnabled.keys + current.providerEnabled.keys
                allProviders.forEach { provider ->
                    val before = old.providerEnabled[provider]
                    val after = current.providerEnabled[provider]
                    if (before != after && after != null) {
                        WeftAnalytics.track(
                            "source_toggle",
                            mapOf("provider" to provider, "enabled" to after.toString()),
                        )
                    }
                }
            }
            previous = current
        }
    }

    private fun HistoryEntry.baseProps(): Map<String, String> = mapOf(
        "providerId" to providerId,
        "mediaId" to mediaId,
        "title" to title,
        "episodeTitle" to (episodeTitle ?: ""),
    )

    private fun FavoriteEntry.baseProps(): Map<String, String> = mapOf(
        "providerId" to providerId,
        "mediaId" to mediaId,
        "title" to title,
    )

    /** 进度档位：0=不足 25%，1..4 分别对应 25/50/75/100%。 */
    private fun tierOf(ratio: Float): Int = when {
        ratio >= 0.999f -> 4
        ratio >= 0.75f -> 3
        ratio >= 0.5f -> 2
        ratio >= 0.25f -> 1
        else -> 0
    }
}

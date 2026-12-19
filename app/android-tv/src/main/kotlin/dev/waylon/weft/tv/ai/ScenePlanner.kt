package dev.waylon.weft.tv.ai

import dev.waylon.weft.core.ai.SearchIntent
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.MediaItem

/** 片单里的一行：一句"为什么这么排"+ 真实搜到的片子。 */
data class PlanRow(
    val intent: SearchIntent,
    val items: List<MediaItem>,
) {
    val title: String get() = intent.reason?.takeIf { it.isNotBlank() } ?: intent.keywords
}

/**
 * 把 [SearchIntent] 序列变成片单。
 *
 * 这个类存在的唯一目的，是把"片单里的每一条都来自真实搜索"变成可测的断言：
 * 它接受一个 `search` 函数（生产里是 [dev.waylon.weft.core.provider.ProviderHub]），
 * 自己不做任何创作。模型给的词搜不到，这一行就不出现——不会用"占位卡片"补上。
 *
 * 三条规则：
 * 1. 某一条搜失败，只丢这一行，不影响其它行；全部失败 → 空片单（界面显示"没搜到"）；
 * 2. 同一个视频只出现一次：吃了 5 个词很容易在不同词下撞到同一条热门；
 * 3. 空行不占位：一行里一条都没有就不排进去，否则用户滚到一行"空的"。
 */
object ScenePlanner {

    /** 一行最多放几条。电视是横向滚动，超过这个数没人往右按。 */
    const val MAX_PER_ROW: Int = 12

    /** 片单最多几行。 */
    const val MAX_ROWS: Int = 5

    suspend fun build(
        intents: List<SearchIntent>,
        search: suspend (SearchIntent) -> List<MediaItem>,
    ): List<PlanRow> {
        val seen = HashSet<MediaId>()
        val rows = mutableListOf<PlanRow>()
        for (intent in intents) {
            if (rows.size >= MAX_ROWS) break
            if (!intent.isUsable) continue
            val found = runCatching { search(intent) }.getOrNull().orEmpty()
            val fresh = mutableListOf<MediaItem>()
            for (item in found) {
                if (fresh.size >= MAX_PER_ROW) break
                // 跨行去重：同一个视频在片单里出现两次，用户会以为片单重复了
                if (!seen.add(item.id)) continue
                fresh += item
            }
            if (fresh.isEmpty()) continue
            rows += PlanRow(intent = intent, items = fresh)
        }
        return rows
    }
}

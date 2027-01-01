package dev.waylon.weft.tv.ui

import dev.waylon.weft.core.model.Episode

/** 频道分组里「全部」这一项的内部 key。 */
internal const val GROUP_ALL = "__all__"

/** M3U 没有 group-title（或为 Undefined）时归到这一组。 */
internal const val GROUP_UNGROUPED = "__ungrouped__"

/** 直播播单的一个分组：[key] 是过滤键，[label] 是展示名，[count] 是频道数。 */
internal data class ChannelGroup(
    val key: String,
    val label: String,
    val count: Int,
)

/** 频道所属分组键：空白 group-title 统一落到「未分类」。 */
internal fun channelGroupKey(subtitle: String?): String =
    subtitle?.takeIf { it.isNotBlank() } ?: GROUP_UNGROUPED

/**
 * 按频道在播单中的首次出现顺序聚合分组，首项固定为「全部」。
 *
 * 分组顺序跟随上游 M3U 的编辑顺序，不做字母排序——iptv-org 等列表的分组次序本身就是编排好的。
 */
internal fun buildChannelGroups(episodes: List<Episode>): List<ChannelGroup> {
    val counts = LinkedHashMap<String, Int>()
    episodes.forEach { episode ->
        val key = channelGroupKey(episode.subtitle)
        counts[key] = (counts[key] ?: 0) + 1
    }
    val all = ChannelGroup(GROUP_ALL, "全部", episodes.size)
    val groups = counts.map { (key, count) ->
        ChannelGroup(
            key = key,
            label = if (key == GROUP_UNGROUPED) "未分类" else key,
            count = count,
        )
    }
    return listOf(all) + groups
}

/** 取某个分组下的频道；[GROUP_ALL] 返回全部，保持原顺序。 */
internal fun channelsForGroup(episodes: List<Episode>, groupKey: String): List<Episode> =
    if (groupKey == GROUP_ALL) {
        episodes
    } else {
        episodes.filter { channelGroupKey(it.subtitle) == groupKey }
    }

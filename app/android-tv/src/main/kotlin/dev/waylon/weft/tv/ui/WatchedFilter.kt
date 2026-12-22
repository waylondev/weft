package dev.waylon.weft.tv.ui

import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.store.HistoryEntry

/**
 * 播过的东西不再出现在首页与相关推荐里。
 *
 * 电视端首页只有几行，一屏能看到的就那十几张卡；已经播过的视频再摆在那儿，
 * 等于把"还能看什么"的位置浪费掉——用户的原话是
 * "播放过的再回到首页或者列表就不要再出现了，他应该有历史呀，不是有继续观看吗"。
 *
 * 口径是「播过」而不是「看完」：只要有一条历史记录（哪怕只看了两分钟），
 * 就从推荐行里拿掉。想接着看的地方是「继续观看」，那里本来就是按历史排的，
 * 同一张卡在首页出现两次才是真浪费。
 *
 * 两条边界，免得把功能做坏：
 * 1. **只滤首页与相关推荐**，不碰搜索、收藏夹、观看记录——那几个地方是"我要找回它"，
 *    把播过的藏起来才是真的坏了。
 * 2. **滤完的空行直接不显示**（由上层按 items.isEmpty() 跳过），不留一个空标题在那儿。
 */
object WatchedFilter {

    /** 播过的（任何进度都算）视频 key，形如 `providerId:mediaId`。 */
    fun seenKeys(history: List<HistoryEntry>): Set<String> =
        history.asSequence()
            .filter { it.isDisplayable }
            .map { it.key }
            .toSet()

    fun visible(items: List<MediaItem>, seen: Set<String>): List<MediaItem> =
        if (seen.isEmpty()) items else items.filterNot { it.id.toString() in seen }
}

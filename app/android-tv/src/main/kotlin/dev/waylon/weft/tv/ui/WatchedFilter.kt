package dev.waylon.weft.tv.ui

import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.store.HistoryEntry

/**
 * 看过的东西不再出现在首页与相关推荐里。
 *
 * 电视端首页只有几行，一屏能看到的就那十几张卡；已经看完的视频再摆在那儿，
 * 等于把"还能看什么"的位置浪费掉——用户的原话是"看过的再回到首页还出现，不合理"。
 *
 * 三条边界，免得把功能做坏：
 * 1. **只滤"看完"的**（进度 ≥ 92%）。看了两分钟退出来的，说明还想看，应当留在首页；
 * 看到片尾的才叫看过。进度条、`resumePosition` 里也是按"离片尾 5 秒算看完"这条口径。
 * 2. **只滤首页与相关推荐**，不碰搜索、收藏夹、观看记录——那几个地方是"我要找回它"，
 * 把看过的藏起来才是真的坏了。
 * 3. **滤完的空行直接不显示**（由上层按 items.isEmpty() 跳过），不留一个空标题在那儿。
 */
object WatchedFilter {

    /** 看到这个比例就算看过。0.92 与播放器的"离片尾 5 秒算看完"大致对齐。 */
    const val WATCHED_RATIO: Float = 0.92f

    fun keys(history: List<HistoryEntry>): Set<String> =
        history.asSequence()
            .filter { it.isDisplayable }
            .filter { it.progress >= WATCHED_RATIO }
            .map { it.key }
            .toSet()

    fun visible(items: List<MediaItem>, watched: Set<String>): List<MediaItem> =
        if (watched.isEmpty()) items else items.filterNot { it.id.toString() in watched }
}

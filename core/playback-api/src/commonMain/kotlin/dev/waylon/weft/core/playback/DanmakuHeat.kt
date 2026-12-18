package dev.waylon.weft.core.playback

import dev.waylon.weft.core.model.DanmakuComment

/**
 * 一个"高能时刻"。
 *
 * [startMs] 是这一段里弹幕最密集的位置（往前挪一点，让观众有反应时间），
 * [count] 是该窗口内的弹幕条数，用来在界面上做"这段最热"的强弱对比。
 */
data class HotMoment(
    val startMs: Long,
    val count: Int,
)

/**
 * 端侧弹幕热点。
 *
 * 这是本项目里最"AI"却完全不需要模型的一个功能：B 站弹幕本身就是观众集体标注的时间轴，
 * 某一分钟突然刷屏，说明那一刻值得看。电视端最缺的正是"从哪开始看"——两小时的录播，
 * 遥控器拖进度条是折磨，给三个点让他直接跳，体验差一个量级。
 *
 * 三个刻意的取舍：
 * 1. **纯端侧**：不发任何请求、不依赖 AI 配置，因此永远可用；
 * 2. **窗口 30 秒**：再细就变成噪声（一句话刷屏也会成峰），再粗就失去"跳过去看"的意义；
 * 3. **峰值之间至少隔一个窗口**：否则热门视频前三名会挤在同一分钟里，等于只给了一个点。
 */
object DanmakuHeat {

    const val DEFAULT_WINDOW_MS: Long = 30_000
    private const val DEFAULT_TOP = 3

    /** 开头的窗口通常弹幕最多（开场刷屏），不当作高能点：用户本来就从 0 开始看。 */
    private const val SKIP_HEAD_MS: Long = 60_000

    /** 少于这么多窗口时，中位数不足以当基准，改用绝对下限。 */
    private const val MIN_BUCKETS_FOR_MEDIAN = 4

    fun peaks(
        danmaku: List<DanmakuComment>,
        windowMs: Long = DEFAULT_WINDOW_MS,
        top: Int = DEFAULT_TOP,
        durationMs: Long = 0,
    ): List<HotMoment> {
        if (danmaku.isEmpty() || top <= 0 || windowMs <= 0) return emptyList()
        val buckets = HashMap<Long, Int>()
        for (comment in danmaku) {
            val ms = comment.progressMs
            if (ms < SKIP_HEAD_MS) continue
            if (durationMs > 0 && ms > durationMs) continue
            val bucket = ms / windowMs
            buckets[bucket] = (buckets[bucket] ?: 0) + 1
        }
        if (buckets.isEmpty()) return emptyList()
        // 阈值取**中位数**而不是均值：弹幕分布是长尾的，一个爆点就能把均值拉高，
        // 结果第二个爆点反而被判成"平均水平"漏掉。中位数对稀疏与长视频都稳。
        val sortedCounts = buckets.values.sorted()
        val median = sortedCounts[sortedCounts.size / 2].toDouble()
        // 桶太少时中位数没有意义：全场只有一个爆点的话，它自己就是中位数，
        // floor 于是变成"峰值的两倍"，结论永远是"没有高能"。
        // 这时退回绝对下限（30 秒内 3 条），短片和单爆点视频才判得出来。
        val floor = if (sortedCounts.size < MIN_BUCKETS_FOR_MEDIAN) 3.0 else maxOf(3.0, median * 2.0)
        val candidates = buckets.entries
            .filter { it.value >= floor }
            .sortedByDescending { it.value }
        val picked = mutableListOf<HotMoment>()
        for (entry in candidates) {
            val startMs = entry.key * windowMs
            if (picked.any { kotlin.math.abs(it.startMs - startMs) < windowMs }) continue
            // 往前让 3 秒，观众按下去时正好接上那一波
            picked += HotMoment(startMs = (startMs - 3_000).coerceAtLeast(0), count = entry.value)
            if (picked.size >= top) break
        }
        return picked.sortedBy { it.startMs }
    }
}

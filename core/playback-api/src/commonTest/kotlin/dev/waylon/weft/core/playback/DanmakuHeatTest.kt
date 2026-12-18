package dev.waylon.weft.core.playback

import dev.waylon.weft.core.model.DanmakuComment
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DanmakuHeatTest {

    private fun dm(sec: Int, text: String = "x") = DanmakuComment(progressMs = sec * 1000L, text = text)

    /** 在 [sec] 落 [n] 条：模拟"那一段突然刷屏"。 */
    private fun burst(sec: Int, n: Int, out: MutableList<DanmakuComment>) {
        repeat(n) { out += dm(sec, "弹幕$it") }
    }

    @Test
    fun `most crowded window wins`() {
        val all = mutableListOf<DanmakuComment>()
        // 平淡段落：每 5 秒 1 条（真实视频里"没人发弹幕"就是这个密度）
        (0..600 step 5).forEach { all += dm(it) }
        // 180 秒附近一次爆发
        burst(sec = 182, n = 40, out = all)
        burst(sec = 300, n = 20, out = all)

        val peaks = DanmakuHeat.peaks(all, durationMs = 600_000)
        assertTrue(peaks.isNotEmpty())
        // 最热的应该是 180 秒那一段（往前让 3 秒）
        assertEquals(177_000, peaks.first().startMs)
        assertTrue(peaks.first().count >= 40)
        assertEquals(2, peaks.size, "两次爆发各算一个点")
    }

    @Test
    fun `opening rush is not treated as a highlight`() {
        val all = mutableListOf<DanmakuComment>()
        // 开场 10 秒刷 100 条，后面很平
        (10..20).forEach { sec -> repeat(10) { all += dm(sec) } }
        (60..600 step 30).forEach { all += dm(it) }
        val peaks = DanmakuHeat.peaks(all, durationMs = 700_000)
        assertTrue(peaks.none { it.startMs < 30_000 }, "用户本来就从开头看，开场刷屏不是高能点")
    }

    @Test
    fun `peaks do not crowd into the same window`() {
        val all = mutableListOf<DanmakuComment>()
        // 一个窗口里塞很多，周围也高
        repeat(80) { all += dm(200) }
        repeat(60) { all += dm(210) }
        repeat(50) { all += dm(225) }
        val peaks = DanmakuHeat.peaks(all, durationMs = 600_000)
        assertTrue(peaks.isNotEmpty(), "挤在一起也要给出至少一个点")
        val times = peaks.map { it.startMs }
        assertEquals(times.distinct(), times)
        timeLoop@ for (i in times.indices) {
            for (j in i + 1 until times.size) {
                assertTrue(kotlin.math.abs(times[i] - times[j]) >= DanmakuHeat.DEFAULT_WINDOW_MS)
            }
        }
    }

    @Test
    fun `a single burst in a quiet video is still found`() {
        // 全场只有第 4 分钟那一波：中位数会被它自己顶到峰值，阈值随之失效
        val all = (0 until 40).map { dm(240 + it / 20) }
        val peaks = DanmakuHeat.peaks(all, durationMs = 600_000)
        assertTrue(peaks.isNotEmpty(), "只有一个爆点的视频也必须给得出高能时刻")
        assertEquals(237_000, peaks.first().startMs, "落点会往前让 3 秒，按下去正好接上那一波")
    }

    @Test
    fun `empty or degenerate input is safe`() {
        assertTrue(DanmakuHeat.peaks(emptyList()).isEmpty())
        assertTrue(DanmakuHeat.peaks(listOf(dm(100)), top = 0).isEmpty())
        assertTrue(DanmakuHeat.peaks(listOf(dm(30), dm(31))).isEmpty(), "两条不足以称高能")
    }
}

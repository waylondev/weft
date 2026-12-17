package dev.waylon.weft.core.model

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 清晰度上限策略。这里钉的是"用户选了 480p，真的只会拿到 480p"，
 * 以及"筛空了要退回全量"——后者是防止改了策略后某些源直接点不开。
 */
class QualityPolicyTest {

    private fun candidate(height: Int?) = PlaybackCandidate(
        url = "https://example.invalid/${height ?: "unknown"}.mp4",
        container = Container.PROGRESSIVE,
        height = height,
    )

    @Test
    fun `auto keeps everything sorted by height descending`() {
        val input = listOf(candidate(360), candidate(1080), candidate(720))
        val result = QualityPolicy.apply(input, Quality.AUTO)
        assertEquals(listOf(1080, 720, 360), result.map { it.height })
    }

    @Test
    fun `ceiling drops higher candidates`() {
        val input = listOf(candidate(360), candidate(1080), candidate(720))
        assertEquals(listOf(720, 360), QualityPolicy.apply(input, Quality.HD).map { it.height })
        assertEquals(listOf(360), QualityPolicy.apply(input, Quality.SD).map { it.height })
    }

    @Test
    fun `candidate exactly on the ceiling is kept`() {
        assertEquals(listOf(480), QualityPolicy.apply(listOf(candidate(480)), Quality.SD).map { it.height })
    }

    @Test
    fun `falls back to all candidates when nothing fits ceiling`() {
        val input = listOf(candidate(1080), candidate(720))
        // 源只提供高于上限的档位时，仍然要让片子能播
        assertEquals(listOf(1080, 720), QualityPolicy.apply(input, Quality.SD).map { it.height })
    }

    @Test
    fun `unknown heights do not win over known ones and never empty the list`() {
        val known = candidate(480)
        val unknown = candidate(null)
        val result = QualityPolicy.apply(listOf(unknown, known), Quality.SD)
        assertEquals(listOf(480), result.map { it.height })

        // 全部高度未知时退回全量，顺序保持入参（降序排序对 null 视为 0，稳定排序保留原序）
        assertEquals(listOf(null, null), QualityPolicy.apply(listOf(unknown, unknown), Quality.SD).map { it.height })
    }

    @Test
    fun `empty input stays empty`() {
        assertEquals(emptyList(), QualityPolicy.apply(emptyList(), Quality.FHD))
    }
}

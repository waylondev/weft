package dev.waylon.weft.tv.player

import org.junit.Test
import kotlin.test.assertEquals

/**
 * 弹幕内缩。这几条对应的是真机上"弹幕跑到左右黑边上，看起来像渲染越界"。
 *
 * 注意这里只测纯几何：`fit` 关掉时必须原样返回 0，否则拉伸模式下画面会被白白缩进一圈。
 */
class PlayerGeometryTest {

    private val phoneW = 1080f
    private val phoneH = 2244f

    @Test
    fun `16 by 9 video on a tall phone is inset vertically`() {
        val (left, top) = displayInsets(phoneW, phoneH, 1920, 1080, fit = true)
        assertEquals(0f, left, 0.5f)
        // 画面宽度撑满，高度 = 1080 / (16/9) = 607.5，上下各留 (2244 - 607.5) / 2
        assertEquals((phoneH - phoneW / (16f / 9f)) / 2f, top, 0.5f)
    }

    @Test
    fun `4 by 3 video on a tall phone is inset vertically too`() {
        val (left, top) = displayInsets(phoneW, phoneH, 640, 480, fit = true)
        assertEquals(0f, left, 0.5f)
        assertEquals((phoneH - phoneW / (4f / 3f)) / 2f, top, 0.5f)
    }

    @Test
    fun `portrait video in a landscape container is inset horizontally`() {
        // 竖屏片源（9:16）放进横屏容器：高度撑满，左右各留一条黑边
        val (left, top) = displayInsets(1920f, 1080f, 1080, 1920, fit = true)
        assertEquals(0f, top, 0.5f)
        assertEquals((1920f - 1080f * (1080f / 1920f)) / 2f, left, 0.5f)
    }

    @Test
    fun `ultra wide video is inset vertically`() {
        // 21:9 片源放进 16:9 容器：宽度撑满，上下各留一条
        val (left, top) = displayInsets(1920f, 1080f, 2560, 1080, fit = true)
        assertEquals(0f, left, 0.5f)
        assertEquals((1080f - 1920f / (2560f / 1080f)) / 2f, top, 0.5f)
    }

    @Test
    fun `stretch and crop modes never inset`() {
        assertEquals(0f to 0f, displayInsets(phoneW, phoneH, 1920, 1080, fit = false))
    }

    @Test
    fun `unknown frame size or container means no inset`() {
        assertEquals(0f to 0f, displayInsets(phoneW, phoneH, 0, 0, fit = true))
        assertEquals(0f to 0f, displayInsets(0f, 0f, 1920, 1080, fit = true))
    }
}

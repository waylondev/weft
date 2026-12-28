package dev.waylon.weft.tv.player

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 画面比例三档的几何：真机上「拉伸」「裁切」曾经和「适应」长得一模一样，
 * 所以这里把每档的结果钉成可读的数字，改坏了单测先炸。
 */
class VideoFitTest {

    private val viewW = 2244
    private val viewH = 1080
    private val wide = 16f / 9f

    @Test
    fun fitShrinksToFullPicture() {
        // 16:9 片源放进 19.5:9 屏幕：高度用满，左右各留 162px 黑边
        val fit = videoFit(viewW, viewH, wide, 0)
        assertEquals(1920f / viewW, fit.scaleX, 0.0001f)
        assertEquals(1f, fit.scaleY, 0.0001f)
        assertEquals(162f, fit.dx, 0.001f)
        assertEquals(0f, fit.dy, 0.001f)
    }

    @Test
    fun stretchFillsWithoutLetterbox() {
        val fit = videoFit(viewW, viewH, wide, 1)
        assertEquals(1f, fit.scaleX, 0f)
        assertEquals(1f, fit.scaleY, 0f)
        assertEquals(0f, fit.dx, 0f)
        assertEquals(0f, fit.dy, 0f)
    }

    @Test
    fun cropFillsAndOverflowsVertically() {
        // 铺满宽度后画面比屏幕高：上下各被裁掉 91px
        val fit = videoFit(viewW, viewH, wide, 2)
        assertEquals(1f, fit.scaleX, 0.0001f)
        assertEquals(viewW / wide / viewH, fit.scaleY, 0.0001f)
        assertEquals(0f, fit.dx, 0.001f)
        assertEquals(-(viewW / wide / viewH * viewH - viewH) / 2f, fit.dy, 0.5f)
    }

    @Test
    fun tallVideoCropsVertically() {
        // 4:3 片源（Rickroll 那种）放进 19.5:9 屏幕：铺满宽度后画面更高，上下各裁一半多出来
        val fit = videoFit(viewW, viewH, 4f / 3f, 2)
        assertEquals(1f, fit.scaleX, 0.0001f)
        assertEquals(viewW / (4f / 3f) / viewH, fit.scaleY, 0.0001f)
        assertEquals(0f, fit.dx, 0.001f)
        assertEquals(-(viewW / (4f / 3f) - viewH) / 2f, fit.dy, 0.5f)
    }

    @Test
    fun unknownAspectLeavesContentAlone() {
        val fit = videoFit(viewW, viewH, 0f, 2)
        assertEquals(1f, fit.scaleX, 0f)
        assertEquals(0f, fit.dy, 0f)
    }

    @Test
    fun zeroSizedViewIsSafe() {
        val fit = videoFit(0, 0, wide, 1)
        assertEquals(1f, fit.scaleX, 0f)
    }
}

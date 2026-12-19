package dev.waylon.weft.tv.ui

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UiScaleTest {
    @Test
    fun tv_is_not_scaled() {
        // 小米电视/盒子常见的 960×540dp、1920×1080dp
        assertEquals(1f, uiScaleFor(540, 960))
        assertEquals(1f, uiScaleFor(1080, 1920))
    }

    @Test
    fun phone_landscape_is_scaled_down() {
        // MI 8 SE 横屏：2244×1080 px @440dpi ≈ 816×393dp
        assertEquals(0.78f, uiScaleFor(393, 816))
    }

    @Test
    fun mid_sizes_are_between() {
        val scale = uiScaleFor(450, 800)
        assertTrue(scale in 0.78f..1f)
        assertEquals(0.86f, scale)
    }

    @Test
    fun unknown_config_does_not_break() {
        assertEquals(1f, uiScaleFor(0, 0))
    }
}

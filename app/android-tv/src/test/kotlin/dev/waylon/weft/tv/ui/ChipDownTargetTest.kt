package dev.waylon.weft.tv.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 分区行 DOWN 声明式焦点桥决策回归。
 *
 * 真机故障（MI 8 SE，347）：首页深滚动后 index=0 首卡已被 LazyGrid 回收，分区行 DOWN 仍把
 * 焦点显式指向悬空的首卡 FocusRequester，框架几何导航被这个无效目标覆盖，表现为
 * 「分区行按 DOWN 下不到卡片、焦点像丢了，再按一次 BACK 回到分区行左右才恢复」。
 */
class ChipDownTargetTest {

    @Test
    fun `no content always routes to wall action even at top`() {
        assertEquals(ChipDownTarget.WallAction, chipDownTarget(wallHasContent = false, wallAtTop = true))
        assertEquals(ChipDownTarget.WallAction, chipDownTarget(wallHasContent = false, wallAtTop = false))
    }

    @Test
    fun `content at top routes to first card`() {
        assertEquals(ChipDownTarget.FirstCard, chipDownTarget(wallHasContent = true, wallAtTop = true))
    }

    @Test
    fun `content scrolled deep uses geometry instead of dangling first card`() {
        assertEquals(ChipDownTarget.Geometry, chipDownTarget(wallHasContent = true, wallAtTop = false))
    }
}

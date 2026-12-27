package dev.waylon.weft.tv.ui

import dev.waylon.weft.ui.tv.FocusMemory
import org.junit.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 返回时"焦点还给谁"。
 *
 * 真机上从热门分区点进一条视频、看完退出来，焦点会掉到顶部页签上——原因是那张卡
 * 已经被"看过即隐藏"过滤掉了，按 id 永远找不回来。所以这里固定两条：
 * 1. 原卡片还在，就还给原卡片（用户要的是"同一条视频"）；
 * 2. 原卡片不在了，就落回它原来的位置（用户要的是"还在原地"）。
 * 3. 没有位置的控件（按钮、入口卡）永远不能被"位置"误命中。
 */
class FocusRestoreTest {

    @Test
    fun `原卡片还在时认卡`() {
        assertTrue(FocusMemory.claimsRestore("bili:BV1", 3, "bili:BV1", 7))
    }

    @Test
    fun `原卡片被过滤掉时按原位置落回`() {
        assertTrue(FocusMemory.claimsRestore("bili:BV1", 3, "bili:BV9", 3))
    }

    @Test
    fun `既不是原卡也不是原位置的不接`() {
        assertFalse(FocusMemory.claimsRestore("bili:BV1", 3, "bili:BV9", 4))
    }

    @Test
    fun `没有位置的按钮不会被位置误命中`() {
        assertFalse(FocusMemory.claimsRestore("bili:BV1", 3, null, null))
        assertFalse(FocusMemory.claimsRestore("bili:BV1", 3, "player:play", null))
    }

    @Test
    fun `离开时没有位置信息时只认卡`() {
        assertFalse(FocusMemory.claimsRestore("bili:BV1", null, "bili:BV9", 3))
        assertTrue(FocusMemory.claimsRestore("bili:BV1", null, "bili:BV1", 3))
    }
}

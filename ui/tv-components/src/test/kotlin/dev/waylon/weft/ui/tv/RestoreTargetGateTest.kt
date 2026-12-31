package dev.waylon.weft.ui.tv

import org.junit.After
import org.junit.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 分区行 DOWN 消费按键前的「恢复点可达性」闸门。
 *
 * 真机复现过：从详情/播放返回首页后，全局记忆里的恢复点被跨页焦点覆盖，首页没有任何卡能
 * 认领它；旧逻辑仍消费 DOWN 并发起一次注定落空的异步恢复，声明式焦点桥被旁路，表现为
 * 「分区行按 DOWN 没反应」，直到按 BACK 清掉记忆才恢复。闸门必须保证：只有当前已组合的
 * 卡片能接住（认 key 或认 index）时才允许消费按键。
 */
class RestoreTargetGateTest {

    @After
    fun tearDown() {
        FocusMemory.clearMountedTargets()
    }

    @Test
    fun `没有任何挂载目标时不可恢复`() {
        assertFalse(FocusMemory.canRestoreSpot(FocusMemory.Spot("bili:1", 0)))
        assertFalse(FocusMemory.canRestoreSpot(null))
    }

    @Test
    fun `key 命中已挂载卡片时可恢复，即使位置不同`() {
        FocusMemory.mountTarget("bili:1", 0)
        assertTrue(FocusMemory.canRestoreSpot(FocusMemory.Spot("bili:1", 9)))
    }

    @Test
    fun `位置命中已挂载卡片时可恢复，即使 key 不同`() {
        FocusMemory.mountTarget("bili:1", 3)
        assertTrue(FocusMemory.canRestoreSpot(FocusMemory.Spot("other:9", 3)))
    }

    @Test
    fun `key 和位置都不命中时不可恢复`() {
        FocusMemory.mountTarget("bili:1", 3)
        assertFalse(FocusMemory.canRestoreSpot(FocusMemory.Spot("bili:9", 8)))
    }

    @Test
    fun `同一位置多张卡按引用计数，回收一张后仍可恢复，全部回收后不可`() {
        FocusMemory.mountTarget("a", 2)
        FocusMemory.mountTarget("b", 2)
        FocusMemory.unmountTarget("a", 2)
        assertTrue(FocusMemory.canRestoreSpot(FocusMemory.Spot("x", 2)))
        FocusMemory.unmountTarget("b", 2)
        assertFalse(FocusMemory.canRestoreSpot(FocusMemory.Spot("x", 2)))
    }

    @Test
    fun `只挂 key 时位置不参与判定，只挂位置时 key 不参与`() {
        FocusMemory.mountTarget("a", null)
        assertTrue(FocusMemory.canRestoreSpot(FocusMemory.Spot("a", null)))
        assertFalse(FocusMemory.canRestoreSpot(FocusMemory.Spot("zzz", 0)))

        FocusMemory.clearMountedTargets()
        FocusMemory.mountTarget(null, 5)
        assertTrue(FocusMemory.canRestoreSpot(FocusMemory.Spot("zzz", 5)))
        assertFalse(FocusMemory.canRestoreSpot(FocusMemory.Spot("zzz", null)))
    }
}

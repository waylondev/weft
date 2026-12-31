package dev.waylon.weft.ui.tv

import org.junit.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 返回焦点恢复耗尽后的清理契约。
 *
 * 真机故障（MI 8 SE，347）：从详情/播放返回首页，异步恢复在真机上“假成功”或目标已被回收，
 * 重试耗尽后若只 `cancelRestore()`（仅清 pending），`lastKey/lastIndex` 记忆点仍在；分区行
 * 下一次 DOWN 会再次判定 canRestoreSpot 并 requestRestore、消费按键，表现为 DOWN 没反应，
 * 要再按一次 BACK 把焦点重置到分区行、左右才恢复。失败收口必须 clearSpot()。
 */
class FocusRestoreSpotClearTest {

    @Test
    fun `恢复耗尽后 clearSpot 使下一次 DOWN 不再重复恢复吞键`() {
        // FocusMemory 是 object 单例，先隔离状态，避免同 JVM 其他焦点用例互相污染。
        FocusMemory.clearSpot()
        FocusMemory.clearMountedTargets()

        FocusMemory.note("bili:BV1", 3)
        FocusMemory.mountTarget("bili:BV1", 3)
        FocusMemory.requestRestore()
        assertTrue(FocusMemory.restorePending)
        assertTrue(FocusMemory.canRestoreSpot(FocusMemory.spot))

        // 旧的失败收口只 cancelRestore：pending 清了，但记忆点还在，DOWN 仍会再次发起恢复。
        FocusMemory.cancelRestore()
        assertFalse(FocusMemory.restorePending)
        assertTrue(FocusMemory.canRestoreSpot(FocusMemory.spot))

        // 新的失败收口 clearSpot：记忆点一并清除，下一次 DOWN 放行给几何导航 / 显式首卡桥。
        FocusMemory.clearSpot()
        assertFalse(FocusMemory.restorePending)
        assertFalse(FocusMemory.canRestoreSpot(FocusMemory.spot))

        FocusMemory.clearMountedTargets()
    }
}

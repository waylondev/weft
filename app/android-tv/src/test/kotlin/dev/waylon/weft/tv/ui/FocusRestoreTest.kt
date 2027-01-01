package dev.waylon.weft.tv.ui

import dev.waylon.weft.ui.tv.FocusMemory
import org.junit.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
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

    @Test
    fun `同一分组内按位置恢复`() {
        assertTrue(FocusMemory.claimsRestore("ch1", 3, "ch9", 3, "news", "news"))
    }

    @Test
    fun `跨分组的同序号位置不能误恢复`() {
        // 离开时在「新闻」组第 3 格，返回后分组被切到「全部」，同序号是另一个频道。
        assertFalse(FocusMemory.claimsRestore("ch1", 3, "other", 3, "news", "all"))
    }

    @Test
    fun `跨分组但稳定 id 命中仍恢复原卡`() {
        // 卡还在（例如同时属于「新闻」和「全部」），key 命中优先于位置上下文限制。
        assertTrue(FocusMemory.claimsRestore("ch1", 3, "ch1", 9, "news", "all"))
    }

    @Test
    fun `未声明上下文时保持旧的位置恢复行为`() {
        // 首页 / 搜索等不传 scope：任一侧为 null 都不做分组限制。
        assertTrue(FocusMemory.claimsRestore("ch1", 3, "ch9", 3, null, "all"))
        assertTrue(FocusMemory.claimsRestore("ch1", 3, "ch9", 3, "news", null))
    }

    @Test
    fun `恢复进行中默认落到首格不污染离开点`() {
        // 真机（355 成功播放返回）：列表重建时系统先把焦点默认给首格 Anshun(index0)，
        // 它不是离开时的 CCTV-13(index3)。这次 note 不能覆盖 spot，否则恢复会被默认落点劫持。
        FocusMemory.clearSpot()
        FocusMemory.note("cctv13", 3, "news")
        FocusMemory.requestRestore()
        assertTrue(FocusMemory.restorePending)

        FocusMemory.note("anshun", 0, "news")

        val spot = assertNotNull(FocusMemory.spot)
        assertTrue(spot.key == "cctv13")
        assertTrue(spot.index == 3)
        assertTrue(spot.scope == "news")
        assertTrue(FocusMemory.restorePending)

        // 目标卡随后获焦，才算恢复完成。
        FocusMemory.note("cctv13", 3, "news")
        assertFalse(FocusMemory.restorePending)
        FocusMemory.clearSpot()
    }

    @Test
    fun `恢复进行中同位置兜底卡获焦后更新为当前卡并落地`() {
        FocusMemory.clearSpot()
        FocusMemory.note("gone", 3, "news")
        FocusMemory.requestRestore()

        // 原卡被过滤，同组同位置的新卡接住：index 命中，落地并把 spot 更新成当前卡。
        FocusMemory.note("newcard", 3, "news")

        assertFalse(FocusMemory.restorePending)
        assertTrue(assertNotNull(FocusMemory.spot).key == "newcard")
        FocusMemory.clearSpot()
    }

    @Test
    fun `默认落点的污染不会让目标卡随后认领失败`() {
        FocusMemory.clearSpot()
        FocusMemory.note("cctv13", 3, "news")
        FocusMemory.requestRestore()

        // 非目标首格先获焦（被忽略、不覆盖）。
        FocusMemory.note("anshun", 0, "news")

        // 新一轮信号下，目标卡仍能按 key + 位置 + 上下文认领。
        assertTrue(FocusMemory.claimRestore("cctv13", 3, "news"))
        FocusMemory.clearSpot()
    }
}

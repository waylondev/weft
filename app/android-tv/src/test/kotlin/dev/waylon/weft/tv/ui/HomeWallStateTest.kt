package dev.waylon.weft.tv.ui

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 首页内容墙状态互斥规则：
 * 同一时刻只有一个主反馈（加载 / 错误 / 空 / 内容），源级弱提示只在有内容时叠加，
 * 防止"两个异常 + 两个重试"和"加载中误报空/错误"回潮。
 */
class HomeWallStateTest {

    @Test
    fun contentWinsOverEverything() {
        // 有卡片时永远是内容态：整页错误、加载、空态都不能盖住墙。
        assertEquals(
            WallFeedback.Content,
            wallFeedback(hasItems = true, loading = true, error = "stale"),
        )
    }

    @Test
    fun loadingTakesPrecedenceOverStaleError() {
        // 点重试后旧 error 可能还在，加载中必须显示加载，而不是旧错误。
        assertEquals(
            WallFeedback.Loading,
            wallFeedback(hasItems = false, loading = true, error = "stale"),
        )
    }

    @Test
    fun errorWhenEmptyAndNotLoading() {
        assertEquals(
            WallFeedback.Error,
            wallFeedback(hasItems = false, loading = false, error = "内容源暂时没有响应"),
        )
    }

    @Test
    fun emptyFallbackWhenNothingAndNoError() {
        // 加载结束、无错误标记、也没有卡片：落空态+重试，绝不留一块空白。
        assertEquals(
            WallFeedback.Empty,
            wallFeedback(hasItems = false, loading = false, error = null),
        )
    }

    @Test
    fun healthBarOnlyWithContentAndNoPageError() {
        assertTrue(shouldShowSourceHealthBar(error = null, hasItems = true, failedCount = 1))

        // 整页错误：ErrorPane 唯一承接，不叠加横幅。
        assertFalse(shouldShowSourceHealthBar(error = "x", hasItems = false, failedCount = 1))
        // 无内容（空/加载）：主状态承接，不显示"其他源照常"。
        assertFalse(shouldShowSourceHealthBar(error = null, hasItems = false, failedCount = 1))
        // 有内容但同时挂着整页错误：不重复。
        assertFalse(shouldShowSourceHealthBar(error = "x", hasItems = true, failedCount = 1))
        // 没有失败源。
        assertFalse(shouldShowSourceHealthBar(error = null, hasItems = true, failedCount = 0))
    }
}

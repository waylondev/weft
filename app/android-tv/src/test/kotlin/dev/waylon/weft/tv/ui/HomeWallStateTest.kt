package dev.waylon.weft.tv.ui

import dev.waylon.weft.core.model.ContentFailure
import dev.waylon.weft.core.model.ContentState
import dev.waylon.weft.core.model.EmptyReason
import dev.waylon.weft.core.model.FailureKind
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.MediaItem
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * 首页内容墙状态裁决 [homeWallState] 的互斥规则：
 * 同一时刻只有一个主反馈（加载 / 错误 / 空 / 内容），且「失败」绝不能被误判成「空」
 * （真机复现：断网切 B站分区却显示空盒）。源级弱提示只在有内容时由 UI 叠加，不在此裁决。
 */
class HomeWallStateTest {

    private val item = MediaItem(id = MediaId("bili", "1"), title = "测试视频")
    private val failure = ContentFailure(FailureKind.Network, "网络连接失败")

    @Test
    fun contentWinsOverEverything() {
        // 有卡片时永远是内容态：整页错误、加载、空确认都不能盖住墙。
        val state = homeWallState(
            items = listOf(item),
            firstPageLoading = true,
            failure = failure,
            emptyReason = EmptyReason.NoData,
        )
        val success = assertIs<ContentState.Success<List<MediaItem>>>(state)
        assertEquals(listOf(item), success.data)
    }

    @Test
    fun loadingTakesPrecedenceOverStaleError() {
        // 点重试后旧 failure 可能还在，加载中必须显示加载，而不是旧错误。
        val state = homeWallState(
            items = emptyList(),
            firstPageLoading = true,
            failure = failure,
            emptyReason = null,
        )
        assertIs<ContentState.Loading>(state)
    }

    @Test
    fun errorWhenEmptyAndNotLoading() {
        val state = homeWallState(
            items = emptyList(),
            firstPageLoading = false,
            failure = failure,
            emptyReason = null,
        )
        val error = assertIs<ContentState.Error>(state)
        assertEquals(FailureKind.Network, error.failure.kind)
    }

    @Test
    fun errorWinsOverEmptyConfirmation() {
        // 失败优先于「空确认」：不能把取数失败包装成「这里本来就没有」。
        val state = homeWallState(
            items = emptyList(),
            firstPageLoading = false,
            failure = failure,
            emptyReason = EmptyReason.NoData,
        )
        assertIs<ContentState.Error>(state)
    }

    @Test
    fun emptyWhenUpstreamConfirmedAndNoError() {
        val state = homeWallState(
            items = emptyList(),
            firstPageLoading = false,
            failure = null,
            emptyReason = EmptyReason.NoData,
        )
        val empty = assertIs<ContentState.Empty>(state)
        assertEquals(EmptyReason.NoData, empty.reason)
    }

    @Test
    fun unconfiguredShowsConfigureEmpty() {
        // 一个源都没启用：语义是「去配置」，不是网络错误，也不是无限加载。
        val state = homeWallState(
            items = emptyList(),
            firstPageLoading = false,
            failure = null,
            emptyReason = EmptyReason.Unconfigured,
        )
        val empty = assertIs<ContentState.Empty>(state)
        assertEquals(EmptyReason.Unconfigured, empty.reason)
    }

    @Test
    fun loadingFallbackWhenNothingConfirmed() {
        // 加载结束、无错误、也未确认空：兜底加载，绝不留一块无法操作的空白。
        val state = homeWallState(
            items = emptyList(),
            firstPageLoading = false,
            failure = null,
            emptyReason = null,
        )
        assertIs<ContentState.Loading>(state)
    }
}

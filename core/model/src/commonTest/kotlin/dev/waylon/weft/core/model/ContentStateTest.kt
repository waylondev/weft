package dev.waylon.weft.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 统一内容状态内核的契约测试：
 * - 失败分类映射完整、可重试性与出口动作正确；
 * - [ContentStates.resolve] 的互斥优先级（有内容不被错误盖墙、加载优先于旧错误、失败与真空区分）。
 */
class ContentStateTest {

    // ---- ContentFailures ----

    @Test
    fun nullErrorMapsToUnavailableAndRetryable() {
        val f = ContentFailures.from(null)
        assertEquals(FailureKind.Unavailable, f.kind)
        assertTrue(f.retryable)
        assertTrue(f.message.isNotBlank())
    }

    @Test
    fun providerErrorsMapToKinds() {
        assertEquals(FailureKind.Network, ContentFailures.from(ProviderError.Network()).kind)
        assertEquals(FailureKind.Timeout, ContentFailures.from(ProviderError.Timeout()).kind)
        assertEquals(FailureKind.RateLimited, ContentFailures.from(ProviderError.RateLimited(1500)).kind)
        assertEquals(FailureKind.UpstreamChanged, ContentFailures.from(ProviderError.UpstreamChanged()).kind)
    }

    @Test
    fun authErrorIsNotRetryableButHasLoginAndBackExit() {
        val f = ContentFailures.from(ProviderError.AuthRequired())
        assertEquals(FailureKind.AuthRequired, f.kind)
        assertFalse(f.retryable)
        assertTrue(f.actions.any { it.key == StateAction.LOGIN })
        assertTrue(f.actions.any { it.key == StateAction.BACK })
    }

    @Test
    fun notFoundAndRegionAndUnsupportedGiveBackExitWithoutRetry() {
        listOf(
            ProviderError.NotFound(),
            ProviderError.RegionBlocked(),
            ProviderError.Unsupported(),
        ).forEach { error ->
            val f = ContentFailures.from(error)
            assertFalse(f.retryable, "分类 ${f.kind} 不应给无意义的重试")
            assertTrue(f.actions.any { it.key == StateAction.BACK }, "分类 ${f.kind} 必须有返回出口")
        }
    }

    @Test
    fun unsupportedAndTimeoutPreferExplicitUserMessage() {
        // provider 显式给出的中文引导可以上 UI；日志 message 与它分离。
        val guided = ContentFailures.from(
            ProviderError.Unsupported("technical log", userMessage = "这条订阅里没有可播放的站点"),
        )
        assertEquals(FailureKind.Unsupported, guided.kind)
        assertEquals("这条订阅里没有可播放的站点", guided.message)
        assertFalse(guided.retryable)
        assertTrue(guided.actions.any { it.key == StateAction.BACK })

        val timeout = ContentFailures.from(
            ProviderError.Timeout("all sources unreachable", userMessage = "站点暂时都没有响应，稍后重试"),
        )
        assertEquals(FailureKind.Timeout, timeout.kind)
        assertEquals("站点暂时都没有响应，稍后重试", timeout.message)
        assertTrue(timeout.retryable)

        // 未提供引导（null / 空白）时回退统一文案，绝不把仅用于日志的 message 透给用户。
        val fallback = ContentFailures.from(ProviderError.Unsupported("technical detail"))
        assertEquals(ContentMessages.of(FailureKind.Unsupported), fallback.message)
        val blank = ContentFailures.from(ProviderError.Timeout(userMessage = "   "))
        assertEquals(ContentMessages.of(FailureKind.Timeout), blank.message)
    }

    @Test
    fun networkPrefersExplicitUserMessageAndFallsBackWithoutLeak() {
        val guided = ContentFailures.from(
            ProviderError.Network("请求失败 https://example.com/config.json", userMessage = "订阅地址暂时无法访问"),
        )
        assertEquals(FailureKind.Network, guided.kind)
        assertEquals("订阅地址暂时无法访问", guided.message)

        // 未给引导时回退统一文案，且绝不把含 URL 的日志 message 透给用户。
        val fallback = ContentFailures.from(ProviderError.Network("请求失败 https://example.com/config.json"))
        assertEquals(ContentMessages.of(FailureKind.Network), fallback.message)
        assertFalse(fallback.message.contains("example.com"))

        val blank = ContentFailures.from(ProviderError.Network(userMessage = "   "))
        assertEquals(ContentMessages.of(FailureKind.Network), blank.message)
    }

    @Test
    fun upstreamChangedPrefersExplicitUserMessageAndFallsBackWithoutLeak() {
        // B 站 -400 等模糊业务码：provider 显式给出脱敏的业务报错（短 message + 错误码），可上 UI。
        val guided = ContentFailures.from(
            ProviderError.UpstreamChanged(
                "接口返回 -400 请求错误",
                userMessage = "暂时访问不到：请求错误（错误码 -400）",
            ),
        )
        assertEquals(FailureKind.UpstreamChanged, guided.kind)
        assertEquals("暂时访问不到：请求错误（错误码 -400）", guided.message)
        assertTrue(guided.retryable)

        // 未给 userMessage 时回退统一文案；仅用于日志、可能含 URL 的 message 不上 UI。
        val fallback = ContentFailures.from(
            ProviderError.UpstreamChanged("接口返回 -500 内部错误 https://api.example.com/x"),
        )
        assertEquals(ContentMessages.of(FailureKind.UpstreamChanged), fallback.message)
        assertFalse(fallback.message.contains("example.com"))
    }

    @Test
    fun rateLimitCarriesRetryAfter() {
        val f = ContentFailures.from(ProviderError.RateLimited(retryAfterMs = 4200))
        assertEquals(4200, f.retryAfterMs)
    }

    @Test
    fun unknownThrowableMapsToUnknownWithoutLeakingMessage() {
        val f = ContentFailures.from(IllegalStateException("secret stack detail"))
        assertEquals(FailureKind.Unknown, f.kind)
        // 统一文案，不把技术异常 message 透给用户。
        assertFalse(f.message.contains("secret stack detail"))
    }

    @Test
    fun platformNetworkExceptionNameIsFallbackClassified() {
        // commonTest 没有 java.io.IOException，用类名兜底验证边界识别。
        class FakeIOException : RuntimeException()

        val f = ContentFailures.from(FakeIOException())
        assertEquals(FailureKind.Network, f.kind)
    }

    // ---- ContentStates.resolve ----

    @Test
    fun dataWithoutRefreshingIsSuccess() {
        assertEquals(
            ContentState.Success("wall"),
            ContentStates.resolve(data = "wall", initialLoading = false),
        )
    }

    @Test
    fun dataWithRefreshingIsRefreshingAndKeepsWall() {
        val state = ContentStates.resolve(
            data = "wall",
            initialLoading = false,
            refreshing = true,
            failure = ContentFailures.from(ProviderError.Timeout()),
        )
        assertEquals(ContentState.Refreshing("wall"), state)
    }

    @Test
    fun loadingWinsOverStaleFailureWhenNoData() {
        val state = ContentStates.resolve(
            data = null,
            initialLoading = true,
            failure = ContentFailures.from(ProviderError.Network()),
        )
        assertEquals(ContentState.Loading, state)
    }

    @Test
    fun failureWhenEmptyAndNotLoading() {
        val state = ContentStates.resolve(
            data = null,
            initialLoading = false,
            failure = ContentFailures.from(ProviderError.Timeout()),
        )
        assertTrue(state is ContentState.Error)
        assertEquals(FailureKind.Timeout, state.failure.kind)
    }

    @Test
    fun confirmedEmptyIsDistinctFromFailure() {
        val state = ContentStates.resolve(
            data = null,
            initialLoading = false,
            emptyReason = EmptyReason.NoData,
        )
        assertEquals(ContentState.Empty(EmptyReason.NoData), state)
    }

    @Test
    fun unconfiguredEmptyCarriesReason() {
        val state = ContentStates.resolve(
            data = null,
            initialLoading = false,
            emptyReason = EmptyReason.Unconfigured,
        )
        assertEquals(ContentState.Empty(EmptyReason.Unconfigured), state)
    }

    @Test
    fun nothingResolvesToLoadingFallbackNeverBlank() {
        // 理论上的非法空窗（无数据/加载/失败/空标记）兜底为加载，绝不留空白。
        assertEquals(
            ContentState.Loading,
            ContentStates.resolve(data = null, initialLoading = false),
        )
    }

    @Test
    fun messagesAreNonBlankForEveryKind() {
        FailureKind.entries.forEach { kind ->
            assertTrue(ContentMessages.of(kind).isNotBlank(), "缺少 $kind 文案")
        }
        EmptyReason.entries.forEach { reason ->
            assertTrue(ContentMessages.emptyTitle(reason).isNotBlank())
            assertTrue(ContentMessages.emptyHint(reason).isNotBlank())
        }
    }
}

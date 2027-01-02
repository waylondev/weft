package dev.waylon.weft.tv.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.waylon.weft.core.model.ContentFailure
import dev.waylon.weft.core.model.ContentMessages
import dev.waylon.weft.core.model.ContentState
import dev.waylon.weft.core.model.FailureKind
import dev.waylon.weft.core.model.StateAction
import dev.waylon.weft.ui.tokens.WeftTheme
import dev.waylon.weft.ui.tv.ErrorPane
import dev.waylon.weft.ui.tv.StateHost
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 锁定 [StateHost] 错误态的「数据驱动」接线：
 *
 * 369 把错误视觉统一到 ErrorPane 后，StateHost 曾漏传 `failure.kind`，导致首页分区 / 搜索 / 库
 * 等所有走 StateHost 的错误页一律退化成通用「加载失败 + WifiOff」。这里直接渲染真实 Composable，
 * 断言分类标题、重试显隐与登录 / 返回动作，防止再被删参回退。
 *
 * 依赖 Robolectric android-all（与 HomeScreenshotTest 同）：默认随截图测试一起排除，
 * 显式运行：`WEFT_SCREENSHOT=1 ./gradlew :app:android-tv:testDebugUnitTest --tests "*StateHostErrorTest"`。
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-xhdpi", application = android.app.Application::class)
class StateHostErrorTest {

    @get:Rule
    val rule = createComposeRule()

    private fun render(
        failure: ContentFailure,
        onRetry: () -> Unit = {},
        onBack: () -> Unit = {},
        onAction: (StateAction) -> Unit = {},
    ) {
        rule.setContent {
            WeftTheme {
                StateHost<Unit>(
                    state = ContentState.Error(failure),
                    onRetry = onRetry,
                    onBack = onBack,
                    onAction = onAction,
                    content = {},
                )
            }
        }
    }

    @Test
    fun notFoundUsesSemanticTitleAndHidesRetry() {
        val failure = ContentFailure(
            kind = FailureKind.NotFound,
            message = ContentMessages.of(FailureKind.NotFound),
            retryable = false,
            actions = listOf(StateAction.back()),
        )
        render(failure)

        rule.onNodeWithText("内容已下架或不存在").assertExists()
        rule.onNodeWithText("重试").assertDoesNotExist()
        rule.onNodeWithText("返回").assertExists()
    }

    @Test
    fun networkUsesRetryableTitleAndRetryCallback() {
        var retries = 0
        // retryable 默认 true、actions 为空：应显示中性网络错误与主「重试」。
        val failure = ContentFailure(
            kind = FailureKind.Network,
            message = ContentMessages.of(FailureKind.Network),
        )
        render(failure, onRetry = { retries++ })

        rule.onNodeWithText("网络连接异常").assertExists()
        rule.onNodeWithText("重试").assertExists().performClick()
        assertEquals(1, retries)
    }

    @Test
    fun authRequiredShowsLoginAndBackActionsAndRoutesThem() {
        var actionKey: String? = null
        var backed = false
        val failure = ContentFailure(
            kind = FailureKind.AuthRequired,
            message = ContentMessages.of(FailureKind.AuthRequired),
            retryable = false,
            actions = listOf(StateAction.login(), StateAction.back()),
        )
        render(
            failure,
            onBack = { backed = true },
            onAction = { actionKey = it.key },
        )

        rule.onNodeWithText("需要登录后查看").assertExists()
        rule.onNodeWithText("重试").assertDoesNotExist()

        rule.onNodeWithText("去登录").assertExists().performClick()
        assertEquals(StateAction.LOGIN, actionKey)

        rule.onNodeWithText("返回").assertExists().performClick()
        assertEquals(true, backed)
    }

    @Test
    fun fullscreenErrorPaneAddsBackWhenActionsEmpty() {
        var backed = false
        // 可重试的网络错误数据动作是空的：ensureBack 仍补一颗「返回」，与「重试」并存。
        rule.setContent {
            WeftTheme {
                ErrorPane(
                    message = ContentMessages.of(FailureKind.Network),
                    kind = FailureKind.Network,
                    onRetry = {},
                    ensureBack = true,
                    fullscreen = true,
                    onAction = { action -> if (action.key == StateAction.BACK) backed = true },
                )
            }
        }
        rule.onNodeWithText("重试").assertExists()
        rule.onNodeWithText("返回").assertExists().performClick()
        assertEquals(true, backed)
    }

    @Test
    fun fullscreenErrorPaneDoesNotDuplicateExistingBack() {
        // 数据已带 BACK（登录态动作为 去登录+返回）时 ensureBack 不重复添加，登录动作保留。
        rule.setContent {
            WeftTheme {
                ErrorPane(
                    message = ContentMessages.of(FailureKind.AuthRequired),
                    kind = FailureKind.AuthRequired,
                    onRetry = null,
                    ensureBack = true,
                    fullscreen = true,
                    actions = listOf(StateAction.login(), StateAction.back()),
                    onAction = {},
                )
            }
        }
        // onNodeWithText 命中多颗「返回」会直接报歧义，等价于断言恰好一颗。
        rule.onNodeWithText("返回").assertExists()
        rule.onNodeWithText("去登录").assertExists()
        rule.onNodeWithText("重试").assertDoesNotExist()
    }
}

package dev.waylon.weft.ui.tv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Update
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import dev.waylon.weft.core.model.ContentFailure
import dev.waylon.weft.core.model.ContentMessages
import dev.waylon.weft.core.model.ContentState
import dev.waylon.weft.core.model.EmptyReason
import dev.waylon.weft.core.model.FailureKind
import dev.waylon.weft.core.model.StateAction

/**
 * 内容区唯一的状态编排组件（全源、全列表共用）。
 *
 * 它只占调用方给的内容区域，**不渲染全屏遮罩、不碰顶栏 / 分区行 / 返回键**：
 * 加载、失败、空态都只是内容区的局部标记，chrome 与已加载内容始终可用（AGENTS.md §3.3-8）。
 *
 * - [ContentState.Loading]：居中加载；
 * - [ContentState.Success] / [ContentState.Refreshing]：渲染 [content]，后者保留旧墙，
 *   调用方可在外部叠加顶部细进度条（换区/刷新不拆墙）；
 * - [ContentState.Empty]：按 [EmptyReason] 给统一标题/说明与可选动作；
 * - [ContentState.Error]：按 [ContentFailure.kind] 给图标/文案，重试与登录/返回/配置等动作
 *   全部来自 [ContentFailure.actions] 数据，组件不认识任何具体视频源。
 *
 * 焦点：有常驻分区行/顶栏的页面（如首页）不要开 [autoFocus]，而是把 [actionFocusRequester]
 * 交给上方方向桥（分区行按 DOWN 时落到错误/空态主按钮）；整页型错误（搜索/库/详情/播放）
 * 设 [autoFocus] = true，进入即把焦点放到主操作，避免遥控器找不到出口。
 */
@Composable
fun <T> StateHost(
    state: ContentState<T>,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    loadingLabel: String? = null,
    actionFocusRequester: FocusRequester? = null,
    autoFocus: Boolean = false,
    /** 错误动作里的「返回」统一接到这里；未提供时返回动作不渲染，避免死按钮。 */
    onBack: (() -> Unit)? = null,
    /** 登录 / 配置等其余动作按 [StateAction.key] 回调，由页面接导航。 */
    onAction: (StateAction) -> Unit = {},
    emptyTitle: String? = null,
    emptyHint: String? = null,
    /** 真空态（NoData）默认不显示重试；调用方在需要给用户兜底出口时显式打开。 */
    emptyRetry: Boolean = false,
    /**
     * 外部「从上方筛选行按 DOWN 进入内容区」的信号：每次自增/变化都让错误或空态主按钮
     * 在挂载就绪后重试落焦（慢源首屏、按钮晚组合也不会丢键）。null 表示没有外部进入请求，
     * 仅在 [autoFocus] 时聚焦。内容态的首卡落焦由列表侧用同一信号 + FocusOnReady 处理。
     */
    entrySignal: Any? = null,
    /** 错误/空态主按钮成功落焦后回调（调用方据此清除进入信号）。 */
    onEntryLanded: (() -> Unit)? = null,
    content: @Composable (T) -> Unit,
) {
    when (state) {
        is ContentState.Loading -> Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            LoadingPane(label = loadingLabel ?: "正在加载…")
        }

        is ContentState.Success -> Box(modifier.fillMaxSize()) {
            content(state.data)
        }

        is ContentState.Refreshing -> Box(modifier.fillMaxSize()) {
            content(state.data)
        }

        is ContentState.Empty -> {
            val showConfigure = state.reason == EmptyReason.Unconfigured
            // 没有任何动作按钮时（普通空分区且未开重试），不挂焦点请求，也不留空的动作间距。
            val hasAction = showConfigure || emptyRetry
            Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (hasAction && (autoFocus || entrySignal != null)) {
                    FocusOnReady(
                        actionFocusRequester,
                        key = entrySignal ?: state,
                        onLanded = if (entrySignal != null) onEntryLanded else null,
                    )
                }
                EmptyPane(
                    title = emptyTitle ?: ContentMessages.emptyTitle(state.reason),
                    hint = emptyHint ?: ContentMessages.emptyHint(state.reason),
                    compact = compact,
                    modifier = Modifier.fillMaxWidth(),
                    action = if (hasAction) {
                        {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (emptyRetry && !showConfigure) {
                                    WeftButton(
                                        text = "重试",
                                        onClick = onRetry,
                                        tone = ButtonTone.Ghost,
                                        focusRequester = actionFocusRequester,
                                    )
                                }
                                if (showConfigure) {
                                    WeftButton(
                                        text = "去配置",
                                        onClick = { onAction(StateAction.configure()) },
                                        tone = ButtonTone.Ghost,
                                        focusRequester = actionFocusRequester,
                                    )
                                }
                            }
                        }
                    } else {
                        null
                    },
                )
            }
        }

        is ContentState.Error -> Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            // 与 ErrorPane 实际渲染的按钮保持一致：可重试，或错误自带登录/返回等动作。
            val hasErrorAction = state.failure.retryable || state.failure.actions.isNotEmpty()
            if (hasErrorAction && (autoFocus || entrySignal != null)) {
                FocusOnReady(
                    actionFocusRequester,
                    key = entrySignal ?: state,
                    onLanded = if (entrySignal != null) onEntryLanded else null,
                )
            }
            ErrorPane(
                message = state.failure.message,
                icon = failureIcon(state.failure.kind),
                onRetry = if (state.failure.retryable) onRetry else null,
                actionFocusRequester = actionFocusRequester,
                compact = compact,
                actions = state.failure.actions,
                onAction = { action ->
                    if (action.key == StateAction.BACK) onBack?.invoke() else onAction(action)
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** 失败种类 → 统一图标；集中一处，保证全站同一类错误视觉一致。 */
internal fun failureIcon(kind: FailureKind): ImageVector = when (kind) {
    FailureKind.Network -> Icons.Rounded.WifiOff
    FailureKind.Timeout -> Icons.Rounded.Schedule
    FailureKind.AuthRequired -> Icons.Rounded.Lock
    FailureKind.RegionBlocked -> Icons.Rounded.Public
    FailureKind.RateLimited -> Icons.Rounded.Speed
    FailureKind.NotFound -> Icons.Rounded.SearchOff
    FailureKind.UpstreamChanged -> Icons.Rounded.Update
    FailureKind.Unsupported -> Icons.Rounded.Block
    FailureKind.Unavailable -> Icons.Rounded.CloudOff
    FailureKind.Unknown -> Icons.Rounded.ErrorOutline
}

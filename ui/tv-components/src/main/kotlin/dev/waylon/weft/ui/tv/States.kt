package dev.waylon.weft.ui.tv

import androidx.compose.foundation.background
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.waylon.weft.core.model.ContentMessages
import dev.waylon.weft.core.model.FailureKind
import dev.waylon.weft.core.model.StateAction
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftType

@Composable
fun LoadingPane(modifier: Modifier = Modifier, label: String = "正在织入内容…") {
    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(color = WeftColors.Accent, strokeWidth = 3.dp)
        Spacer(Modifier.height(18.dp))
        Text(text = label, style = WeftType.Label, color = WeftColors.TextSecondary)
    }
}

/**
 * 列表顶部的细进度条：用于「墙上已有内容」的后台刷新 / 输入防抖等待，
 * 明确反馈正在更新，同时不卸载结果墙、不抢焦点。
 *
 * 与居中 [LoadingPane] 分工：首屏无内容用居中加载；有旧内容时用顶部细条。
 * 调用方应把它放进固定高度的槽位，避免出现 / 消失时内容上下跳动。
 */
@Composable
fun RefreshProgressBar(modifier: Modifier = Modifier) {
    LinearProgressIndicator(
        modifier = modifier
            .fillMaxWidth()
            .height(3.dp),
        color = WeftColors.Accent,
        trackColor = WeftColors.SurfaceHigh,
    )
}

/** 错误态上的一个按钮（内部统一渲染，避免重试 / 返回 / 登录各写一套）。 */
private data class ErrorButtonSpec(
    val text: String,
    val onClick: () -> Unit,
    val icon: ImageVector? = null,
    val primary: Boolean = false,
)

/**
 * 状态语义色调：
 * - [Neutral]：可直接重试的临时问题（网络 / 超时 / 源无响应），用中性灰，不制造「内容坏了」的恐慌；
 * - [Warning]：内容或权限类（下架 / 需登录 / 地区 / 不支持），需要用户换内容、登录或改设置，用克制的琥珀色。
 *
 * 不使用红色：播放失败绝大多数可重试，红色只留给删除等破坏性操作。
 */
enum class StateTone { Neutral, Warning }

private data class FailureVisual(
    val title: String,
    val icon: ImageVector,
    val tone: StateTone,
)

/**
 * 通用失败分类 → 状态视图的短标题 / 图标 / 色调。
 * 只做领域分类到呈现的映射，不判断任何 providerId；新增 [FailureKind] 时，
 * 这里的穷尽 `when` 会在编译期提醒补全，新视频源因此无需改动公共状态组件。
 */
private fun failureVisual(kind: FailureKind): FailureVisual = when (kind) {
    FailureKind.NotFound ->
        FailureVisual("内容已下架或不存在", Icons.Rounded.VisibilityOff, StateTone.Warning)
    FailureKind.AuthRequired ->
        FailureVisual("需要登录后查看", Icons.Rounded.Lock, StateTone.Warning)
    FailureKind.RegionBlocked ->
        FailureVisual("当前地区暂时无法访问", Icons.Rounded.Block, StateTone.Warning)
    FailureKind.Unsupported ->
        FailureVisual("暂不支持播放该内容", Icons.Rounded.Block, StateTone.Warning)
    FailureKind.Network ->
        FailureVisual("网络连接异常", Icons.Rounded.WifiOff, StateTone.Neutral)
    FailureKind.Timeout ->
        FailureVisual("内容源响应超时", Icons.Rounded.WifiOff, StateTone.Neutral)
    FailureKind.Unavailable ->
        FailureVisual("内容源暂时不可用", Icons.Rounded.WifiOff, StateTone.Neutral)
    FailureKind.RateLimited ->
        FailureVisual("操作过于频繁，请稍后再试", Icons.Rounded.ErrorOutline, StateTone.Neutral)
    FailureKind.UpstreamChanged ->
        FailureVisual("内容源接口有变化", Icons.Rounded.ErrorOutline, StateTone.Neutral)
    FailureKind.Unknown ->
        FailureVisual("出了点问题", Icons.Rounded.ErrorOutline, StateTone.Neutral)
}

/** 状态页的圆形语义徽章：弱底 + 细描边，图标按色调着色，3 米外也能一眼区分「空」与「错」。 */
@Composable
private fun StateGlyph(icon: ImageVector, tone: StateTone, size: Dp) {
    val background = when (tone) {
        StateTone.Neutral -> WeftColors.SurfaceHigh
        StateTone.Warning -> WeftColors.Amber.copy(alpha = 0.12f)
    }
    val outline = when (tone) {
        StateTone.Neutral -> WeftColors.Outline
        StateTone.Warning -> WeftColors.Amber.copy(alpha = 0.42f)
    }
    val tint = when (tone) {
        StateTone.Neutral -> WeftColors.TextSecondary
        StateTone.Warning -> WeftColors.Amber
    }
    Box(
        modifier = Modifier
            .size(size)
            .background(background, RoundedCornerShape(50))
            .border(1.dp, outline, RoundedCornerShape(50)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(size * 0.44f),
        )
    }
}

/**
 * 错误态与空态共用的视觉骨架：语义徽章 + 标题 + 说明 + 动作区。
 * 所有视频源、所有页面的整页 / 局部状态都走这一套，避免「这个页面像临时贴的提示」。
 */
@Composable
private fun StateScaffold(
    modifier: Modifier,
    compact: Boolean,
    fullscreen: Boolean,
    icon: ImageVector,
    tone: StateTone,
    title: String,
    description: String,
    actions: @Composable (() -> Unit)? = null,
) {
    val glyphSize = when {
        fullscreen -> 88.dp
        compact -> 56.dp
        else -> 72.dp
    }
    val titleStyle = when {
        fullscreen -> WeftType.Headline.copy(fontSize = 28.sp, lineHeight = 36.sp)
        compact -> WeftType.Title.copy(fontSize = 19.sp, lineHeight = 26.sp)
        else -> WeftType.Title
    }
    val bodyStyle = if (compact) {
        WeftType.Body.copy(fontSize = 16.sp, lineHeight = 24.sp)
    } else {
        WeftType.Body
    }
    Column(
        modifier = modifier
            .then(if (fullscreen) Modifier.fillMaxSize() else Modifier.fillMaxWidth())
            .padding(
                horizontal = if (fullscreen) 56.dp else if (compact) 24.dp else 40.dp,
                vertical = if (fullscreen) 40.dp else if (compact) 14.dp else 28.dp,
            ),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        StateGlyph(icon = icon, tone = tone, size = glyphSize)
        Spacer(Modifier.height(if (fullscreen) 22.dp else if (compact) 12.dp else 18.dp))
        Text(
            text = title,
            style = titleStyle,
            color = WeftColors.TextPrimary,
            textAlign = TextAlign.Center,
            maxLines = 2,
            modifier = Modifier.widthIn(max = if (fullscreen) 640.dp else 560.dp),
        )
        if (description.isNotBlank()) {
            Spacer(Modifier.height(if (compact) 6.dp else 10.dp))
            Text(
                text = description,
                style = bodyStyle,
                color = WeftColors.TextSecondary,
                textAlign = TextAlign.Center,
                maxLines = 4,
                modifier = Modifier.widthIn(max = if (fullscreen) 560.dp else 520.dp),
            )
        }
        if (actions != null) {
            Spacer(Modifier.height(if (fullscreen) 30.dp else if (compact) 16.dp else 24.dp))
            actions()
        }
    }
}

@Composable
fun ErrorPane(
    message: String = "",
    /** 传 null 表示该错误不可重试（如未登录 / 不存在），不渲染重试按钮。 */
    onRetry: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    /** 遥控器方向键从上方进入时，把焦点落到第一个主操作上；不传则由系统默认遍历。 */
    actionFocusRequester: FocusRequester? = null,
    /**
     * 搜索结果区这种「头部已占掉大半屏」的矮容器用紧凑版：
     * 横屏逻辑高度只有 ~390dp，64dp 的上下留白会把文案和重试按钮顶出可视区，
     * 真机上只剩一个图标、文案被压成一条线。
     */
    compact: Boolean = false,
    /** 数据驱动的额外动作（登录 / 配置 / 返回等），点击经 [onAction] 回调；组件不认识具体源。 */
    actions: List<StateAction> = emptyList(),
    onAction: (StateAction) -> Unit = {},
    /** 标题；不传时按 [kind] 推导，再退到通用的「加载失败」。 */
    title: String? = null,
    /** 通用失败分类：驱动统一的短标题 / 图标 / 语义色，不涉及任何视频源分支。 */
    kind: FailureKind? = null,
    /** 显式覆盖语义色调；默认按 [kind] 推导（中性 / 警示）。 */
    tone: StateTone? = null,
    /** 播放页等全屏覆盖态：更大的徽章与标题、内容居中铺满。 */
    fullscreen: Boolean = false,
    /**
     * 全屏覆盖错误页（详情 / 播放）专用：错误层会盖住外层导航，即使数据动作里没有「返回」
     * （如可重试的网络错误 actions 为空），也强制补一个返回出口；已声明 BACK 时不重复添加。
     * 内嵌内容区（首页 / 搜索）本就有外层导航，保持 false。
     */
    ensureBack: Boolean = false,
) {
    val visual = kind?.let { failureVisual(it) }
    val resolvedTitle = title ?: visual?.title ?: "加载失败"
    val resolvedIcon = icon ?: visual?.icon ?: Icons.Rounded.WifiOff
    val resolvedTone = tone ?: visual?.tone ?: StateTone.Neutral
    // 调用方通常已把 ContentMessages 的人话放进 message；只给 kind 时回退到统一文案。
    // 若 message 与该 kind 的标准句完全相同（播放页下架等），说明与标题语义重复，不再占一行；
    // 只有更具体的自定义说明（播放地址全部失败、DRM、登录指引等）才作为副文案展示。
    val standardMessage = kind?.let { ContentMessages.of(it) }
    val description = when {
        message.isNotBlank() && message != standardMessage -> message
        message.isBlank() && standardMessage != null -> standardMessage
        else -> ""
    }

    // 全屏错误页始终保留一个可见「返回」出口（数据已声明 BACK 时不重复）。
    val effectiveActions = if (ensureBack && actions.none { it.key == StateAction.BACK }) {
        actions + StateAction.back()
    } else {
        actions
    }
    // 统一按钮顺序：重试（若有）→ 数据动作。重试由专用 onRetry 承载，
    // 因此 onRetry 存在时去掉 actions 里重复的 RETRY，避免出现两颗重试。
    val buttons = buildList {
        if (onRetry != null) {
            add(ErrorButtonSpec("重试", onRetry, Icons.Rounded.Refresh, primary = true))
        }
        effectiveActions
            .filter { action -> onRetry == null || action.key != StateAction.RETRY }
            .forEach { action ->
                add(
                    ErrorButtonSpec(
                        text = action.label,
                        onClick = { onAction(action) },
                        primary = action.primary,
                    ),
                )
            }
    }
    // 没有任何显式主操作时（如只有一个「返回」），把第一个按钮提为主按钮。
    val hasPrimary = buttons.any { it.primary }

    StateScaffold(
        modifier = modifier,
        compact = compact,
        fullscreen = fullscreen,
        icon = resolvedIcon,
        tone = resolvedTone,
        title = resolvedTitle,
        description = description,
        actions = {
            if (buttons.isNotEmpty()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    buttons.forEachIndexed { index, button ->
                        WeftButton(
                            text = button.text,
                            icon = button.icon,
                            onClick = button.onClick,
                            tone = if (button.primary || (!hasPrimary && index == 0)) {
                                ButtonTone.Primary
                            } else {
                                ButtonTone.Ghost
                            },
                            // 焦点只给第一个按钮（通常是重试；不可重试时是返回 / 登录）。
                            focusRequester = if (index == 0) actionFocusRequester else null,
                            // 无外部焦点桥时，主操作作为错误页入口焦点：遥控器进入即高亮，确认即可重试。
                            entryFocus = index == 0 && actionFocusRequester == null,
                        )
                    }
                }
            }
        },
    )
}

/**
 * 空态。
 *
 * 一屏里什么都没有时，最忌两行字浮在正中间——用户会以为是加载失败。
 * 这里和 [ErrorPane] 共用同一套骨架：圆形语义徽章 + 标题 + 说明 + 可选操作，
 * 视觉上"有东西在那儿"，并且能一眼看出这是"空的"而不是"坏的"。
 */
@Composable
fun EmptyPane(
    title: String,
    hint: String,
    modifier: Modifier = Modifier,
    icon: ImageVector = Icons.Rounded.Inbox,
    action: @Composable (() -> Unit)? = null,
    /** 页面中段的小空态（例如「我的」里单段为空）用紧凑版，别把整页顶开。 */
    compact: Boolean = false,
) {
    StateScaffold(
        modifier = modifier,
        compact = compact,
        fullscreen = false,
        icon = icon,
        tone = StateTone.Neutral,
        title = title,
        description = hint,
        actions = action,
    )
}

/**
 * 段内提示：当一页里有多个分段（收藏/观看记录），某一段为空时用一行淡字带过，
 * 不要给整页塞一个居中的大空态——那会把下一段推到屏幕外，
 * 用户会误以为"下面没有内容了"。
 */
@Composable
fun InlineHint(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector = Icons.Rounded.Inbox,
) {
    Row(
        modifier = modifier.padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = WeftColors.TextDisabled,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(text = text, style = WeftType.Body, color = WeftColors.TextDisabled.copy(alpha = 0.9f))
    }
}

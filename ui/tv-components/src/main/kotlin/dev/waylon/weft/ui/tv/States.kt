package dev.waylon.weft.ui.tv

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.rounded.Inbox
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
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.waylon.weft.core.model.StateAction
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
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
)

@Composable
fun ErrorPane(
    message: String,
    /** 传 null 表示该错误不可重试（如未登录 / 不存在），不渲染重试按钮。 */
    onRetry: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    icon: ImageVector = Icons.Rounded.WifiOff,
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
) {
    // 统一按钮顺序：重试（若有）→ 数据动作。重试由专用 onRetry 承载，
    // 因此 onRetry 存在时去掉 actions 里重复的 RETRY，避免出现两颗重试。
    val buttons = buildList {
        if (onRetry != null) add(ErrorButtonSpec("重试", onRetry, Icons.Rounded.Refresh))
        actions
            .filter { action -> onRetry == null || action.key != StateAction.RETRY }
            .forEach { action ->
                add(ErrorButtonSpec(text = action.label, onClick = { onAction(action) }))
            }
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = if (compact) 12.dp else 32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = WeftColors.TextSecondary,
            modifier = Modifier.size(if (compact) 32.dp else 40.dp),
        )
        Spacer(Modifier.height(if (compact) 10.dp else 16.dp))
        Text(
            text = message,
            style = WeftType.Body,
            color = WeftColors.TextSecondary,
            textAlign = TextAlign.Center,
        )
        if (buttons.isNotEmpty()) {
            Spacer(Modifier.height(if (compact) 12.dp else 20.dp))
            buttons.forEachIndexed { index, button ->
                if (index > 0) Spacer(Modifier.height(10.dp))
                WeftButton(
                    text = button.text,
                    icon = button.icon,
                    onClick = button.onClick,
                    tone = ButtonTone.Ghost,
                    // 焦点只给第一个按钮（通常是重试；不可重试时是返回 / 登录）。
                    focusRequester = if (index == 0) actionFocusRequester else null,
                )
            }
        }
    }
}

/**
 * 空态。
 *
 * 一屏里什么都没有时，最忌两行字浮在正中间——用户会以为是加载失败。
 * 这里给它一个明确的容器：圆形图标位 + 标题 + 说明 + 可选操作，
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
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = if (compact) 26.dp else 52.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(if (compact) 56.dp else 72.dp)
                .clip(RoundedCornerShape(50))
                .background(WeftColors.Surface.copy(alpha = 0.7f))
                .border(1.dp, WeftColors.Outline, RoundedCornerShape(50)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = WeftColors.TextDisabled,
                modifier = Modifier.size(if (compact) 24.dp else 30.dp),
            )
        }
        Spacer(Modifier.height(if (compact) 14.dp else 20.dp))
        Text(text = title, style = if (compact) WeftType.Label else WeftType.Title, color = WeftColors.TextPrimary)
        Spacer(Modifier.height(10.dp))
        Text(
            text = hint,
            style = WeftType.Body,
            color = WeftColors.TextSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 520.dp),
        )
        if (action != null) {
            Spacer(Modifier.height(22.dp))
            action()
        }
    }
}

/** 骨架屏：用呼吸动画代替转圈，避免首屏空白刺眼。 */
@Composable
fun SkeletonRow(modifier: Modifier = Modifier, wide: Boolean = false) {
    val transition = rememberInfiniteTransition(label = "skeleton")
    val alpha by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 0.55f,
        animationSpec = infiniteRepeatable(
            animation = tween(900),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "skeletonAlpha",
    )
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(WeftDimen.CardGap)) {
        repeat(7) {
            Box(
                modifier = Modifier
                    .width(if (wide) WeftDimen.WideCardWidth else WeftDimen.PosterWidth)
                    .height(if (wide) WeftDimen.WideCardHeight else WeftDimen.PosterHeight)
                    .clip(RoundedCornerShape(WeftDimen.RadiusCard))
                    .background(WeftColors.SurfaceHigh)
                    .alpha(alpha),
            )
        }
    }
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

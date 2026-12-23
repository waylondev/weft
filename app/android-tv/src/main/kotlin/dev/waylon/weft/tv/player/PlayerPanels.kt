// media3 的 UnstableApi 在 Kotlin 里要声明 androidx.annotation.OptIn（lint 只认这个）。
@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package dev.waylon.weft.tv.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.ui.AspectRatioFrameLayout
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.FocusableSurface
import dev.waylon.weft.ui.tv.GlassPanel

internal val SPEED_OPTIONS = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)
internal val ASPECT_LABELS = listOf("适应", "拉伸", "裁切")
internal val ASPECT_MODES = listOf(
    AspectRatioFrameLayout.RESIZE_MODE_FIT,
    AspectRatioFrameLayout.RESIZE_MODE_FILL,
    AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
)

internal enum class Panel { Quality, Speed, Subtitle, Aspect, Danmaku, More }

/** 控制条上的一个动作。选中态由应用自己维护的索引驱动，不依赖系统焦点。 */
internal class OsdAction(
    val icon: ImageVector,
    val label: String,
    val primary: Boolean = false,
    // 右侧「设定类」动作（清晰度/倍速/字幕/画面/弹幕/退出）。
    // 和左侧「播放类」分开排在两端：一排七个等距按钮挤成一条，像工具栏而不是播放器。
    val trailing: Boolean = false,
    val onClick: () -> Unit,
)

internal val DANMAKU_FONT_OPTIONS = listOf("小" to 0.8f, "标准" to 1f, "大" to 1.3f)
internal val DANMAKU_OPACITY_OPTIONS = listOf("100%" to 1f, "70%" to 0.7f, "40%" to 0.4f)
internal val DANMAKU_AREA_OPTIONS = listOf("半屏" to 0.35f, "标准" to 0.62f, "全屏" to 1f)

internal class PanelEntry(
    val label: String,
    val selected: Boolean,
    val onPick: () -> Unit,
)

@Composable
internal fun PanelOverlay(
    panel: Panel,
    entries: List<PanelEntry>,
    selectedIndex: Int,
    touch: Boolean = false,
    onDismiss: () -> Unit = {},
) {
    val visibleState = remember { MutableTransitionState(false).apply { targetState = true } }

    AnimatedVisibility(
        visibleState = visibleState,
        enter = slideInHorizontally(initialOffsetX = { it / 2 }) + fadeIn(),
        exit = slideOutHorizontally(targetOffsetX = { it / 2 }) + fadeOut(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.35f))
                // 手指点面板外面应该是"关掉"，而不是像遥控器那样只能按返回键。
                // 这里刻意用 pointerInput 而不是 clickable：clickable 会生成一个可获焦的语义节点，
                // 面板退场动画还没播完时它还在树上，方向键会先被这个遮罩吃掉一两下——
                // 表现就是"按返回关掉面板后，紧接着的方向键没反应"。
                .pointerInput(Unit) {
                    detectTapGestures(onTap = { onDismiss() })
                },
        ) {
            GlassPanel(
                modifier = Modifier
                    // 遥控器从右侧推入，面板贴右更像抽屉；手指操作时居中最省事，
                    // 贴右上角在手机横屏上会顶到标题栏，看起来像浮窗糊在界面上。
                    .align(if (touch) Alignment.Center else Alignment.CenterEnd)
                    .padding(
                        end = if (touch) 0.dp else 48.dp,
                        bottom = if (touch) 0.dp else 132.dp,
                    )
                    .width(if (touch) 440.dp else 380.dp),
                tint = Color(0xE60A0D12),
            ) {
                Column(Modifier.padding(24.dp)) {
                    Text(
                        text = when (panel) {
                            Panel.Quality -> "QUALITY"
                            Panel.Speed -> "SPEED"
                            Panel.Subtitle -> "SUBTITLE"
                            Panel.Aspect -> "ASPECT"
                            Panel.Danmaku -> "DANMAKU"
                            Panel.More -> "MORE"
                        },
                        style = WeftType.Mono.copy(fontSize = 10.sp, letterSpacing = 2.2.sp),
                        color = WeftColors.Accent,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = when (panel) {
                            Panel.Quality -> "清晰度"
                            Panel.Speed -> "播放倍速"
                            Panel.Subtitle -> "字幕"
                            Panel.Aspect -> "画面比例"
                            Panel.Danmaku -> "弹幕样式"
                            Panel.More -> "更多设置"
                        },
                        style = WeftType.Headline.copy(fontSize = 26.sp),
                        color = WeftColors.TextPrimary,
                    )
                    Spacer(Modifier.height(18.dp))

                    entries.forEachIndexed { index, entry ->
                        val picked = index == selectedIndex
                        FocusableSurface(
                            onClick = entry.onPick,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .padding(bottom = 6.dp),
                            shape = RoundedCornerShape(12.dp),
                            focusScale = 1.02f,
                            glow = false,
                            focusBorderColor = Color.White,
                            // 触摸态下"选中"用左侧竖条 + 对勾表达就够了；
                            // 再套一圈白描边会跟遥控器焦点混成一回事（真机截图里那圈白框很扎眼）
                            forceFocused = picked && !touch,
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(
                                        if (picked) Color.White.copy(alpha = 0.06f) else Color.Transparent,
                                    )
                                    .padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(
                                    Modifier
                                        .width(2.dp)
                                        .height(if (picked) 22.dp else 8.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(
                                            if (picked) WeftColors.Accent else Color.White.copy(alpha = 0.12f),
                                        ),
                                )
                                Text(
                                    text = entry.label,
                                    style = WeftType.Label.copy(fontSize = 16.sp),
                                    color = if (entry.selected) WeftColors.Accent else WeftColors.TextPrimary,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (entry.selected) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = WeftColors.Accent,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = if (touch) "点一下选择 · 点空白处关闭" else "确认键选择 · 返回键关闭",
                        style = WeftType.Mono.copy(fontSize = 11.sp),
                        color = WeftColors.TextDisabled,
                    )
                }
            }
        }
    }
}

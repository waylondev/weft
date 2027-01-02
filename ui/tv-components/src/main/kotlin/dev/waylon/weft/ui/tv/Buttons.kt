package dev.waylon.weft.ui.tv

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftMotion
import dev.waylon.weft.ui.tokens.WeftType
import kotlinx.coroutines.delay

enum class ButtonTone { Primary, Ghost }

/**
 * TV 按钮。
 *
 * 焦点语义在这里是刻意做成「填充态」而不是「加个描边」：
 * 电视是 3 米外看的东西，一个永远实心绿的按钮会让用户根本分不清
 * 「是我选中了它」还是「它本来就长这样」。所以常态是半透明描边，
 * 只有焦点落上去才整块点亮——遥控器每按一下，屏幕都必须给出明确的位移感。
 */
@Composable
fun WeftButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    tone: ButtonTone = ButtonTone.Primary,
    focusRequester: FocusRequester? = null,
    /**
     * 「这个动作现在是生效状态」（已点赞 / 已收藏 / 已缓存）。
     *
     * 只换文字是不够的：图标和文字都还是灰白，扫一眼跟没按过一样，
     * 用户会怀疑到底点上了没有。生效态统一用薄荷色描边 + 薄荷色图标文字，
     * 跟首页「已选中」的视觉语言保持一致。
     */
    active: Boolean = false,
    /** 本屏焦点入口：触摸之后第一次按方向键，焦点落到这个按钮上。 */
    entryFocus: Boolean = false,
    /** 入口即本页主操作（不是首页卡片那种"可以继续浏览"的入口）。 */
    entryPrimary: Boolean = false,
) {
    var focusedRaw by remember { mutableStateOf(false) }
    // 反白（白底深字）是电视焦点的"我在这"信号；触摸态下没有任何含义，
    // 手机上一进评论页「返回」就变成一团白药丸、文字几乎看不见，就是它干的。
    val focused = focusedRaw && LocalInputMode.current == InputMode.Key
    val shape = RoundedCornerShape(50)

    val fill by animateColorAsState(
        targetValue = when (tone) {
            ButtonTone.Primary ->
                if (focused) WeftColors.Accent else WeftColors.Accent.copy(alpha = 0.14f)
            // Ghost 聚焦态不整块翻白：大屏上白药丸太刺眼，而且浅字压在白底上会糊成一片。
            // 改成「深底提亮 + 白色描边」，焦点感交给描边和 FocusableSurface 的抬升。
            // 生效态底色带一点薄荷，按钮整体「亮着」，而不是只靠描边区分
            ButtonTone.Ghost -> when {
                focused -> Color.White.copy(alpha = 0.18f)
                active -> WeftColors.Accent.copy(alpha = 0.16f)
                else -> Color.White.copy(alpha = 0.07f)
            }
        },
        animationSpec = WeftMotion.enter(),
        label = "btnFill",
    )
    val outline by animateColorAsState(
        targetValue = when (tone) {
            ButtonTone.Primary ->
                if (focused) Color.Transparent else WeftColors.Accent.copy(alpha = 0.42f)
            // 生效态换成薄荷描边，和灰色的「未生效」一眼能分开
            ButtonTone.Ghost -> when {
                focused -> Color.White.copy(alpha = 0.88f)
                active -> WeftColors.Accent.copy(alpha = 0.72f)
                else -> Color.White.copy(alpha = 0.18f)
            }
        },
        animationSpec = WeftMotion.enter(),
        label = "btnOutline",
    )
    val contentColor by animateColorAsState(
        targetValue = when {
            // 只有 Primary 聚焦时底色变成亮渐变，字才需要翻深；Ghost 始终浅字压深底
            focused && tone == ButtonTone.Primary -> WeftColors.Void
            tone == ButtonTone.Primary -> WeftColors.Accent
            active -> WeftColors.Accent
            else -> WeftColors.TextPrimary
        },
        animationSpec = WeftMotion.enter(),
        label = "btnContent",
    )

    FocusableSurface(
        onClick = onClick,
        modifier = modifier.height(52.dp),
        shape = shape,
        focusScale = 1.05f,
        glow = false,
        focusRequester = focusRequester,
        entryFocus = entryFocus,
        entryPrimary = entryPrimary,
        focusBorderColor = if (tone == ButtonTone.Primary) Color.White else WeftColors.Accent,
        onFocused = { focusedRaw = it },
    ) {
        Row(
            modifier = Modifier
                .background(buttonFill(tone, focused, fill), shape)
                .border(1.dp, outline, shape)
                .padding(horizontal = 26.dp)
                .height(52.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            icon?.let {
                Icon(
                    imageVector = it,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(20.dp),
                )
            }
            // TV 按钮永远单行：一旦换行（如「返回」拆成两行）整行高度会塌，很难看
            Text(
                text = text,
                style = WeftType.Label.copy(fontSize = 16.sp),
                color = contentColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * 主按钮的填充。焦点态用薄荷→青的斜向渐变而不是一块平涂色：
 * 大屏上平涂色块会显得像占位符，渐变加上下面 [FocusableSurface] 的抬升阴影，
 * 才有「按下就能走」的实体感。Ghost 按钮保持单色，避免两个渐变互相抢。
 */
private fun buttonFill(tone: ButtonTone, focused: Boolean, solid: Color): Brush =
    if (tone == ButtonTone.Primary) {
        Brush.linearGradient(
            colors = if (focused) {
                listOf(WeftColors.Accent, WeftColors.Cyan)
            } else {
                listOf(WeftColors.Accent.copy(alpha = 0.16f), WeftColors.Accent.copy(alpha = 0.10f))
            },
        )
    } else {
        SolidColor(solid)
    }

/**
 * 元信息小胶囊（来源 / UP 主 / 分区等）。
 *
 * [onClick] 为 null 时是纯展示，外观与历史完全一致；非 null 时变成可聚焦的轻量入口
 * （如详情页 UP 名 → 作者合集），静止仍是同一圈细边，遥控聚焦时边框切强调色，
 * 不做放大 / 抬升 / 光晕，避免在一排 meta 标签里显得像主按钮。
 */
@Composable
fun MetaChip(
    text: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    focusRequester: FocusRequester? = null,
) {
    val shape = RoundedCornerShape(6.dp)
    val content: @Composable (borderColor: Color) -> Unit = { borderColor ->
        Row(
            modifier = Modifier
                .border(1.dp, borderColor, shape)
                .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Text(text = text, style = WeftType.Mono, color = WeftColors.TextSecondary)
        }
    }
    if (onClick == null) {
        content(WeftColors.Outline)
    } else {
        var focused by remember { mutableStateOf(false) }
        FocusableSurface(
            onClick = onClick,
            modifier = modifier,
            shape = shape,
            focusScale = 1.04f,
            focusElevation = 0f,
            liftDp = 0.dp,
            glow = false,
            chrome = false,
            focusRequester = focusRequester,
            onFocused = { focused = it },
        ) {
            content(if (focused) WeftColors.Accent else WeftColors.Outline)
        }
    }
}

/**
 * 关键词胶囊：搜索页的热搜词、最近搜索都用它。
 *
 * 独立于 [WeftButton] 的原因：胶囊是「一堆同级候选」，需要更小的体积、
 * 更轻的底色，而且必须允许横向滚动时保持视觉连续；WeftButton 是「唯一的下一步」，
 * 语义完全不同，混用一个组件迟早要加一堆 condition。
 */
@Composable
fun KeywordChip(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    /** 自定义前置内容（如站点徽标）；非空时替代 [icon]。 */
    leading: (@Composable () -> Unit)? = null,
    focusRequester: FocusRequester? = null,
    /** 选中态由应用自己的筛选状态驱动，不依赖系统焦点（遥控器上焦点只有一个）。 */
    forceFocused: Boolean = false,
    /** 本屏入口：进页面 / 触摸后第一次按键时，焦点落到这一枚上。 */
    entryFocus: Boolean = false,
    /**
     * 文本最多几行。默认 1 行（横排 chip 行里就该一刀切），给 2 时胶囊长高、允许折行：
     * 分区网格里有些源的名字长到六列放不下一行（"新鲜事&正能量"），那里宁可折行也不许省略，
     * 因为面板是"全部分区"的最后一站，在这儿收掉字就等于那个分区没了。
     */
    maxLines: Int = 1,
    /** 密集网格（分区面板）：横向内边距收一档，窄列里也尽量一行放下五个字。 */
    dense: Boolean = false,
    /** 管理模式下的删除候选：红色描边 / 图标，与卡片的危险「删除」角标同一语言。 */
    danger: Boolean = false,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(24.dp)
    val chipHeight = if (maxLines > 1) 56.dp else 48.dp
    val active = focused || forceFocused
    val fill by animateColorAsState(
        targetValue = when {
            danger && active -> WeftColors.Danger.copy(alpha = 0.22f)
            active -> WeftColors.AccentDeep
            else -> WeftColors.SurfaceHigh
        },
        animationSpec = WeftMotion.enter(),
        label = "chipFill",
    )
    val outline by animateColorAsState(
        targetValue = when {
            danger -> WeftColors.Danger.copy(alpha = if (active) 1f else 0.45f)
            active -> WeftColors.Accent
            else -> WeftColors.OutlineSoft.copy(alpha = 0.22f)
        },
        animationSpec = WeftMotion.enter(),
        label = "chipOutline",
    )
    FocusableSurface(
        onClick = onClick,
        modifier = modifier.height(chipHeight),
        shape = shape,
        focusScale = 1.06f,
        glow = false,
        focusRequester = focusRequester,
        focusBorderColor = if (danger) WeftColors.Danger else WeftColors.Accent,
        forceFocused = forceFocused,
        entryFocus = entryFocus,
        onFocused = { focused = it },
    ) {
        Row(
            modifier = Modifier
                .background(fill, shape)
                .border(
                    width = if (forceFocused) 1.dp else (if (focused) 2.dp else 1.dp),
                    color = outline,
                    shape = shape,
                )
                .padding(horizontal = if (dense) 14.dp else 22.dp)
                .height(chipHeight),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (leading != null) {
                leading()
            } else {
                val chipIcon = if (danger) Icons.Rounded.Delete else icon
                chipIcon?.let {
                    Icon(
                        imageVector = it,
                        contentDescription = null,
                        tint = when {
                            danger -> WeftColors.Danger
                            active -> WeftColors.Accent
                            else -> WeftColors.TextSecondary
                        },
                        modifier = Modifier.size(17.dp),
                    )
                }
            }
            Text(
                text = text,
                style = WeftType.Label.copy(fontSize = 16.sp),
                color = WeftColors.TextPrimary,
                maxLines = maxLines,
                softWrap = maxLines > 1,
                // 单行处万一更长，宁可收成省略号也不要被硬切掉半个字；多行时同理兜底。
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private const val ARM_AUTO_RESET_MS = 3_000L

/**
 * 破坏性操作的两步确认：第一次按只进入「再按一次确认」状态，3 秒内再按才执行。
 *
 * 电视上没有鼠标右键 / 弹窗焦点陷阱，原生 AlertDialog 还要额外处理遥控器焦点链；
 * 同一个按钮原地变文案，焦点不移动，确认成本最低，也不会误清。
 */
@Composable
fun ArmableButton(
    text: String,
    armedText: String,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var armed by remember { mutableStateOf(false) }
    LaunchedEffect(armed) {
        if (armed) {
            delay(ARM_AUTO_RESET_MS)
            armed = false
        }
    }
    WeftButton(
        text = if (armed) armedText else text,
        icon = Icons.Rounded.Delete,
        tone = if (armed) ButtonTone.Primary else ButtonTone.Ghost,
        modifier = modifier,
        onClick = {
            if (armed) {
                armed = false
                onConfirm()
            } else {
                armed = true
            }
        },
    )
}

/**
 * 区块标题行右侧统一的「清空（两步确认）+ 管理 / 完成」操作组。
 * 收藏 / 缓存 / 观看记录 / 最近搜索等所有可管理列表共用，保证交互与间距一致。
 */
@Composable
fun SectionManageActions(
    clearText: String,
    armedText: String,
    onClear: () -> Unit,
    managing: Boolean,
    onToggleManage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ArmableButton(text = clearText, armedText = armedText, onConfirm = onClear)
        WeftButton(
            text = if (managing) "完成" else "管理",
            icon = if (managing) Icons.Rounded.Check else Icons.Rounded.Edit,
            tone = if (managing) ButtonTone.Primary else ButtonTone.Ghost,
            onClick = onToggleManage,
        )
    }
}

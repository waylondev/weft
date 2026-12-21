package dev.waylon.weft.ui.tv

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftMotion

/**
 * TV 焦点容器：统一「弹性放大 + 极光描边 + 底部光晕」三件事。
 * 所有可点元素都走这里，避免每个页面焦点表现不一致。
 */
@Composable
fun FocusableSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(WeftDimen.RadiusCard),
    focusScale: Float = WeftDimen.FocusScale,
    focusElevation: Float = 14f,
    liftDp: Dp = 4.dp,
    glow: Boolean = true,
    onFocused: (Boolean) -> Unit = {},
    focusRequester: FocusRequester? = null,
    /** 稳定标识（一般是卡片 id）：用于从详情页返回时把焦点放回这张卡。 */
    focusKey: String? = null,
    /**
     * 本屏的「入口卡」：手指滚动之后第一次按遥控器方向键时，焦点落到它身上。
     *
     * 触摸不会移动 Compose 的焦点，所以手指滚完一屏再按方向键，原来只会看到列表在滚、
     * 一个描边都不出现——用户会以为遥控器失灵。这一项就是给那次按键准备的落点。
     */
    entryFocus: Boolean = false,
    focusBorderColor: Color = WeftColors.Accent,
    forceFocused: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    var focusedState by remember { mutableStateOf(false) }
    val restoreRequester = remember { FocusRequester() }
    val effectiveRequester = focusRequester ?: restoreRequester
    LaunchedEffect(focusKey, FocusMemory.signal) {
        if (focusKey != null && FocusMemory.claim(focusKey)) {
            runCatching { effectiveRequester.requestFocus() }
        }
    }
    val keyInput = LocalInputMode.current == InputMode.Key
    // 落点不看输入模式：换页本身就要给焦点一个去处。
    // 之前这里要求 keyInput，而"点导航栏换页"之后输入模式还是 Touch，于是落点永远不发，
    // 页面进来是空的——遥控器上第一下确认键谁也不属于，方向键还会把整页滚走。
    LaunchedEffect(entryFocus, FocusMemory.entrySignal) {
        if (entryFocus && FocusMemory.claimEntry()) {
            val ok = runCatching { effectiveRequester.requestFocus() }.isSuccess
            FocusMemory.debugSink?.invoke("entry focus key=$focusKey ok=$ok")
        }
    }
    // forceFocused：电视端由应用自己的「选中索引」驱动高亮，不依赖系统焦点
    // 触摸态下系统焦点仍会停在最后一个点过的控件上，但那块描边+外扩光晕对拇指没有意义，
    // 反而像"这个按钮当前被选中了"。所以焦点视觉只在 keyInput 时生效。
    val focused = forceFocused || (focusedState && keyInput)
    val scale by animateFloatAsState(
        targetValue = if (focused) focusScale else 1f,
        animationSpec = WeftMotion.focus(),
        label = "focusScale",
    )
    val ringAlpha by animateFloatAsState(
        targetValue = if (focused) 1f else 0f,
        animationSpec = WeftMotion.focus(),
        label = "focusRing",
    )
    val restBorder by animateColorAsState(
        targetValue = if (focused) Color.Transparent else WeftColors.OutlineSoft.copy(alpha = 0.10f),
        animationSpec = WeftMotion.enter(),
        label = "restBorder",
    )

    // 抬升：焦点态整体上移几 dp，配合下方阴影，画面才有「浮起来」的物理感。
    // 纯放大的话，卡片只是在原地变大，看起来像缩放 bug 而不是被选中。
    val lift by animateFloatAsState(
        targetValue = if (focused) -liftDp.value else 0f,
        animationSpec = WeftMotion.focus(),
        label = "focusLift",
    )
    val elevation by animateFloatAsState(
        targetValue = if (focused) focusElevation else 0f,
        animationSpec = WeftMotion.focus(),
        label = "focusElevation",
    )

    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationY = lift * density
            }
            // 阴影画在裁剪之前：焦点时卡片真的投在背景上，而不是靠一圈描边硬撑。
            .shadow(elevation = elevation.dp, shape = shape, clip = false)
            .drawBehind {
                if (glow && ringAlpha > 0.01f) {
                    // 焦点外扩光晕：贴着卡片下沿散开，像被投影灯打亮
                    val centerPoint = Offset(size.width / 2f, size.height * 0.98f)
                    val radius = size.width * 0.92f
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                focusBorderColor.copy(alpha = 0.22f * ringAlpha),
                                Color.Transparent,
                            ),
                            center = centerPoint,
                            radius = radius,
                        ),
                        radius = radius,
                        center = centerPoint,
                    )
                }
            }
            .clip(shape)
            .background(WeftColors.Surface, shape)
            .then(
                if (focused) {
                    Modifier.border(
                        BorderStroke(
                            width = WeftDimen.FocusBorder,
                            brush = Brush.linearGradient(
                                colors = listOf(
                                    focusBorderColor,
                                    focusBorderColor.copy(alpha = 0.55f),
                                    WeftColors.Cyan.copy(alpha = 0.75f),
                                ),
                            ),
                        ),
                        shape = shape,
                    )
                } else {
                    Modifier.border(BorderStroke(1.dp, restBorder), shape)
                },
            )
            .then(
                if (focusRequester != null || focusKey != null || entryFocus) {
                    Modifier.focusRequester(effectiveRequester)
                } else {
                    Modifier
                },
            )
            .onFocusChanged {
                if (focusedState != it.isFocused) FocusMemory.onFocusChanged(it.isFocused)
                FocusMemory.debugSink?.invoke("focus $focusKey=$focusKey on=${it.isFocused}")
                if (it.isFocused && focusKey != null) FocusMemory.note(focusKey)
                if (focusedState != it.isFocused) {
                    focusedState = it.isFocused
                    onFocused(it.isFocused)
                }
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {
                    FocusMemory.debugSink?.invoke("click key=$focusKey")
                    onClick()
                },
            ),
        content = content,
    )
}

/**
 * 焦点记忆：从详情页/播放页返回时，把焦点放回刚才那张卡。
 *
 * 返回后焦点丢失是电视端最伤的一种"半失灵"——遥控器按右键跳到别的行、
 * 或者直接卡在导航栏上，用户会以为应用卡住了。这里只记一个 key（卡片 id），
 * 返回时发一次信号，命中 key 的那张卡自己把焦点要回去。
 */
object FocusMemory {
    private var lastKey: String? = null
    private var claimedFor = -1
    var signal by mutableIntStateOf(0)
        private set

    /** 当前真正持有焦点的控件数（仅诊断用，不再作为「要不要补焦点」的判断依据）。 */
    private var focusedCount = 0

    /** 触摸 → 按方向键的那一下：给「入口卡」发一次落点信号。 */
    var entrySignal by mutableIntStateOf(0)
        private set
    private var entryClaimedFor = 0

    /** 诊断钩子：宿主接上以后，入口焦点的每次尝试都会留一行记录（遥控器问题只能这样查）。 */
    var debugSink: ((String) -> Unit)? = null

    fun note(key: String) {
        lastKey = key
    }

    internal fun onFocusChanged(focused: Boolean) {
        focusedCount = (focusedCount + if (focused) 1 else -1).coerceAtLeast(0)
    }

    /** 返回动作发生时调用：下一次组合里命中 key 的控件会要回焦点。 */
    fun requestRestore() {
        signal += 1
    }

    /** 同一轮信号只放一张卡认领，避免多行同名 id（同一视频出现在两行）互相抢焦点。 */
    fun claim(key: String): Boolean {
        if (lastKey != key || claimedFor == signal) return false
        claimedFor = signal
        return true
    }

    /**
     * 遥控器方向键按下时调用：给「入口卡」发一次落点信号。
     *
     * 调用方（MainActivity）只在**上一次交互是触摸**时才调它。
     * 以前这里靠 `focusedCount == 0` 判断，而导航栏那五项不是 FocusableSurface、
     * 从不给这个计数加一——于是在导航栏上按 ↓ 时计数仍是 0，每次都触发「补焦点」，
     * 焦点被内容区抢走，搜索/我的/设置三格永远按不到。这个判断已经上移到宿主。
     */
    /** 当前是否有任何 FocusableSurface 真的持有焦点（导航栏不算）。 */
    fun hasFocus(): Boolean = focusedCount > 0

    fun requestEntry() {
        debugSink?.invoke("entry request focused=$focusedCount")
        entrySignal += 1
    }

    /** 入口卡认领：一轮信号只放一张卡。 */
    fun claimEntry(): Boolean {
        if (entryClaimedFor == entrySignal) return false
        entryClaimedFor = entrySignal
        return true
    }
}

/**
 * 让页面自己把焦点放到「本页主操作」上。
 *
 * 为什么不能只请求一次：换页动画结束、数据到达都会让入场时拿到的焦点被清掉，
 * 而用户按确认键的那一刻焦点必须是"还在"，不是"曾经在"。这里在一段时间内反复检查，
 * 只要发现没有任何控件持有焦点就再要一次；拿到之后仍然继续盯一小会儿，抵消动画收尾的清空。
 */
@Composable
fun EntryFocusEffect(requester: FocusRequester, firstDelayMs: Long = 200) {
    LaunchedEffect(requester) {
        kotlinx.coroutines.delay(firstDelayMs)
        repeat(10) { attempt ->
            if (!FocusMemory.hasFocus()) runCatching { requester.requestFocus() }
            kotlinx.coroutines.delay(if (attempt < 6) 160L else 400L)
        }
    }
}

/** 玻璃面板：半透明底 + 顶部高光边，电视上的「磨砂卡片」靠这两层就够。 */
@Composable
fun GlassPanel(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(WeftDimen.RadiusPanel),
    tint: Color = Color(0xCC0B0E13),
    borderColor: Color = Color.White.copy(alpha = 0.12f),
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .clip(shape)
            .background(tint)
            .border(WeftDimen.GlassBorder, borderColor, shape),
        content = content,
    )
}

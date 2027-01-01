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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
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
    /**
     * 节点被移出组合时回调一次。
     *
     * 列表回收一张被聚焦的卡时，Compose **不会**补发 onFocusChanged(false)：
     * 上层若只靠 onFocused 记账，会一直以为"光标还在这张已经不存在的卡上"，
     * 于是下一次方向键算出的落点是个空节点——真机上就是"画面没有高亮、上下键全无反应"。
     */
    onReleased: () -> Unit = {},
    focusRequester: FocusRequester? = null,
    /** 第二入口：同一节点可能被两处逻辑（回到原位、逐格横滚）分别指向。 */
    altRequester: FocusRequester? = null,
    /** 稳定标识（一般是卡片 id）：用于从详情页返回时把焦点放回这张卡。 */
    focusKey: String? = null,
    /**
     * 本屏的「入口卡」：手指滚动之后第一次按遥控器方向键时，焦点落到它身上。
     *
     * 触摸不会移动 Compose 的焦点，所以手指滚完一屏再按方向键，原来只会看到列表在滚、
     * 一个描边都不出现——用户会以为遥控器失灵。这一项就是给那次按键准备的落点。
     */
    entryFocus: Boolean = false,
    /**
     * 入口是「本页唯一的主操作」（按钮式页面：我的、我的库、设置、搜索框）。
     *
     * 首页那种「入口=第一张卡」不是主操作：用户进首页想按方向键浏览，方向键不能被吞。
     * 主操作页里焦点还空着时，方向键按下只会落进左边的菜单（几何推导，还会随机跳到「设置」），
     * 用户看到的就是"明明高亮在这儿，一按就跳走"。所以这类页面在拿住焦点前先把方向键吃掉。
     */
    entryPrimary: Boolean = false,
    /**
     * 静止态那圈极淡描边的不透明度。
     *
     * 卡片需要它（否则一堆同色卡片没有边界）；但"文字页签 / 纯文字胶囊"不需要——
     * 一圈 10% 白边会把纯文字又包成一个小方块，用户看到的就是"还是那堆白描边按钮"。给 0 就是彻底去掉。
     */
    restBorderAlpha: Float = 0.10f,
    /**
     * 是否画"容器"（Surface 底、静止描边、焦点描边环）。
     *
     * 卡片、按钮需要它；纯文字页签 / 只放图标的小圆点不需要——一层 Surface 底加一圈 1dp 边，
     * 就把文字又包成了一个小方块，用户看到的还是"一堆描边按钮"。给 false 之后只留内容，
     * 高亮/底色由调用方自己画（它们本来就知道自己要什么样）。
     */
    chrome: Boolean = true,
    focusBorderColor: Color = WeftColors.Accent,
    forceFocused: Boolean = false,
    /**
     * 这一层现在是不是"持有光标"的那一层。
     *
     * 首页有三层（顶栏 / 分区行 / 内容墙）轮着接遥控器。系统焦点不会跟着游标走，
     * 它可能还停在下面那一层的某张卡上；不关掉这一项，就会出现"上面一个框、下面一个框"
     * 同时亮——用户根本不知道按确定会触发哪一个。
     */
    active: Boolean = true,
    /**
     * 这个控件在所在列表里的位置（可选）。
     *
     * 返回还焦点时用得上：内容墙会"看过即隐藏"，用户刚看完的那张卡可能已经不在列表里，
     * 这时按 key 永远找不回来——按位置落回去，才是"退出来还在原地"的观感。
     */
    focusIndex: Int? = null,
    /**
     * 这张卡所属的浏览上下文（如直播播单的分组 key）。仅用于返回时的「位置兜底」校验：
     * 跨上下文的同序号卡片不视为同一落点；稳定 [focusKey] 命中不受此限制。null 表示不限制。
     */
    restoreScope: String? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    var focusedState by remember { mutableStateOf(false) }
    val restoreRequester = remember { FocusRequester() }
    val effectiveRequester = focusRequester ?: restoreRequester
    // 本节点在「谁持有焦点」里的身份。
    // 节点被移出组合时（换页、列表回收）Compose 不会补发 onFocusChanged(false)，
    // 靠计数器记账就会漏减、永远大于 0 —— 补落点逻辑从此全部失效。
    val focusNodeId = remember { Any() }
    val onReleasedLatest = rememberUpdatedState(onReleased)
    DisposableEffect(focusNodeId) {
        onDispose {
            FocusMemory.release(focusNodeId)
            onReleasedLatest.value()
        }
    }
    // 登记「当前已组合的恢复目标」：分区行 DOWN 消费按键前，用它判断记忆中的卡是否还在墙上。
    // 与节点同生命周期，LazyGrid 回收 / 页面 pop 都会注销，避免对着已不存在的卡做异步恢复。
    DisposableEffect(focusKey, focusIndex) {
        val hasTarget = focusKey != null || focusIndex != null
        if (hasTarget) FocusMemory.mountTarget(focusKey, focusIndex)
        onDispose { if (hasTarget) FocusMemory.unmountTarget(focusKey, focusIndex) }
    }
    // 入口动作登记。
    // 真机上 FocusRequester.requestFocus() 对"刚进页面的节点"会正常返回、却不真的给焦点
    // （16 次重试、间隔 90ms，onFocusChanged 一次都没触发），于是页面进来永远没有高亮、
    // 确认键谁也不属于。所以入口不再依赖系统焦点：由根节点在"页面里一个焦点都没有"时
    // 直接调用这里登记的动作用，视觉上的高亮也由同一个判断驱动（见 focused）。
    val entryToken = remember { Any() }
    val onClickLatest = rememberUpdatedState(onClick)
    DisposableEffect(entryFocus) {
        if (entryFocus) FocusMemory.pushEntry(entryToken, entryPrimary) { onClickLatest.value() }
        onDispose { FocusMemory.popEntry(entryToken) }
    }
    LaunchedEffect(focusKey, focusIndex, restoreScope, FocusMemory.signal) {
        val landed = if (FocusMemory.restorePending) {
            FocusMemory.claimRestore(focusKey, focusIndex, restoreScope)
        } else {
            focusKey != null && FocusMemory.claim(focusKey)
        }
        if (landed) runCatching { effectiveRequester.requestFocus() }
    }
    val keyInput = LocalInputMode.current == InputMode.Key
    // 页面里没有任何控件持有焦点时，入口卡自己亮起来：用户看到的仍是"进页面先有一块高亮"，
    // 而且这时按确认键，根节点调用的就是同一个动作。
    val entryHighlight = entryFocus && keyInput && FocusMemory.navCount == 0 &&
        FocusMemory.contentCount == 0 && FocusMemory.topEntry === entryToken
    // 落点不看输入模式：换页本身就要给焦点一个去处。
    // 之前这里要求 keyInput，而"点导航栏换页"之后输入模式还是 Touch，于是落点永远不发，
    // 页面进来是空的——遥控器上第一下确认键谁也不属于，方向键还会把整页滚走。
    // contentCount 也是 key：旧页内容节点释放（计数变化）时重跑，让"进详情瞬间旧卡片仍持焦
    // 而被拒绝"的入口在旧节点释放后补认领（见 claimEntry）；同一轮成功认领后 claimedFor 去重，
    // 后续计数变化不会重复抢焦。
    LaunchedEffect(entryFocus, FocusMemory.entrySignal, FocusMemory.contentCount) {
        if (entryFocus && FocusMemory.claimEntry()) {
            // 一次请求不够：节点可能还没被摆放（刚进页面时 Compose 还没跑完 measure），
            // requestFocus 会「成功返回但不真的给焦点」——真机上表现就是高亮不出现、
            // 确认键谁也不属于。这里以「本节点自己报告 isFocused」为唯一成功判据，
            // 节奏与放弃条件交给 FocusRecovery（原来是 5 次、固定 90ms 的裸循环）。
            FocusRecovery.PageEntry.recover(
                pause = { kotlinx.coroutines.delay(it) },
                demand = {
                    withFrameNanos { }
                    val err = runCatching { effectiveRequester.requestFocus() }.exceptionOrNull()
                    FocusMemory.debugSink?.invoke(
                        "entry focus key=$focusKey ok=${err == null} err=${err?.javaClass?.simpleName}",
                    )
                },
                hasContentFocus = { focusedState },
            )
        }
    }
    // forceFocused：电视端由应用自己的「选中索引」驱动高亮，不依赖系统焦点
    // 触摸态下系统焦点仍会停在最后一个点过的控件上，但那块描边+外扩光晕对拇指没有意义，
    // 反而像"这个按钮当前被选中了"。所以焦点视觉只在 keyInput 时生效。
    val focused = active && (forceFocused || (focusedState && keyInput) || entryHighlight)
    // 视觉与"能不能按"必须同一个来源：入口高亮也算"被选中"，按钮的底色/反白跟着它走。
    LaunchedEffect(focused) { onFocused(focused) }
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
        targetValue = if (focused) Color.Transparent else WeftColors.OutlineSoft.copy(alpha = restBorderAlpha),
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
            .then(if (chrome) Modifier.background(WeftColors.Surface, shape) else Modifier)
            .then(
                when {
                    !chrome -> Modifier
                    focused -> Modifier.border(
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
                    else -> Modifier.border(BorderStroke(1.dp, restBorder), shape)
                },
            )
            .then(
                when {
                    // 两个入口都挂上：任何一方 requestFocus 都能落到这一枚上。
                    altRequester != null -> Modifier
                        .focusRequester(effectiveRequester)
                        .focusRequester(altRequester)
                    focusRequester != null || focusKey != null || entryFocus ->
                        Modifier.focusRequester(effectiveRequester)
                    else -> Modifier
                },
            )
            .onFocusChanged {
                if (focusedState != it.isFocused) {
                    FocusMemory.onContentFocus(focusNodeId, it.isFocused)
                }
                FocusMemory.debugSink?.invoke(
                    "focus key=$focusKey node=${System.identityHashCode(focusNodeId)} on=${it.isFocused}",
                )
                if (it.isFocused && focusKey != null) {
                    FocusMemory.note(focusKey, focusIndex, restoreScope)
                }
                if (focusedState != it.isFocused) {
                    focusedState = it.isFocused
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
    private var lastIndex: Int? = null
    /**
     * 离开时焦点卡所在的浏览上下文（如直播播单的分组 key）。
     * 位置兜底只在同一上下文内生效：不同分组里的同序号卡是另一个频道，不能按位置误恢复。
     * null 表示上下文未知（首页 / 搜索等不传），此时退化为不做上下文限制。
     */
    private var lastScope: String? = null
    private var claimedFor = -1
    var signal by mutableIntStateOf(0)
        private set

    /**
     * 当前真正持有焦点的控件身份集合。
     * 分成两份：内容区（卡片/按钮）与导航栏。换页后要判断的是「新页面里有没有落点」，
     * 而导航栏是常驻的、清掉焦点后还会被 Compose 回填——把它算进"有人持有焦点"会让补落点永不触发。
     */
    private val contentNodes = java.util.Collections.newSetFromMap(
        java.util.concurrent.ConcurrentHashMap<Any, Boolean>(),
    )
    private val navNodes = java.util.Collections.newSetFromMap(
        java.util.concurrent.ConcurrentHashMap<Any, Boolean>(),
    )

    /** 触摸 → 按方向键的那一下：给「入口卡」发一次落点信号。 */
    var entrySignal by mutableIntStateOf(0)
        private set
    private var entryClaimedFor = 0
    /** 这一轮落点是不是换页强制的：强制时不看当前有没有焦点，直接接过焦点。 */
    private var entryForce = false

    /** 诊断钩子：宿主接上以后，入口焦点的每次尝试都会留一行记录（遥控器问题只能这样查）。 */
    var debugSink: ((String) -> Unit)? = null

    fun note(key: String, index: Int? = null, scope: String? = null) {
        // 焦点一旦自己落回"离开时那张卡"（或同一上下文里它的原位置），这次返回还焦点就算完成，
        // 重试循环据此收手。跨上下文的同序号位置不算命中（见 claimsRestore）。
        val indexMatches = index != null && index == lastIndex && scopeMatches(scope)
        val landed = restorePending && (key == lastKey || indexMatches)
        // 返回还焦点进行中，列表重建 / 旧节点释放时 Compose 可能先把焦点默认落到首格等非目标卡。
        // 这次获焦既不是原卡、也不是同上下文原位置，就绝不能覆盖"离开时的 spot"：否则随后的
        // claimRestore 会拿这个默认落点当恢复目标（同序号还可能是另一张卡），真正的原卡再也
        // 接不回焦点，表现为"播放返回后焦点跑到第一格"。只有目标自己获焦才更新并落地。
        if (restorePending && !landed) return
        lastKey = key
        lastIndex = index
        lastScope = scope
        if (landed) restorePending = false
    }

    /** 位置兜底的上下文一致性：任一侧未知（null）时不限制，保持首页 / 搜索等旧行为。 */
    private fun scopeMatches(scope: String?): Boolean =
        lastScope == null || scope == null || scope == lastScope

    /** 离开时焦点所在卡片的身份：key 认卡，index 认位置（卡被过滤掉时用），scope 限定位置上下文。 */
    class Spot(val key: String?, val index: Int?, val scope: String? = null)

    val spot: Spot?
        get() = lastKey?.let { Spot(it, lastIndex, lastScope) }

    /**
     * 这次返回还有没有"等焦点回到原卡片"没完成。
     *
     * 页面刚重建时卡片可能还没被懒列表组合出来，一次信号打不中，需要有限次追问；
     * 追问的节奏交给 `FocusRecovery.Restore`，这里只暴露"成没成"。
     */
    var restorePending by mutableStateOf(false)
        private set

    /** 内容区（卡片/按钮）里持有焦点的节点数。入口卡的高亮与"确认键归谁"都看它。 */
    var contentCount by mutableIntStateOf(0)
        private set

    /** 当前持有焦点的内容节点身份：左键"到底能不能往左走"靠它判断。 */
    var focusedContentId: Any? = null
        private set

    internal fun onContentFocus(node: Any, focused: Boolean) {
        if (focused) contentNodes.add(node) else contentNodes.remove(node)
        contentCount = contentNodes.size
        if (focused) focusedContentId = node else if (focusedContentId === node) focusedContentId = null
    }

    // ---- 入口动作（不依赖 Compose 焦点的那条路） ----
    private val entryActions = java.util.Collections.synchronizedMap(LinkedHashMap<Any, Boolean>())
    private val entryHandlers = java.util.Collections.synchronizedMap(LinkedHashMap<Any, () -> Unit>())

    /** 最近的入口登记（页面叠层时，新页面的入口压在旧页面之上）。 */
    var topEntry by mutableStateOf<Any?>(null)
        private set

    /** 最近的入口是不是「本页主操作」——决定方向键要不要先让给入口。 */
    val hasPrimaryEntry: Boolean
        get() = entryActions.values.lastOrNull() == true

    internal fun pushEntry(token: Any, primary: Boolean, action: () -> Unit) {
        entryActions[token] = primary
        entryHandlers[token] = action
        topEntry = entryActions.keys.lastOrNull()
        // 入口登记完成的那一刻，如果整页还没有任何控件拿到焦点，就在这里补发一次落点信号。
        //
        // 为什么必须挂在这里：信号原本由各屏自己发（EntryFocusWhenReady），而"详情数据命中缓存"
        // 这类页面第一帧就已经 ready——信号在入口卡登记之前发出去了，白跑一趟，于是整页没有焦点：
        // 屏幕上只有一块自绘的假高亮，方向键第一次按下去是"把焦点捡回来"，看起来就是没反应。
        // 入口卡自己知道"我刚挂上"，由它触发最可靠，各屏也就不必再各自掐时机。
        if (navNodes.isEmpty() && contentNodes.isEmpty()) requestEntry()
    }

    internal fun popEntry(token: Any) {
        entryActions.remove(token)
        entryHandlers.remove(token)
        topEntry = entryActions.keys.lastOrNull()
    }

    /** 页面里没有任何控件持有焦点时，把确认键交给入口动作。 */
    fun invokeEntry(): Boolean {
        val action = entryHandlers.values.lastOrNull() ?: return false
        debugSink?.invoke("entry invoke")
        action()
        return true
    }

    internal fun onNavFocus(node: Any, focused: Boolean) {
        if (focused) navNodes.add(node) else navNodes.remove(node)
        navCount = navNodes.size
    }

    /** 焦点在菜单上的节点数：菜单一亮，入口卡就不再自己扮"选中"。 */
    var navCount by mutableIntStateOf(0)
        private set

    /** 控件被移出组合时调用：撤掉它的焦点登记。 */
    internal fun release(node: Any) {
        contentNodes.remove(node)
        navNodes.remove(node)
        navCount = navNodes.size
        contentCount = contentNodes.size
        if (focusedContentId === node) focusedContentId = null
    }

    /** 还给原卡片这一轮失败（那张卡已经不在了）：收手，让页面按自己的入口逻辑给落点。 */
    fun cancelRestore() {
        if (restorePending) debugSink?.invoke("restore cancel")
        restorePending = false
    }

    /**
     * 切换分区/视频源等浏览上下文时清掉「上次聚焦卡」。
     *
     * 否则新列表里按 DOWN 走位置恢复时，`claimRestore` 的 index 命中会把焦点跳到上一分区的
     * 同序号卡片（用户刚切分区，预期是从第一行开始）。同分区内「墙→分区行→墙」不清，位置保留。
     */
    fun clearSpot() {
        lastKey = null
        lastIndex = null
        lastScope = null
        restorePending = false
    }

    // ---- 当前已组合、可作为分区行 DOWN 恢复落点的卡片（key / index 引用计数） ----
    // 仅由 FocusableSurface 在进入 / 离开组合时维护；LazyGrid 回收与页面 pop 都会注销。
    private val mountedKeyCount = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val mountedIndexCount = java.util.concurrent.ConcurrentHashMap<Int, Int>()

    internal fun mountTarget(key: String?, index: Int?) {
        if (key != null) mountedKeyCount.merge(key, 1) { _, old -> old + 1 }
        if (index != null) mountedIndexCount.merge(index, 1) { _, old -> old + 1 }
    }

    internal fun unmountTarget(key: String?, index: Int?) {
        if (key != null) mountedKeyCount.computeIfPresent(key) { _, count -> if (count <= 1) null else count - 1 }
        if (index != null) mountedIndexCount.computeIfPresent(index) { _, count -> if (count <= 1) null else count - 1 }
    }

    /**
     * 同步判断记忆中的恢复点此刻是否真的能被当前已组合的卡片接住（认 key 或认位置）。
     * 命中口径与 [claimsRestore] 一致，但额外要求目标已经组合、可聚焦；spot 为空（从未在卡片上
     * 停留）时返回 false，调用方应直接交给声明式首卡焦点桥，而不是发起一次注定落空的恢复。
     */
    fun canRestoreSpot(spot: Spot?): Boolean {
        if (spot == null) return false
        val byKey = spot.key != null && mountedKeyCount.containsKey(spot.key)
        val byIndex = spot.index != null && mountedIndexCount.containsKey(spot.index)
        return byKey || byIndex
    }

    /** 测试隔离：清空挂载登记（生产代码不调用）。 */
    internal fun clearMountedTargets() {
        mountedKeyCount.clear()
        mountedIndexCount.clear()
    }

    /** 返回动作发生时调用：下一次组合里命中 key 的控件会要回焦点。 */
    fun requestRestore() {
        if (lastKey == null) {
            debugSink?.invoke("restore request ignored: no spot")
            return
        }
        restorePending = true
        signal += 1
        debugSink?.invoke("restore request key=$lastKey index=$lastIndex signal=$signal")
    }

    /** 同一轮信号只放一张卡认领，避免多行同名 id（同一视频出现在两行）互相抢焦点。 */
    fun claim(key: String): Boolean {
        if (lastKey != key || claimedFor == signal) return false
        claimedFor = signal
        return true
    }

    /**
     * 返回还焦点：原卡片优先，卡片已经不在（刚看完被"看过过滤"藏掉）就落到它原来的位置。
     *
     * 位置命中只在这轮信号还没被认领时生效，且必须由列表显式给出 index——
     * 没有 index 的控件（按钮、入口卡）永远走 key 那条路，不会被位置误命中。
     */
    fun claimRestore(key: String?, index: Int?, scope: String? = null): Boolean {
        if (!restorePending || claimedFor == signal) return false
        if (!claimsRestore(lastKey, lastIndex, key, index, lastScope, scope)) return false
        claimedFor = signal
        debugSink?.invoke("restore claim key=$key index=$index scope=$scope")
        return true
    }

    /**
     * 返回还焦点该由谁接住。
     *
     * **纯函数**：原卡片还在就认卡（同一个视频可能被看过过滤挪了位置，卡还在就还是它；
     * 即使它出现在另一个分组 / 上下文里，稳定 id 命中仍可恢复）；原卡不在了（刚看完被藏掉）
     * 才认位置——但位置兜底必须在同一浏览上下文（[spotScope] == [scope]，如同一播单分组）内，
     * 否则"新闻组第 3 格"在"全部组"里对应的是另一个频道，按序号跳过去是错的。
     * 任一侧上下文为 null（首页 / 搜索等未声明）时不做限制，保持旧行为。
     */
    fun claimsRestore(
        spotKey: String?,
        spotIndex: Int?,
        key: String?,
        index: Int?,
        spotScope: String? = null,
        scope: String? = null,
    ): Boolean {
        val keyHit = key != null && key == spotKey
        val sameScope = spotScope == null || scope == null || scope == spotScope
        val indexHit = index != null && index == spotIndex && sameScope
        return keyHit || indexHit
    }

    /**
     * 入口卡认领：一轮信号只放一张卡；非强制轮次在已经有焦点时不抢。
     *
     * 已有内容焦点时拒绝，但**不占用**这一轮：从首页卡片进详情的同一帧，旧卡片节点可能
     * 还没 dispose（contentNodes 里仍有它），若此刻就把 entryClaimedFor 标记掉，旧节点释放
     * 后这一轮信号不会再被认领，详情页会一直零焦点直到用户按键。FocusableSurface 把
     * contentCount 作为 effect key，旧节点一释放就会重新调用本方法补认领；若用户已经在新页
     * 操作（内容区仍有焦点）则继续拒绝，绝不把焦点从用户手里抢走。
     */
    fun claimEntry(): Boolean {
        if (entryClaimedFor == entrySignal) return false
        val forced = entryForce
        if (!forced && hasContentFocus()) return false
        entryClaimedFor = entrySignal
        entryForce = false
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
    /** 当前是否有控件真的持有焦点（内容卡、按钮、导航栏都算）。 */
    fun hasFocus(): Boolean = contentNodes.isNotEmpty() || navNodes.isNotEmpty()

    /** 内容区（卡片/按钮）里有没有落点——换页补落点只认这一种。 */
    fun hasContentFocus(): Boolean = contentNodes.isNotEmpty()

    /**
     * 这一页有没有登记入口动作。
     *
     * 异步页（详情、评论）的数据回来之前，页面上根本没有"主操作"，此时补落点无处可落：
     * 继续发信号等于反复 clearFocus，把用户刚按下的焦点抢走。节点晚到会自己认领，不用盲等。
     */
    fun hasEntry(): Boolean = entryActions.isNotEmpty()

    fun requestEntry(force: Boolean = false) {
        debugSink?.invoke("entry request content=${contentNodes.size} nav=${navNodes.size} force=$force")
        entryForce = force
        entrySignal += 1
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
fun EntryFocusEffect(requester: FocusRequester, firstDelayMs: Long = 160) {
    LaunchedEffect(requester) {
        // 导航栏是常驻的，清掉焦点后 Compose 会把焦点回填到导航栏第一项，
        // 靠"现在有没有焦点"判断就永远不会补（实测进设置页后焦点挂在导航栏「首页」上）。
        // 所以这里不检查导航栏、只看内容区，且 0.96s 后不再干预：
        // 用户自己移过焦点就不会被拽回来。
        FocusRecovery.PageEntry.recover(
            pause = { kotlinx.coroutines.delay(it) },
            demand = { runCatching { requester.requestFocus() } },
            // 这一层拿不到"内容区是否有焦点"的语义，只能靠调用方后续再补；
            // 保持与旧行为一致：不因已有焦点而提前收手，问满次数就停。
            hasContentFocus = { false },
        )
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

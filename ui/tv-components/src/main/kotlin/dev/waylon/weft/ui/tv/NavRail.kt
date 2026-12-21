package dev.waylon.weft.ui.tv

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.waylon.weft.ui.tokens.LocalCompactUi
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftMotion
import dev.waylon.weft.ui.tokens.WeftType

data class NavItem(
    val key: String,
    val label: String,
    val icon: ImageVector,
)

private val ITEM_HEIGHT = 56.dp
private val ITEM_GAP = 6.dp

/**
 * 导航栏的焦点状态。
 *
 * 为什么需要它：从内容区按左键时，Compose 按「几何上最近」挑一项——
 * 站在第 4 行按左会落到底部的「设置」，中间的搜索/我的被整段跳过，
 * 再按上方向键又是往回走，用户看到的就是「菜单在乱跳、有格子永远进不去」。
 * 这里把导航栏的 5 个 FocusRequester 交给外面持有：左键一律先落在**当前所在页**那一项，
 * 项与项之间再显式连成一条上下链（不走几何推导，自然不会跳项）。
 */
class NavFocusState(count: Int) {
    val requesters: List<FocusRequester> = List(count) { FocusRequester() }

    /** 焦点现在落在第几项；-1 = 不在导航栏上。 */
    var focusedIndex by mutableIntStateOf(-1)

    /** 当前页面对应的项（高亮块所在位置）：方向键从内容区进导航栏时落在这里。 */
    var selectedIndex by mutableIntStateOf(0)

    /**
     * 遥控器是不是"真的在菜单里"。
     *
     * 这几项以前一直可聚焦，于是换页把焦点清掉后 Compose 会把它回填到第一项「首页」：
     * 用户进了「我的」，焦点其实挂在「首页」上，此时按确认键 = 又点了一次首页——
     * 页面被踢回首页、页内按钮永远按不到。这正是"菜单乱跳、设置进不去"的根因。
     * 现在只有用户主动按左进菜单时才允许导航项拿焦点（见 WeftRoot 的左键兜底）。
     */
    var active by mutableStateOf(false)

    /**
     * 焦点离开菜单。
     *
     * `focusedIndex` 必须一起归位：它记的是"焦点还在第几项"，只关 `active` 不归位，
     * 下次按左时 `focusedIndex >= 0` 会被当成"人还在菜单里"，左键就被吞掉了——
     * 真机上表现为"按左没反应，再按确认键却点到了页内按钮"。
     */
    fun deactivate() {
        active = false
        focusedIndex = -1
    }

    fun requestSelected() {
        requesters.getOrNull(selectedIndex.coerceIn(0, requesters.lastIndex))?.requestFocus()
    }
}

/**
 * 左侧常驻导航。TV 上不折叠：遥控器横向移动成本高，折叠态会多出一次展开操作。
 * 0.3 起改成「滑动高亮块」：选中项的背景不是逐个淡入，而是一整块在项之间滑动，视线跟着走。
 */
@Composable
fun NavRail(
    items: List<NavItem>,
    selected: String?,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    focusState: NavFocusState? = null,
) {
    val railFocusable = focusState?.active != false
    // 窄屏（<700dp 宽，低端盒子常见）下导航栏按比例收窄，把宽度留给内容
    val screenWidthDp = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
    // 手机上 220dp 的导航占了近五分之一屏宽，字还是电视尺寸，观感"板报"。
    // 900dp 以下收到 196dp：五项目录仍然一行放得下，内容区多出 20dp。
    // 手机上（UiScale<1）导航收成图标栏：816dp 宽的横屏里，220dp 的整列带文字导航
    // 吃掉四分之一屏宽，内容区只剩一条窄带。电视上不折叠——遥控器横向移动成本高，
    // 折叠会多出一次展开操作，那是桌面思维。
    val compactRail = LocalCompactUi.current
    val railWidth = when {
        compactRail -> WeftDimen.NavRailCollapsed
        screenWidthDp < 700 -> (screenWidthDp * 0.24f).dp
        screenWidthDp < 900 -> 196.dp
        else -> WeftDimen.NavRailWidth
    }

    var focusedKeyRaw by remember { mutableStateOf<String?>(null) }
    // 手机上导航栏永远给「首页」挂一圈描边、点进「我的」也不换——那是系统焦点默认落在第一项。
    // 触摸态下焦点条与描边一律不画，只保留"当前所在页"的浅底。
    val keyInput = LocalInputMode.current == InputMode.Key
    val focusedKey = if (keyInput) focusedKeyRaw else null
    val highlightKey = focusedKey ?: selected
    val highlightIndex = items.indexOfFirst { it.key == highlightKey }.coerceAtLeast(0)
    // 当前页面对应的项，左键从内容区进来时落在这里
    val selectedIndex = items.indexOfFirst { it.key == selected }.coerceAtLeast(0)
    LaunchedEffect(selectedIndex) { focusState?.selectedIndex = selectedIndex }
    val highlightOffset by animateDpAsState(
        targetValue = (ITEM_HEIGHT + ITEM_GAP) * highlightIndex,
        animationSpec = WeftMotion.focus(),
        label = "navPill",
    )
    // 二级页（账号/诊断/AI）不属于任何导航段，selected 传 null：高亮块整体淡出，
    // 而不是硬留在「设置」上——那会让人以为还停在设置页。
    val highlightAlpha by animateFloatAsState(
        targetValue = when {
            focusedKey != null -> 1f
            selected == null -> 0f
            else -> 0.34f
        },
        animationSpec = WeftMotion.enter(),
        label = "navPillAlpha",
    )
    // 焦点竖条只属于「焦点」，与「当前所在页」彻底分开：
    // 0.42 之前两者长得很像，焦点已经跑到内容区了，导航上还挂着一块带描边的高亮，
    // 用户会以为焦点被导航栏吸住了（实测走查就是这么误判的）。
    val focusBarAlpha by animateFloatAsState(
        targetValue = if (focusedKey != null) 1f else 0f,
        animationSpec = WeftMotion.enter(),
        label = "navFocusBar",
    )
    // 并没有焦点落在导航上时，选中项不给描边，只留一层很淡的底
    val pillBorderAlpha by animateFloatAsState(
        targetValue = if (focusedKey != null) 0.30f else 0f,
        animationSpec = WeftMotion.enter(),
        label = "navPillBorder",
    )

    Column(
        modifier = modifier
            .width(railWidth)
            .fillMaxHeight()
            .background(
                Brush.horizontalGradient(
                    colors = listOf(Color(0xFF090B0F), Color(0x00090B0F)),
                ),
            )
            .padding(vertical = 36.dp),
    ) {
        // 品牌区
        Column(
            Modifier.padding(
                start = if (compactRail) 0.dp else 30.dp,
                bottom = if (compactRail) 30.dp else 38.dp,
            ).then(if (compactRail) Modifier.fillMaxWidth() else Modifier),
            horizontalAlignment = if (compactRail) Alignment.CenterHorizontally else Alignment.Start,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (compactRail) "W" else "WEFT",
                    style = WeftType.Title.copy(
                        letterSpacing = if (compactRail) 0.sp else 5.sp,
                        fontSize = 20.sp,
                    ),
                    color = WeftColors.TextPrimary,
                )
                Spacer(Modifier.width(if (compactRail) 3.dp else 8.dp))
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(RoundedCornerShape(50))
                        .background(WeftColors.Accent),
                )
            }
            Spacer(Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .width(if (compactRail) 18.dp else 28.dp)
                    .height(2.dp)
                    .background(
                        Brush.horizontalGradient(
                            listOf(WeftColors.Accent, WeftColors.Accent.copy(alpha = 0f)),
                        ),
                    ),
            )
        }

        Box(Modifier.fillMaxWidth()) {
            // 滑动高亮块（底色很轻，只作为「当前所在页」的落点）
            Box(
                modifier = Modifier
                    .padding(horizontal = if (compactRail) 12.dp else 14.dp)
                    .offset(y = highlightOffset)
                    .fillMaxWidth()
                    .height(ITEM_HEIGHT)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(
                                WeftColors.Accent.copy(alpha = 0.13f * highlightAlpha),
                                WeftColors.Accent.copy(alpha = 0.02f * highlightAlpha),
                            ),
                        ),
                    )
                    .border(
                        1.dp,
                        WeftColors.Accent.copy(alpha = pillBorderAlpha),
                        RoundedCornerShape(12.dp),
                    ),
            )
            // 焦点竖条：只有遥控器真的落在导航上才出现，位置同样滑动
            Box(
                modifier = Modifier
                    .padding(start = 14.dp)
                    .offset(y = highlightOffset)
                    .width(3.dp)
                    .height(ITEM_HEIGHT)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                WeftColors.Accent.copy(alpha = 0f),
                                WeftColors.Accent.copy(alpha = 0.95f * focusBarAlpha),
                                WeftColors.Accent.copy(alpha = 0f),
                            ),
                        ),
                    ),
            )

            Column(verticalArrangement = Arrangement.spacedBy(ITEM_GAP)) {
                items.forEachIndexed { index, item ->
                    NavRailItem(
                        item = item,
                        selected = item.key == selected,
                        compact = compactRail,
                        onClick = { onSelect(item.key) },
                        onFocusChange = { focused ->
                            focusedKeyRaw = if (focused) item.key else null
                            if (focusState != null) {
                                focusState.focusedIndex = when {
                                    focused -> index
                                    focusState.focusedIndex == index -> -1
                                    else -> focusState.focusedIndex
                                }
                            }
                        },
                        focusRequester = focusState?.requesters?.getOrNull(index),
                        upRequester = focusState?.requesters?.getOrNull(index - 1),
                        downRequester = focusState?.requesters?.getOrNull(index + 1),
                        debugTag = item.key,
                        focusable = railFocusable,
                    )
                }
            }
        }

        Spacer(Modifier.weight(1f))
        if (!compactRail) {
            Text(
                text = "MULTI-SOURCE\nTV CLIENT",
                style = WeftType.Mono.copy(fontSize = 10.sp, letterSpacing = 1.5.sp, lineHeight = 15.sp),
                color = WeftColors.TextDisabled.copy(alpha = 0.7f),
                modifier = Modifier.padding(start = 30.dp),
            )
        }
    }
}

@Composable
private fun NavRailItem(
    item: NavItem,
    selected: Boolean,
    compact: Boolean,
    onClick: () -> Unit,
    onFocusChange: (Boolean) -> Unit,
    focusRequester: FocusRequester? = null,
    upRequester: FocusRequester? = null,
    downRequester: FocusRequester? = null,
    debugTag: String? = null,
    focusable: Boolean = true,
) {
    val focusNodeId = remember { Any() }
    DisposableEffect(focusNodeId) {
        onDispose { FocusMemory.release(focusNodeId) }
    }
    var focused by remember { mutableStateOf(false) }
    val iconTint by animateColorAsState(
        targetValue = when {
            focused -> WeftColors.Accent
            selected -> WeftColors.Accent.copy(alpha = 0.78f)
            else -> WeftColors.TextDisabled
        },
        animationSpec = WeftMotion.enter(),
        label = "navIcon",
    )
    val textColor by animateColorAsState(
        targetValue = when {
            focused -> WeftColors.TextPrimary
            selected -> WeftColors.TextPrimary.copy(alpha = 0.86f)
            else -> WeftColors.TextSecondary
        },
        animationSpec = WeftMotion.enter(),
        label = "navText",
    )
    val labelAlpha by animateFloatAsState(
        targetValue = if (focused) 1f else 0.94f,
        animationSpec = WeftMotion.enter(),
        label = "navLabelAlpha",
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(ITEM_HEIGHT)
            .padding(horizontal = if (compact) 12.dp else 14.dp)
            .clip(RoundedCornerShape(12.dp))
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            // 上下走的是一条显式链：几何推导在「内容区高度不一致 + 项高固定」时会跳项，
            // 跳到哪一项取决于当时屏幕上的那一行落在什么高度，用户看到的就是"菜单在乱跳"。
            .then(
                if (upRequester != null || downRequester != null) {
                    Modifier.focusProperties {
                        up = upRequester ?: FocusRequester.Cancel
                        down = downRequester ?: FocusRequester.Cancel
                        // 已经在最左列，左键不再有去处（免得焦点被弹到别的段）
                        left = FocusRequester.Cancel
                        // 只有"用户在菜单里"时才可聚焦：否则换页清焦点后会被回填到这里
                        canFocus = focusable
                    }
                } else {
                    Modifier
                },
            )
            .onFocusChanged {
                focused = it.isFocused
                FocusMemory.onNavFocus(focusNodeId, it.isFocused)
                FocusMemory.debugSink?.invoke("nav focus tag=$debugTag on=${it.isFocused}")
                onFocusChange(it.isFocused)
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(start = if (compact) 0.dp else 20.dp, end = if (compact) 0.dp else 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (compact) Arrangement.Center else Arrangement.spacedBy(14.dp),
    ) {
        Icon(
            imageVector = item.icon,
            contentDescription = if (compact) item.label else null,
            tint = iconTint,
            modifier = Modifier.size(if (compact) 24.dp else 21.dp),
        )
        if (!compact) {
            Text(
                text = item.label,
                style = WeftType.Label.copy(fontSize = 16.sp, letterSpacing = 0.5.sp),
                color = textColor.copy(alpha = labelAlpha),
            )
        }
    }
}

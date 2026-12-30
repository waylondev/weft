package dev.waylon.weft.tv.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.waylon.weft.core.model.FeedSection
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.FocusableSurface

/**
 * 顶部常驻栏。
 *
 * 三层，按"和内容的距离"排：页面（推荐/热门）→ 源（哔哩哔哩 / A 站）→ 分区。
 *
 * 三条硬约束都是被真机投诉逼出来的：
 *  1. 页面级不用胶囊。顶栏里胶囊已两级（源、分区），页面级再做成最大的那枚，
 *     一条顶栏就是三排药丸——用户原话"明显推荐热门都丑得很"。页面级只留文字 + 指示条。
 *  2. 源只是"看哪家"，弱化成小字 + 极淡底；做成和分区一样显眼，用户会以为那也是一排频道。
 *  3. 右侧三枚图标是"动作"（搜索/我的/设置），不是"页面"，不进页签焦点链，各自独立可点。
 *
 * 往下的落点由首页决定（有分区行 → 分区行，否则 → 内容墙），这里不先跳源行：
 * 以前那样做，从「热门」按一下↓，光标会飞到右上角的「哔哩哔哩」上。
 */
@Composable
internal fun HomeTopBar(
    onSearch: () -> Unit,
    onMine: () -> Unit,
    onSettings: () -> Unit,
    compact: Boolean,
    /** 任一视频源账号已登录：「我的」图标点亮并带在线点。 */
    mineLoggedIn: Boolean = false,
    /** 往下去哪：由首页决定（去分区行）。 */
    onExitDown: (() -> Boolean)? = null,
    /**
     * 源选择。
     *
     * 首页没有一级页签：顶栏左边就是"看哪家"这一簇，右边是搜索/我的/设置三个动作。
     * 源和分区是两层——源决定"哪个站的类目表"，分区决定"看哪一类"，不能并成一行。
     */
    sources: List<Pair<String, String>> = emptyList(),
    activeSource: String = "",
    onSelectSource: (String) -> Unit = {},
    /** 当前源那枚按钮的焦点入口：从分区行往上落到它身上。 */
    sourceRequester: FocusRequester? = null,
    sourceOnExitUp: (() -> Boolean)? = null,
    sourceOnExitDown: (() -> Boolean)? = null,
    /** 「搜索」图标的焦点入口：顶栏最右一组的最左一个。 */
    searchRequester: FocusRequester? = null,
    /** 从源往右：去「搜索」；往左：没有更左的东西了。 */
    sourceOnExitRight: (() -> Boolean)? = null,
    sourceOnExitLeft: (() -> Boolean)? = null,
    /**
     * 顶部这一层拿到系统焦点时回调。
     *
     * 内容墙用"应用自持游标 + 统一按键入口"，它一激活就会抢走所有方向键；
     * 焦点明明在源胶囊/图标上、按键却被墙吃掉，用户看到的就是"右上角用户、设置点不动"。
     * 所以任何顶部元素一拿到焦点，墙先放开按键。
     */
    onChromeFocus: (() -> Unit)? = null,
    /** 顶栏此时是否"持有光标"：内容墙接管时置 false。
     *  系统焦点可能还挂在胶囊上，Compose 又不补发失焦回调，不给这个开关就会同时亮两个框。 */
    chromeActive: Boolean = true,
    /**
     * 顶栏自持游标：0..源个数-1 是源胶囊，之后依次是「搜索」「我的」「设置」。
     *
     * -1 表示顶栏没接管。真机上往上按到顶栏这条路一直不稳：`requestFocus()` 对顶栏节点
     * 常常"返回成功但焦点不动"，用户看到的就是右上角三个图标永远进不去、点不动。
     * 所以顶栏不再靠系统焦点决定高亮，改由首页统一持一个游标，高亮直接照它画。
     */
    cursor: Int = -1,
) {
    val pad = if (compact) 30.dp else WeftDimen.ScreenPadding
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onExitDown == null) {
                    Modifier
                } else {
                    Modifier.crossFocus(Key.DirectionDown) { onExitDown() }
                },
            )
            .padding(start = pad, end = pad, top = if (compact) 8.dp else 14.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        // 源选择：顶栏左边唯一的一簇，独立成"当前看哪家"。
        // 即便只启用了一个源也照常显示——它是"我现在在哪个站"的唯一可见答案。
        if (sources.isNotEmpty()) {
            Row(
                modifier = Modifier.then(bridges(sourceOnExitUp, sourceOnExitDown)),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // 左右桥只挂在"两端那一枚"上：挂在整行上会抢走行内每一次 →，
                // 从「哔哩哔哩」按一下就直接跳到「搜索」，中间的「A站」永远收不到焦点。
                sources.forEachIndexed { index, (id, name) ->
                    val isFirst = index == 0
                    val isLast = index == sources.lastIndex
                    Box(
                        modifier = when {
                            isLast && sourceOnExitRight != null ->
                                Modifier.crossFocus(Key.DirectionRight) { sourceOnExitRight() }
                            isFirst && sourceOnExitLeft != null ->
                                Modifier.crossFocus(Key.DirectionLeft) { sourceOnExitLeft() }
                            else -> Modifier
                        },
                    ) {
                        SourceChip(
                            providerId = id,
                            text = name,
                            selected = id == activeSource,
                            onClick = { onSelectSource(id) },
                            forceFocused = cursor == index,
                            focusRequester = if (id == activeSource) sourceRequester else null,
                            onChromeFocus = onChromeFocus,
                            active = chromeActive,
                            keyModifier = Modifier
                                .then(
                                    if (sourceOnExitUp == null) Modifier
                                    else Modifier.crossFocus(Key.DirectionUp) { sourceOnExitUp() },
                                )
                                .then(
                                    if (sourceOnExitDown == null) Modifier
                                    else Modifier.crossFocus(Key.DirectionDown) { sourceOnExitDown() },
                                ),
                        )
                    }
                }
            }
            Box(
                Modifier
                    .width(1.dp)
                    .height(18.dp)
                    .background(WeftColors.Outline.copy(alpha = 0.5f)),
            )
        }
        Spacer(Modifier.weight(1f))
        val iconBase = sources.size
        IconAction(
            icon = Icons.Rounded.Search,
            label = "搜索",
            onClick = onSearch,
            focusRequester = searchRequester,
            onChromeFocus = onChromeFocus,
            active = chromeActive,
            forceFocused = cursor == iconBase,
        )
        IconAction(
            icon = Icons.Rounded.People,
            label = "我的",
            onClick = onMine,
            onChromeFocus = onChromeFocus,
            active = chromeActive,
            forceFocused = cursor == iconBase + 1,
            accentTint = mineLoggedIn,
            badge = mineLoggedIn,
        )
        IconAction(
            icon = Icons.Rounded.Settings,
            label = "设置",
            onClick = onSettings,
            onChromeFocus = onChromeFocus,
            active = chromeActive,
            forceFocused = cursor == iconBase + 2,
        )
    }
}

/**
 * 页面级页签：文字 + 选中指示条。
 *
 * 不做底、不做描边、不做缩放：页面级是顶栏里最高一级，最"安静"的处理反而最清楚。
 * 焦点态只提亮文字、压深指示条——一眼能分出"焦点在这一页签上"和"当前就是这一页"。
 */
@Composable
private fun PageTab(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    entryFocus: Boolean = false,
    active: Boolean = true,
    focusRequester: FocusRequester? = null,
    onFocus: (() -> Unit)? = null,
    /** 见 [dev.waylon.weft.tv.ui.Pill] 的 keyModifier：桥必须挂在这一枚自己身上。 */
    keyModifier: Modifier = Modifier,
) {
    var focusedRaw by remember { mutableStateOf(false) }
    val focused = focusedRaw && active
    FocusableSurface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        focusScale = 1f,
        focusElevation = 0f,
        liftDp = 0.dp,
        glow = false,
        chrome = false,
        entryFocus = entryFocus,
        focusRequester = focusRequester,
        onFocused = {
            focusedRaw = it
            if (it) onFocus?.invoke()
        },
        modifier = Modifier
            .then(keyModifier)
            .height(46.dp)
            .clip(RoundedCornerShape(8.dp))
            // 焦点必须在三米外看得出来：淡底之外再描一圈 accent。
            .background(if (focused) Color.White.copy(alpha = 0.12f) else Color.Transparent)
            .then(
                if (focused) {
                    Modifier.border(2.dp, WeftColors.Accent, RoundedCornerShape(8.dp))
                } else {
                    Modifier
                },
            ),
    ) {
        Column(
            modifier = Modifier.fillMaxHeight().padding(horizontal = 10.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = text,
                style = WeftType.Label.copy(
                    fontSize = 21.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                ),
                color = when {
                    selected -> WeftColors.TextPrimary
                    focused -> WeftColors.TextPrimary.copy(alpha = 0.92f)
                    else -> WeftColors.TextSecondary.copy(alpha = 0.72f)
                },
                maxLines = 1,
            )
            Spacer(Modifier.height(5.dp))
            Box(
                Modifier
                    .width(if (selected) 24.dp else 0.dp)
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(WeftColors.Accent),
            )
        }
    }
}

/**
 * 站点切换器：品牌徽标 + 站名。
 *
 * 它是顶栏最左侧的一级识别——「现在在哪个站」，并决定下方分区表与搜索范围。
 * 选中态用 accent 淡底 + 描边，品牌色只出现在徽标上，不与全局强调色抢视觉。
 */
@Composable
private fun SourceChip(
    providerId: String,
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    focusRequester: FocusRequester? = null,
    onChromeFocus: (() -> Unit)? = null,
    active: Boolean = true,
    keyModifier: Modifier = Modifier,
    /** 顶栏游标停在它身上：高亮由游标决定，不等系统焦点。 */
    forceFocused: Boolean = false,
) {
    var focusedRaw by remember { mutableStateOf(false) }
    val focused = (focusedRaw || forceFocused) && active
    val bg by animateFloatAsState(
        when {
            focused -> 0.12f
            selected -> 0.14f
            else -> 0.05f
        },
        label = "srcBg",
    )
    val bgColor = if (selected && !focused) WeftColors.Accent else Color.White
    FocusableSurface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        focusScale = 1f,
        focusElevation = 0f,
        liftDp = 0.dp,
        glow = false,
        chrome = false,
        focusRequester = focusRequester,
        onFocused = {
            focusedRaw = it
            if (it) onChromeFocus?.invoke()
        },
        modifier = Modifier
            .then(keyModifier)
            .height(34.dp)
            .clip(RoundedCornerShape(10.dp))
            .border(
                width = when {
                    focused -> 2.dp
                    selected -> 1.dp
                    else -> 0.dp
                },
                color = when {
                    focused -> WeftColors.Accent
                    selected -> WeftColors.Accent.copy(alpha = 0.45f)
                    else -> Color.Transparent
                },
                shape = RoundedCornerShape(10.dp),
            )
            .background(bgColor.copy(alpha = bg)),
    ) {
        Row(
            modifier = Modifier.fillMaxHeight().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            SourceMark(providerId = providerId, displayName = text, size = 20.dp, corner = 6.dp)
            Text(
                text = text,
                style = WeftType.Label.copy(
                    fontSize = 14.sp,
                    fontWeight = if (selected || focused) FontWeight.Medium else FontWeight.Normal,
                ),
                color = when {
                    selected || focused -> WeftColors.TextPrimary
                    else -> WeftColors.TextSecondary.copy(alpha = 0.85f)
                },
                maxLines = 1,
            )
        }
    }
}

/** 顶栏右侧的动作图标：圆形、只放图标，按下去就是"打开某个页面/面板"。 */
@Composable
private fun IconAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    focusRequester: FocusRequester? = null,
    onChromeFocus: (() -> Unit)? = null,
    active: Boolean = true,
    /** 顶栏游标停在它身上：高亮由游标决定，不等系统焦点。 */
    forceFocused: Boolean = false,
    /** 非聚焦时用强调色点亮（如已登录的账号入口）。 */
    accentTint: Boolean = false,
    /** 图标右下角的在线小圆点。 */
    badge: Boolean = false,
) {
    var focusedRaw by remember { mutableStateOf(false) }
    val focused = (focusedRaw || forceFocused) && active
    val bg by animateFloatAsState(if (focused) 0.16f else 0.06f, label = "iconBg")
    FocusableSurface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        focusScale = 1.04f,
        focusElevation = 6f,
        liftDp = 1.dp,
        glow = false,
        chrome = false,
        focusRequester = focusRequester,
        onFocused = {
            focusedRaw = it
            if (it) onChromeFocus?.invoke()
        },
        modifier = Modifier
            .size(38.dp)
            .clip(RoundedCornerShape(50))
            .then(
                if (focused) Modifier.border(2.dp, WeftColors.Accent, RoundedCornerShape(50))
                else Modifier,
            )
            .background(
                if (focused) {
                    WeftColors.Accent.copy(alpha = bg)
                } else {
                    Color.White.copy(alpha = bg)
                },
            ),
    ) {
        Box(Modifier.fillMaxWidth().fillMaxHeight(), contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = when {
                    focused -> WeftColors.TextPrimary
                    accentTint -> WeftColors.Accent
                    else -> WeftColors.TextSecondary
                },
                modifier = Modifier.size(19.dp),
            )
            if (badge) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 7.dp, bottom = 7.dp)
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(WeftColors.Accent)
                        .border(1.5.dp, WeftColors.Void, CircleShape),
                )
            }
        }
    }
}

/**
 * 「热门」的分区选择：一行固定的常用分区 + 末尾「更多」。
 *
 * 为什么不再横向滚动：一长条二十来个 chip 靠左右键翻，必然出现"屏边被切一半""选中就回弹"
 * "选中的分区和被选的内容位置对不上"。固定行之后位置永远不动，落点也就不会错位。
 *
 * 其余分区一个都不丢：全在末尾「更多」那一屏里按源分组列全。
 */
@Composable
internal fun ChipRow(
    sections: List<FeedSection>,
    selectedKey: String,
    onSelect: (String) -> Unit,
    onPreview: ((String) -> Unit)? = null,
    onMore: () -> Unit,
    compact: Boolean,
    /** 选中那枚 chip 的焦点入口：从源行往下一按、从内容墙往上一按都落到它身上。 */
    requester: FocusRequester? = null,
    onExitUp: (() -> Boolean)? = null,
    onExitDown: (() -> Boolean)? = null,
    /** 分区行拿到系统焦点时回调：让内容墙先放开按键（同顶栏）。 */
    onChromeFocus: (() -> Unit)? = null,
    /** 分区行是否持有光标（墙接管时关掉，避免残留焦点框）。 */
    chromeActive: Boolean = true,
    /**
     * 分区行自持游标（0 起，含末尾「更多」）。-1 表示没接管。
     *
     * 和顶栏同一个理由：真机上 `requestFocus()` 对胶囊"返回成功但不给焦点"，
     * 从内容墙往上、从分区行再往上都会卡住，用户看到的是"上面那排点不动"。
     */
    cursor: Int = -1,
) {
    val pad = if (compact) 30.dp else WeftDimen.ScreenPadding
    // 这一行到底摆了哪几枚，由 [chipSlots] 说了算：首页按键路由必须用同一份列表，
    // 否则"光标停在哪"和"按确定切哪一区"是两套索引，越往后差得越远。
    val shown = chipSlots(sections, selectedKey)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(bridges(onExitUp, onExitDown))
            .padding(start = pad, end = pad, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val verticalBridge = Modifier
            .then(if (onExitUp == null) Modifier else Modifier.crossFocus(Key.DirectionUp) { onExitUp() })
            .then(if (onExitDown == null) Modifier else Modifier.crossFocus(Key.DirectionDown) { onExitDown() })
        shown.forEachIndexed { index, section ->
            Pill(
                text = HomeTabs.labelOf(section),
                selected = section.key == selectedKey,
                forceFocused = cursor == index,
                onClick = { onSelect(section.key) },
                tier = PillTier.Chip,
                active = chromeActive,
                keyModifier = verticalBridge,
                focusRequester = if (section.key == selectedKey) requester else null,
                // 分区同理：焦点停在某一格只是让用户看清有哪些分区，
                // 真要看这一区就按确定。焦点即切会让"挪两格"变成"来回加载两遍"，
                // 屏幕上表现为上方的进度条先冲过去再弹回来。
                onFocus = { onChromeFocus?.invoke() },
            )
        }
        // 面板入口常驻行末，用图标 + 「更多」和分区区分开，不会被当成"又一个频道"。
        Pill(
            text = "更多",
            selected = false,
            icon = Icons.Rounded.GridView,
            onClick = onMore,
            tier = PillTier.Chip,
            active = chromeActive,
            forceFocused = cursor == shown.size,
            keyModifier = verticalBridge,
        )
    }
}

/** 把「上下按了去哪」接成方向键桥：没接目标就是 null，不接就完全保持系统几何搜索。 */
internal fun bridges(up: (() -> Boolean)?, down: (() -> Boolean)?): Modifier = Modifier
    .then(if (up == null) Modifier else Modifier.crossFocus(Key.DirectionUp) { up() })
    .then(if (down == null) Modifier else Modifier.crossFocus(Key.DirectionDown) { down() })

/**
 * 分区行常显几枚。
 *
 * 一行固定七枚 + 末尾「更多」：取最常看的几个分区，剩下那些
 * （纪录片/鬼畜/舞蹈/影视杂谈……）都在「更多」那一屏里，一屏列全。
 */
private const val CHIP_VISIBLE = 7

/**
 * 分区行实际摆出来的那几枚（不含行末「更多」）。
 *
 * 必须只留一份：渲染和按键路由共用它，索引才对得上。
 * 以前渲染走 `take(7)`、按键走全量分区列表，光标停在「更多」上按下确定，
 * 切到的是全量表里第 8 个分区（屏幕上根本没显示），用户看到的就是"点分区没用"。
 *
 * 选中项若落在常显这几枚之外，就顶掉最后一枚常显位：
 * 宁可少看一个相邻分区，也不能让"我选的是哪个"从屏幕上消失。
 */
internal fun chipSlots(sections: List<FeedSection>, selectedKey: String): List<FeedSection> {
    val head = sections.take(CHIP_VISIBLE)
    val selected = sections.firstOrNull { it.key == selectedKey }
    return when {
        selected == null || head.any { it.key == selectedKey } -> head
        else -> head.take(CHIP_VISIBLE - 1) + selected
    }
}

/** 换分区时的细进度条：告诉用户"正在换，上一屏先留着"，而不是整片变空。 */
@Composable
internal fun SwitchProgressBar() {
    val transition = rememberInfiniteTransition(label = "switch")
    val alpha by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 0.85f,
        animationSpec = infiniteRepeatable(
            animation = tween(700),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "switchAlpha",
    )
    Box(
        Modifier
            .fillMaxWidth()
            .height(2.dp)
            .background(WeftColors.Accent.copy(alpha = alpha)),
    )
}

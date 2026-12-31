package dev.waylon.weft.tv.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.waylon.weft.core.model.FeedSection
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.FocusMemory
import dev.waylon.weft.ui.tv.FocusableSurface

/**
 * 顶部常驻栏：左侧「看哪家」源切换，右侧搜索/我的/设置三个动作。
 *
 * 焦点全部是真实 Compose 焦点：行内左右交给框架几何导航，只有「源/动作 ↓ 到分区行」
 * 这类跨 Row 的边界用 [focusProperties] 显式声明，不再用应用游标和 TvKeyBus 手动分派。
 */
@Composable
internal fun HomeTopBar(
    onSearch: () -> Unit,
    onMine: () -> Unit,
    onSettings: () -> Unit,
    compact: Boolean,
    /** 任一视频源账号已登录：「我的」图标点亮并带在线点。 */
    mineLoggedIn: Boolean = false,
    /** 源选择：顶栏左侧唯一的"看哪家"，与右侧动作分成两簇。 */
    sources: List<Pair<String, String>> = emptyList(),
    activeSource: String = "",
    onSelectSource: (String) -> Unit = {},
    /** 当前源那枚按钮的焦点入口：从分区行往上落到它身上。 */
    sourceRequester: FocusRequester,
    /** 「搜索」图标的焦点入口：最后一个源按右时落到它。 */
    searchRequester: FocusRequester,
    /** 顶栏任意元素按下：落到分区行当前 chip。 */
    chipRequester: FocusRequester,
    /** 顶栏元素获得焦点：上报焦点区域，供 BACK 逐级返回。 */
    onZone: (HomeZone) -> Unit,
) {
    val pad = if (compact) 30.dp else WeftDimen.ScreenPadding
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = pad, end = pad, top = if (compact) 8.dp else 14.dp, bottom = 2.dp)
            // 区域判定直接看焦点树（hasFocus 含后代），不走 FocusableSurface 被输入模式
            // 门控的视觉回调：BACK 程序化移焦时也能立刻把"焦点在顶栏"同步给返回栈。
            .onFocusChanged { if (it.hasFocus) onZone(HomeZone.Chrome) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        // 源选择：顶栏左边唯一的一簇，独立成"当前看哪家"。
        if (sources.isNotEmpty()) {
            // 源多到一行放不下时横向滚动；焦点移到屏外那枚时 Compose 会自动 bringIntoView，
            // 不用自己算偏移。weight(1f) 给滚动容器有界宽度，右侧搜索/我的/设置始终可见。
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                sources.forEachIndexed { index, (id, name) ->
                    val isLast = index == sources.lastIndex
                    SourceChip(
                        providerId = id,
                        text = name,
                        selected = id == activeSource,
                        onClick = { onSelectSource(id) },
                        focusRequester = if (id == activeSource) sourceRequester else null,
                        keyModifier = Modifier.focusProperties {
                            down = chipRequester
                            // 只在最右一枚声明向右的边界桥，避免抢走行内每一次 →。
                            if (isLast) right = searchRequester
                        },
                    )
                }
                // 分隔线紧跟最后一枚源，作为“内容源”与右侧全局动作的视觉分界；
                // 放在滚动内容末尾，源很多时随最后一枚一起滚入视野，不会固定在半空。
                Box(
                    Modifier
                        .padding(start = 10.dp, end = 4.dp)
                        .width(1.dp)
                        .height(18.dp)
                        .background(WeftColors.Outline.copy(alpha = 0.5f)),
                )
            }
        } else {
            Spacer(Modifier.weight(1f))
        }
        IconAction(
            icon = Icons.Rounded.Search,
            label = "搜索",
            onClick = onSearch,
            focusRequester = searchRequester,
            keyModifier = Modifier.focusProperties { down = chipRequester },
        )
        IconAction(
            icon = Icons.Rounded.People,
            label = "我的",
            onClick = onMine,
            keyModifier = Modifier.focusProperties { down = chipRequester },
            accentTint = mineLoggedIn,
            badge = mineLoggedIn,
        )
        IconAction(
            icon = Icons.Rounded.Settings,
            label = "设置",
            onClick = onSettings,
            keyModifier = Modifier.focusProperties { down = chipRequester },
        )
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
    keyModifier: Modifier = Modifier,
) {
    var focusedRaw by remember { mutableStateOf(false) }
    val focused = focusedRaw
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
        onFocused = { focusedRaw = it },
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
    keyModifier: Modifier = Modifier,
    /** 非聚焦时用强调色点亮（如已登录的账号入口）。 */
    accentTint: Boolean = false,
    /** 图标右下角的在线小圆点。 */
    badge: Boolean = false,
) {
    var focusedRaw by remember { mutableStateOf(false) }
    val focused = focusedRaw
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
        onFocused = { focusedRaw = it },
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
            )
            .then(keyModifier),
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
 * 焦点在 chip 间左右移动即防抖切换（[onChipFocus]），无需再按确定；上下用声明式桥接
 * 顶栏与内容墙。
 */
/** 分区行按 DOWN 时声明式焦点桥的落点类型；[Geometry] 表示不覆盖、走框架几何导航。 */
internal enum class ChipDownTarget { FirstCard, WallAction, Geometry }

/**
 * 分区行 DOWN 的声明式目标决策（纯函数，便于回归）：
 * 无卡片优先状态主按钮；有卡片且墙在顶部时落首卡；深滚动时首卡已被回收，交几何导航到视口内卡片。
 */
internal fun chipDownTarget(wallHasContent: Boolean, wallAtTop: Boolean): ChipDownTarget = when {
    !wallHasContent -> ChipDownTarget.WallAction
    wallAtTop -> ChipDownTarget.FirstCard
    else -> ChipDownTarget.Geometry
}

@Composable
internal fun ChipRow(
    sections: List<FeedSection>,
    selectedKey: String,
    onSelect: (String) -> Unit,
    onMore: () -> Unit,
    compact: Boolean,
    /** 当前选中 chip 的焦点入口：从顶栏往下、从内容墙往上都落到它身上。 */
    chipRequester: FocusRequester,
    /** 分区行按下：有卡片时进墙并落到该分区上次聚焦的卡（新分区默认第一张）。 */
    firstCardRequester: FocusRequester,
    /** 墙上没有卡片（加载 / 错误 / 空态）时，DOWN 落到状态主按钮（重试 / 去配置）。 */
    wallActionRequester: FocusRequester,
    /** 当前墙是否已有卡片：决定 DOWN 走卡片恢复还是状态主按钮。 */
    wallHasContent: Boolean,
    /** 墙是否停在顶部（index=0 首卡已挂载）；深滚时 DOWN 不指向已回收的首卡，交几何导航。 */
    wallAtTop: Boolean,
    /**
     * 无卡片（加载中/错误/空态）时按 DOWN：发出统一「进入内容墙」信号，作为状态主按钮 / 首卡
     * 晚挂载时的延迟落焦兜底。注意 DOWN 事件本身不被消费，已挂载的主按钮走声明式焦点桥即时聚焦。
     */
    onRequestEnterWall: () -> Unit,
    /** 分区行按上：回顶栏当前源。 */
    sourceRequester: FocusRequester,
    /** 某枚分区 chip 获得焦点：参数是分区 key（"更多"为空串），首页据此防抖即切。 */
    onChipFocus: (String) -> Unit,
    onZone: (HomeZone) -> Unit,
) {
    val pad = if (compact) 30.dp else WeftDimen.ScreenPadding
    // 这一行到底摆了哪几枚，由 [chipSlots] 说了算：渲染和焦点落点共用同一份列表。
    val shown = chipSlots(sections, selectedKey)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = pad, end = pad, top = 2.dp, bottom = 2.dp)
            // 分区行区域：chip 与「更多」任一枚持焦都算 Chip 层，BACK 统一回顶栏源行。
            .onFocusChanged { if (it.hasFocus) onZone(HomeZone.Chip) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val verticalBridge = Modifier
            .focusProperties {
                up = sourceRequester
                // DOWN 的声明式目标按「有无卡片 + 是否在顶部」决定；深处原位恢复由 onKeyEvent
                // 手动处理，这里只在没有可恢复 spot 时给框架一个确定落点：
                // - 无卡片：错误/空态主按钮（加载中尚未挂载时目标为空，框架回退几何 + entrySignal 兜底）；
                // - 有卡片且在顶部：精确落首卡；
                // - 有卡片但深滚：index=0 已被 LazyGrid 回收，firstCardRequester 是悬空目标，
                //   此时不覆盖 down，交给框架几何导航到视口内最近的可见卡。
                when (chipDownTarget(wallHasContent, wallAtTop)) {
                    ChipDownTarget.WallAction -> down = wallActionRequester
                    ChipDownTarget.FirstCard -> down = firstCardRequester
                    ChipDownTarget.Geometry -> Unit
                }
            }
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || event.key != Key.DirectionDown) {
                    return@onKeyEvent false
                }
                if (wallHasContent) {
                    // 只有恢复点确实还挂在当前墙上（认卡或认位置）时，才消费 DOWN 并异步恢复到深处卡。
                    // 否则（跨页返回后记忆被详情/播放页的焦点覆盖、卡片被「看过即隐藏」过滤或被
                    // 懒加载回收、从未在卡片上停留）一次注定无人认领的 requestRestore 会旁路声明式
                    // down 焦点桥，真机表现为「按 DOWN 没反应」，要再按一次 BACK 清掉记忆才恢复。
                    // 此时不消费事件，交给上面的 focusProperties.down=firstCardRequester 与框架几何
                    // 导航：首卡已挂载就精确落首卡，深处滚动位置由几何导航落到视口内最近的卡。
                    val spot = FocusMemory.spot
                    if (spot != null && FocusMemory.canRestoreSpot(spot)) {
                        // 只发恢复信号：目标卡的 LaunchedEffect 会在派发结束后自己 requestFocus，
                        // 不在按键回调里同步抢焦（同步 requestFocus 真机上可能"成功但焦点不动"）。
                        FocusMemory.requestRestore()
                        return@onKeyEvent true
                    }
                    // 用户已主动按 DOWN 接管：中止可能仍在进行的「返回原位」恢复，避免它稍后抢焦。
                    FocusMemory.cancelRestore()
                    return@onKeyEvent false
                }
                // 无卡（加载中 / 错误 / 空态）：只发统一「进入墙」信号，作为目标晚挂载时的延迟落焦
                // 兜底——加载中按钮和首卡都还没组合，声明式焦点桥此刻没有可聚焦目标。
                // 关键：这里【不消费】DOWN。错误 / 空态主按钮已挂载时，交给上面的声明式
                // focusProperties.down=wallActionRequester 由框架即时、确定地聚焦；若手动消费再异步
                // requestFocus，会旁路官方焦点桥，在慢源 / 真机「requestFocus 假成功」时序下表现为
                // 「按 DOWN 没反应 / 焦点乱跳」。信号在按钮晚挂载（加载失败 / 成功）后再补一次落焦。
                onRequestEnterWall()
                false
            }
        shown.forEach { section ->
            Pill(
                text = HomeTabs.labelOf(section),
                selected = section.key == selectedKey,
                onClick = { onSelect(section.key) },
                tier = PillTier.Chip,
                keyModifier = verticalBridge,
                focusRequester = if (section.key == selectedKey) chipRequester else null,
                // 区域上报已上移到 ChipRow 容器；这里只保留"焦点即切分区"的防抖逻辑。
                onFocus = { onChipFocus(section.key) },
            )
        }
        // 只有「一屏放不下、还有分区藏在面板里」时才给「更多」。
        // PeerTube 这类只有三个榜单的源，再摆一个「更多」点进去是同一批内容，属于假入口。
        // 阈值与 chipSlots 的常显数量共用 CHIP_VISIBLE，渲染和收纳口径始终一致。
        if (sections.size > CHIP_VISIBLE) {
            Pill(
                text = "更多",
                selected = false,
                icon = Icons.Rounded.GridView,
                onClick = onMore,
                tier = PillTier.Chip,
                keyModifier = verticalBridge,
            )
        }
    }
}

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
 * 必须只留一份：渲染和焦点落点共用它，索引才对得上。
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



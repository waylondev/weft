package dev.waylon.weft.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.unit.dp
import dev.waylon.weft.core.model.FeedSection
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tv.edgeFadeRight

@Composable
internal fun HomeTopBar(
    topTab: Int,
    onTab: (Int) -> Unit,
    onSearch: () -> Unit,
    compact: Boolean,
    /** 往下去哪：由首页决定（有源选择就去源选择，否则直接去分区行）。 */
    onExitDown: (() -> Boolean)? = null,
    /** 选中页签的焦点入口：下面几行往上回到它。 */
    requester: FocusRequester? = null,
    /**
     * 源选择。
     *
     * 85 寸真机走查：页签一行、源一行、分区一行，三行 chip 把内容墙压掉了整整一排。
     * 源和页签都是"看哪个"这一级（哪个站 / 哪个首页），并到同一行不违背分层；
     * 分区仍然是单独一行——把源和分区塞进一行才是真的混语义（之前就被这么投诉过）。
     */
    sources: List<Pair<String, String>> = emptyList(),
    activeSource: String = "",
    onSelectSource: (String) -> Unit = {},
    /** 当前源那枚胶囊的焦点入口：从页签往右/往下都落到它身上。 */
    sourceRequester: FocusRequester? = null,
    sourceOnExitUp: (() -> Boolean)? = null,
    sourceOnExitDown: (() -> Boolean)? = null,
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
            .padding(start = pad, end = pad, top = if (compact) 10.dp else 16.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Pill(
            text = "推荐",
            selected = topTab == 0,
            onClick = { onTab(0) },
            focusRequester = if (topTab == 0) requester else null,
        )
        Pill(
            text = "热门",
            selected = topTab == 1,
            onClick = { onTab(1) },
            focusRequester = if (topTab == 1) requester else null,
        )
        // 源选择只在接了不止一个源时出现（是否出现由首页判断，条件只有一处）
        if (sources.size >= 2) {
            Box(
                Modifier
                    .padding(horizontal = 4.dp)
                    .width(1.dp)
                    .height(20.dp)
                    .background(WeftColors.Outline),
            )
            Row(
                modifier = Modifier
                    .then(bridges(sourceOnExitUp, sourceOnExitDown))
                    .edgeFadeRight(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                sources.forEach { (id, name) ->
                    Pill(
                        text = name,
                        selected = id == activeSource,
                        onClick = { onSelectSource(id) },
                        small = true,
                        focusRequester = if (id == activeSource) sourceRequester else null,
                    )
                }
            }
        }
        Spacer(Modifier.weight(1f))
        Pill(
            text = "搜索",
            selected = false,
            icon = Icons.Rounded.Search,
            onClick = onSearch,
        )
    }
}

/**
 * 「热门」的分区选择：横排 chip，选中一项就换下面这一屏内容。
 *
 * 分区表按接口能力全部接上了（B 站排行接口认得的 rid 都开成了 chip），一共二十来个。
 * 全铺在一行里不是不能滚，是"每次扫一遍"的成本太高，所以一行只放 [CHIP_VISIBLE] 枚
 * （运营顺序的前 [CHIP_VISIBLE] 个就是最常看的那些），末尾固定一枚「全部分区」，
 * 点开后当前源的分区一屏列全——既没丢任何一个分区，日常也不用扫长队。
 */
@Composable
internal fun ChipRow(
    sections: List<FeedSection>,
    selectedKey: String,
    onSelect: (String) -> Unit,
    onMore: () -> Unit,
    compact: Boolean,
    /** 选中那枚 chip 的焦点入口：从源行往下一按、从内容墙往上一按都落到它身上。 */
    requester: FocusRequester? = null,
    onExitUp: (() -> Boolean)? = null,
    onExitDown: (() -> Boolean)? = null,
) {
    val pad = if (compact) 30.dp else WeftDimen.ScreenPadding
    val listState = rememberLazyListState()
    val rest = sections.drop(CHIP_VISIBLE)
    // 选到折叠区里的分区时，把它临时顶到前面替换最后一枚：否则用户看不到自己选的是哪个。
    val extra = rest.firstOrNull { it.key == selectedKey }
    val shown = if (extra != null) sections.take(CHIP_VISIBLE - 1) + extra else sections.take(CHIP_VISIBLE)
    // 选中项要始终在可视区里，不然用户选完看不到自己选的是哪个。
    LaunchedEffect(selectedKey, sections.size) {
        val index = shown.indexOfFirst { it.key == selectedKey }
        if (index >= 0) runCatching { listState.animateScrollToItem(index) }
    }
    LazyRow(
        state = listState,
        contentPadding = PaddingValues(horizontal = pad, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .then(bridges(onExitUp, onExitDown))
            .edgeFadeRight(),
    ) {
        items(shown, key = { it.key }) { section ->
            Pill(
                text = HomeTabs.labelOf(section),
                selected = section.key == selectedKey,
                onClick = { onSelect(section.key) },
                small = true,
                focusRequester = if (section.key == selectedKey) requester else null,
            )
        }
        // 面板入口常驻：投影时"放得下几枚"由标签实际长度决定，不由枚数决定
        // （A 站十来个频道名比 B 站长得多，十二枚就出屏）。写成"有折叠才出现"，
        // 那个源的最后几枚就被永久切在屏幕外、只能横滚去猜——所以入口不跟数量走，一直在。
        item(key = "more") {
            Pill(
                text = "全部分区",
                selected = extra != null,
                onClick = onMore,
                small = true,
            )
        }
    }
}

/** 把「上下按了去哪」接成方向键桥：没接目标就是 null，不接就完全保持系统几何搜索。 */
internal fun bridges(up: (() -> Boolean)?, down: (() -> Boolean)?): Modifier = Modifier
    .then(if (up == null) Modifier else Modifier.crossFocus(Key.DirectionUp) { up() })
    .then(if (down == null) Modifier else Modifier.crossFocus(Key.DirectionDown) { down() })

/**
 * chip 行常显几枚。
 *
 * 这个数不是"看着差不多"，是按最长的那个源量出来的：B 站标签两三个字，A 站有
 * "新鲜事&正能量""电影杂谈"这种长名，同一行里后者能多占一倍宽。十枚 + 末尾「全部分区」
 * 两种源都正好放得下，剩下的进面板——面板一屏列全，多一步也不至于要横向扫。
 */
private const val CHIP_VISIBLE = 10

/**
 * 一屏内容墙。
 *
 * 全是同一种卡（竖版海报）铺成网格：这一屏只回答"这个分区里有什么"，
 * 不再混排行/直播/演示三种卡型——混排的代价是用户每换一行都要重新认一遍卡片长什么样。
 */

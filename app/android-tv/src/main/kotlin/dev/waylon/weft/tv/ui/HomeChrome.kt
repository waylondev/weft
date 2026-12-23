package dev.waylon.weft.tv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.unit.dp
import dev.waylon.weft.core.model.FeedSection
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tv.edgeFadeRight

@Composable
internal fun HomeTopBar(
    topTab: Int,
    onTab: (Int) -> Unit,
    onSearch: () -> Unit,
    compact: Boolean,
) {
    val pad = if (compact) 30.dp else WeftDimen.ScreenPadding
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = pad, end = pad, top = if (compact) 10.dp else 16.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Pill(text = "推荐", selected = topTab == 0, onClick = { onTab(0) })
        Pill(text = "热门", selected = topTab == 1, onClick = { onTab(1) })
        Spacer(Modifier.weight(1f))
        Pill(
            text = "搜索",
            selected = false,
            icon = Icons.Rounded.Search,
            onClick = onSearch,
        )
    }
}

/** 「热门」的分区选择：横排 chip，选中一项就换下面这一屏内容。 */
@Composable
internal fun ChipRow(
    sections: List<FeedSection>,
    selectedKey: String,
    onSelect: (String) -> Unit,
    compact: Boolean,
) {
    val pad = if (compact) 30.dp else WeftDimen.ScreenPadding
    val listState = rememberLazyListState()
    // 选中项要始终在可视区里：分区多的时候（B 站自带 8 个），不然用户选完看不到自己选的是哪个。
    LaunchedEffect(selectedKey, sections.size) {
        val index = sections.indexOfFirst { it.key == selectedKey }
        if (index >= 0) runCatching { listState.animateScrollToItem(index) }
    }
    LazyRow(
        state = listState,
        contentPadding = PaddingValues(horizontal = pad, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .edgeFadeRight(),
    ) {
        items(sections, key = { it.key }) { section ->
            Pill(
                text = HomeTabs.labelOf(section),
                selected = section.key == selectedKey,
                onClick = { onSelect(section.key) },
                small = true,
            )
        }
    }
}

/**
 * 一屏内容墙。
 *
 * 全是同一种卡（竖版海报）铺成网格：这一屏只回答"这个分区里有什么"，
 * 不再混排行/直播/演示三种卡型——混排的代价是用户每换一行都要重新认一遍卡片长什么样。
 */

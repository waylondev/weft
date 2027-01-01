package dev.waylon.weft.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Whatshot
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.EmptyPane
import dev.waylon.weft.ui.tv.FocusableSurface
import dev.waylon.weft.ui.tv.KeywordChip
import dev.waylon.weft.ui.tv.SectionManageActions
import dev.waylon.weft.ui.tv.rememberDeleteFocus

/**
 * 搜索空态发现区：只放两类「不用打字」的词入口——最近搜索 + 当前站热搜榜。
 *
 * 不铺热门海报：海报和热搜在表达同一件事（大家在看什么），并排出现是重复信息，
 * 还会把空态撑成左右两栏、窄栏里的热搜被挤成一条长列。这里让热搜按宽度铺成
 * 一到两列名次行，大屏宽度用满，结构只有「最近」「热搜」两层。
 *
 * 焦点闭环：输入框 ↓ 落第一个词；第一个词按 ↑ 回搜索框；列内上下、两列间左右
 * 交给 Compose 几何遍历（这里没有 Lazy 嵌套，遍历是连续的）。
 */
@Composable
internal fun DiscoveryPane(
    recent: List<String>,
    hot: List<String>,
    hotLoading: Boolean,
    onPick: (String) -> Unit,
    onClearRecent: () -> Unit,
    onRemoveRecent: (String) -> Unit,
    recentFocus: FocusRequester,
    hotFocus: FocusRequester,
    onUpToInput: () -> Unit,
) {
    if (recent.isEmpty() && hot.isEmpty() && !hotLoading) {
        EmptyPane(
            title = "输入关键词开始搜索",
            hint = "可搜片名、UP 主或频道；最近搜索会保存在这里。",
        )
        return
    }

    // 最近搜索管理：与收藏 / 缓存 / 历史同一套「管理 → 点词删除」，清空仍走两步确认。
    var managing by remember { mutableStateOf(false) }
    val deleteFocus = rememberDeleteFocus(recent, { it }) { index, _ ->
        // 第一个词同时是进页面的焦点锚点，复用外部 recentFocus，避免两个 requester 抢同一节点。
        if (index == 0) recentFocus else null
    }
    BackHandler(enabled = managing) { managing = false }
    LaunchedEffect(recent.isEmpty()) {
        if (recent.isEmpty()) managing = false
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        if (recent.isNotEmpty()) {
            DiscoveryHeader(title = "最近搜索") {
                SectionManageActions(
                    clearText = "清空",
                    armedText = "再按一次确认清空",
                    onClear = onClearRecent,
                    managing = managing,
                    onToggleManage = { managing = !managing },
                )
            }
            if (managing) {
                Spacer(Modifier.height(10.dp))
                Text(
                    "按确认键删除",
                    style = WeftType.Body,
                    color = WeftColors.TextSecondary,
                )
            }
            Spacer(Modifier.height(14.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                recent.take(8).forEachIndexed { index, keyword ->
                    KeywordChip(
                        text = keyword,
                        icon = Icons.Rounded.History,
                        danger = managing,
                        onClick = {
                            if (managing) {
                                deleteFocus.requestRestore(index)
                                onRemoveRecent(keyword)
                            } else {
                                onPick(keyword)
                            }
                        },
                        focusRequester = deleteFocus.requesters[keyword],
                        modifier = if (index == 0) Modifier.upToInput(onUpToInput) else Modifier,
                    )
                }
            }
            Spacer(Modifier.height(28.dp))
        }

        if (hot.isNotEmpty()) {
            // 只展示前 12 条：两列各 6 条，横屏一屏能看全，再多就要滚，反而像没做完。
            val shown = hot.take(12)
            DiscoveryHeader(title = "大家都在搜")
            Spacer(Modifier.height(14.dp))
            HotRanking(
                hot = shown,
                hotFocus = hotFocus,
                onUpToInput = onUpToInput,
                onPick = onPick,
            )
        } else if (hotLoading) {
            Text("正在取热搜…", style = WeftType.Body, color = WeftColors.TextDisabled)
        }
        Spacer(Modifier.height(24.dp))
    }
}

/**
 * 热搜名次榜：宽屏两列、窄屏一列。
 *
 * 名次按「行」连续（左 1 右 2、下一行左 3 右 4…），而不是先填满左列再填右列：
 * 后者在首屏被最近搜索挤占高度、左列底部名次折到屏外时，右列却从更后的名次开始，
 * 看起来像「缺了一个号」，遥控器左右也会跨列大跳。按行配对后编号连续、焦点逐行移动。
 */
@Composable
private fun HotRanking(
    hot: List<String>,
    hotFocus: FocusRequester,
    onUpToInput: () -> Unit,
    onPick: (String) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (maxWidth >= 620.dp) 2 else 1
        val rows = hotRankRows(hot, columns)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            rows.forEachIndexed { rowIndex, row ->
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    row.forEachIndexed { colIndex, (rank, keyword) ->
                        HotKeywordRow(
                            rank = rank,
                            keyword = keyword,
                            onClick = { onPick(keyword) },
                            focusRequester = if (rowIndex == 0 && colIndex == 0) hotFocus else null,
                            onUp = if (rowIndex == 0 && colIndex == 0) onUpToInput else null,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    // 宽屏奇数条：末行只剩一个词，补等宽空位，避免它只占左半、与上一行错位。
                    if (columns == 2 && row.size == 1) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

/**
 * 把热搜词按 [columns] 切成行，并给每个词分配从 1 开始、逐行连续的名次。
 * 返回每行的 `(名次, 关键词)`；抽成纯函数，单测锁住「编号连续、按行配对」，
 * 防止以后被改回先填满一列的排法。
 */
internal fun hotRankRows(hot: List<String>, columns: Int): List<List<Pair<Int, String>>> =
    hot.chunked(columns).mapIndexed { rowIndex, row ->
        row.mapIndexed { colIndex, keyword ->
            (rowIndex * columns + colIndex + 1) to keyword
        }
    }

/** 第一个词按上回搜索框：给词区顶部一个确定的出口，避免焦点停在榜单第一行出不来。 */
private fun Modifier.upToInput(onUp: () -> Unit): Modifier = this.onPreviewKeyEvent { event ->
    if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionUp) {
        onUp()
        true
    } else {
        false
    }
}

/**
 * 发现区的小标题：和首页的 [SectionHeader] 形制一致，但多一个尾部插槽（用来放「清空」），
 * 所以单独一个函数而不是把首页那个改成可选参数——首页用不到尾巴，不该背这个参数。
 */
@Composable
internal fun DiscoveryHeader(
    title: String,
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        // 左侧一段 3dp 的强调竖线，让分区标题在深色背景上有位置感
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(18.dp)
                .background(WeftColors.Accent, RoundedCornerShape(2.dp)),
        )
        Spacer(Modifier.width(10.dp))
        Text(title, style = WeftType.Headline.copy(fontSize = 22.sp), color = WeftColors.TextPrimary)
        // 尾部操作紧跟标题，不用 weight 推到行尾：否则它会停在很宽的右缘，
        // 和远处的内容标题处在同一基线，看起来像别的分区的操作（真机反馈归属歧义）。
        if (trailing != null) {
            Spacer(Modifier.width(12.dp))
            trailing()
        }
    }
}

/** 热榜一行：名次 + 关键词。前三名用强调色，其余是低对比的序号。 */
@Composable
internal fun HotKeywordRow(
    rank: Int,
    keyword: String,
    onClick: () -> Unit,
    focusRequester: FocusRequester? = null,
    onUp: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val accent = rank <= 3
    FocusableSurface(
        onClick = onClick,
        modifier = modifier
            .then(if (onUp != null) Modifier.upToInput(onUp) else Modifier)
            .fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        glow = false,
        focusRequester = focusRequester,
        focusBorderColor = WeftColors.Accent,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = rank.toString().padStart(2, '0'),
                style = WeftType.Mono.copy(fontSize = 15.sp),
                color = if (accent) WeftColors.Accent else WeftColors.TextDisabled,
                modifier = Modifier.width(38.dp),
            )
            Icon(
                imageVector = Icons.Rounded.Whatshot,
                contentDescription = null,
                tint = if (accent) WeftColors.Accent.copy(alpha = 0.7f) else WeftColors.TextDisabled,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = keyword,
                style = WeftType.Body.copy(fontSize = 16.sp),
                color = WeftColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

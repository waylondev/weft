package dev.waylon.weft.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Whatshot
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.ButtonTone
import dev.waylon.weft.ui.tv.EmptyPane
import dev.waylon.weft.ui.tv.FocusableSurface
import dev.waylon.weft.ui.tv.KeywordChip
import dev.waylon.weft.ui.tv.MetaChip
import dev.waylon.weft.ui.tv.WeftButton

/**
 * 空态发现区：最近搜索 + 热搜。
 *
 * 两段都用 LazyRow：热词长度差很多（「原神」和「2024年最值得看的纪录片」），
 * 换行成网格会高低不齐，横向一条更整齐，也符合遥控器左右移动的方向键习惯。
 */
@Composable
internal fun DiscoveryPane(
    recent: List<String>,
    hot: List<String>,
    hotLoading: Boolean,
    onPick: (String) -> Unit,
    onClearRecent: () -> Unit,
    recentFocus: FocusRequester,
    hotFocus: FocusRequester,
) {
    if (recent.isEmpty() && hot.isEmpty() && !hotLoading) {
        EmptyPane(
            title = "输入关键词开始搜索",
            hint = "支持按片名、UP 主、频道名搜索；结果是各源合并去重后的列表。搜过的词会留在这里，下次一按就到。",
        )
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        if (recent.isNotEmpty()) {
            DiscoveryHeader(title = "最近搜索", count = recent.size) {
                WeftButton(
                    text = "清空",
                    onClick = onClearRecent,
                    tone = ButtonTone.Ghost,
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
                        onClick = { onPick(keyword) },
                        focusRequester = if (index == 0) recentFocus else null,
                    )
                }
            }
            Spacer(Modifier.height(34.dp))
        }

        if (hot.isNotEmpty()) {
            DiscoveryHeader(title = "大家都在搜", count = hot.size)
            Spacer(Modifier.height(14.dp))
            // 热榜用「带名次的双列列表」而不是横向胶囊：
            // 热词长短差很多，胶囊一排排下去右边缘永远是被切断的；名次本身也是信息，
            // 双列一屏能放下前十，遥控器只需上下移动，比一直按右更好用。
            val perColumn = 5
            val columns = hot.take(perColumn * 2).chunked(perColumn)
            Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                columns.forEachIndexed { columnIndex, column ->
                    Column(Modifier.weight(1f)) {
                        column.forEachIndexed { rowIndex, keyword ->
                            val rank = columnIndex * perColumn + rowIndex + 1
                            HotKeywordRow(
                                rank = rank,
                                keyword = keyword,
                                onClick = { onPick(keyword) },
                                focusRequester = if (rank == 1) hotFocus else null,
                            )
                            if (rowIndex != column.lastIndex) Spacer(Modifier.height(6.dp))
                        }
                    }
                }
            }
        } else if (hotLoading) {
            Text("正在取热搜…", style = WeftType.Body, color = WeftColors.TextDisabled)
        }
        Spacer(Modifier.height(40.dp))
    }
}

/**
 * 发现区的小标题：和首页的 [SectionHeader] 形制一致，但多一个尾部插槽（用来放「清空」），
 * 所以单独一个函数而不是把首页那个改成可选参数——首页用不到尾巴，不该背这个参数。
 */
@Composable
internal fun DiscoveryHeader(
    title: String,
    count: Int? = null,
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
        if (count != null) {
            Spacer(Modifier.width(10.dp))
            MetaChip(text = "$count 条")
        }
        if (trailing != null) {
            Spacer(Modifier.weight(1f))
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
) {
    val accent = rank <= 3
    FocusableSurface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        glow = false,
        focusRequester = focusRequester,
        focusBorderColor = WeftColors.Accent,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 11.dp),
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

/**
 * 分区候选：只放最常用的几个，全部走 B 站 tids。
 *
 * 一行排得下就够——多一行就要多 56dp，面板会顶到屏幕边。
 * 见过太多电视应用把筛选项铺成八宫格，结果是"能用但每次都要找"。
 *
 * 不放番剧（rid 13）：番剧走的是 bangumi 那套接口，搜索能给结果，
 * 点进去却没有可播放的地址，等于摆一个点不通的入口。
 */
internal val CATEGORY_CHOICES: List<Pair<Int?, String>> = listOf(
    null to "全部分区",
    1 to "动画",
    4 to "游戏",
    36 to "知识",
    181 to "影视",
)

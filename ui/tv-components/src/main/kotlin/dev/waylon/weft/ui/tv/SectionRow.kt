package dev.waylon.weft.ui.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType

/**
 * 只有「混源」的一行才值得给每张卡挂角标。
 * 整行都来自哔哩哔哩时，每张封面左上角都压一个灰色「B站」，读起来只剩噪音。
 */
fun shouldShowBadges(items: List<MediaItem>): Boolean =
    items.mapNotNull { it.badge?.trim()?.takeIf(String::isNotEmpty) }.distinct().size > 1

/**
 * 首页一行。行标题用薄荷短竖线做锚点，右侧带条数，
 * 卡片间距刻意做大：电视上信息密度低一点更好读。
 */
@Composable
fun SectionRow(
    title: String,
    items: List<MediaItem>,
    onItemClick: (MediaItem) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    listState: LazyListState,
    wide: Boolean = false,
    /** 滑到尾部时回调：外层据此续页，用户一直往右按也一直有内容。 */
    onReachEnd: (() -> Unit)? = null,
    /** 首页要把焦点从上面那张大图「按 ↓」直接送进第一张卡时用得上。 */
    firstCardRequester: FocusRequester? = null,
) {
    if (items.isEmpty()) return

    if (onReachEnd != null) {
        LaunchedEffect(listState, items.size) {
            snapshotFlow {
                val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                last to listState.layoutInfo.totalItemsCount
            }.collect { (last, total) ->
                // 提前 4 张就要下一批：等真滑到最后一张才要，用户会看到空白等待。
                if (total > 0 && last >= total - 4) onReachEnd()
            }
        }
    }

    Column(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .width(3.dp)
                    .height(20.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(
                        Brush.verticalGradient(listOf(WeftColors.Accent, WeftColors.AccentDeep)),
                    ),
            )
            Spacer(Modifier.width(12.dp))
            Text(text = title, style = WeftType.Title, color = WeftColors.TextPrimary)
            Spacer(Modifier.width(10.dp))
            // 裸数字（"16"）在标题右边看着像编号，加个单位才是"这一行有 16 条"
            Text(
                text = "${items.size} 条",
                style = WeftType.Mono.copy(fontSize = 11.sp, letterSpacing = 1.sp),
                color = WeftColors.TextDisabled,
            )
            subtitle?.let {
                Spacer(Modifier.width(12.dp))
                Text(text = it, style = WeftType.Mono, color = WeftColors.TextSecondary)
            }
        }
        Spacer(Modifier.height(18.dp))
        val showBadges = shouldShowBadges(items)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // 一行放几张由「这一段有多宽」决定，而不是写死卡片宽度：
            // 同一个 APK 要在 960dp 的电视盒子、1280dp 的 4K 电视和 800dp 的手机横屏上都成立。
            // 末尾故意留 0.4 张的余量——半张卡露在边上，用户才知道往右还有内容。
            val gap = WeftDimen.CardGap
            val posterColumns = when {
                maxWidth >= 1000.dp -> 6.4f
                maxWidth >= 620.dp -> 5.4f
                else -> 4.4f
            }
            val posterWidth = ((maxWidth - gap * (posterColumns - 1)) / posterColumns)
                .coerceIn(104.dp, 232.dp)
            // 直播/播单那类 16:9 宽卡：一屏 3 张 + 半张，正好是电视上「看一眼就知道在播什么」的量
            val wideColumns = 3.4f
            val wideHeight = (((maxWidth - gap * (wideColumns - 1)) / wideColumns) * 0.5625f)
                .coerceIn(96.dp, 200.dp)
            LazyRow(
                state = listState,
                modifier = Modifier.edgeFadeRight(),
                horizontalArrangement = Arrangement.spacedBy(gap),
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
            ) {
                itemsIndexed(items, key = { _, item -> item.id.toString() }) { index, item ->
                    val requester = if (index == 0) firstCardRequester else null
                    // 每张卡都报名当焦点入口：手指滚过之后按方向键，谁先被组合出来谁接住焦点。
                    // 只给"第一行第一张"报名的话，那一行滚出屏幕后已经被回收，没人能接——
                    // 结果就是列表在滚、底下一个描边都不出现。
                    val entry = true
                    if (wide) {
                        WideCard(
                            item = item,
                            onClick = { onItemClick(item) },
                            focusRequester = requester,
                            entryFocus = entry,
                            height = wideHeight,
                        )
                    } else {
                        PosterCard(
                            item = item,
                            onClick = { onItemClick(item) },
                            showBadge = showBadges,
                            focusRequester = requester,
                            entryFocus = entry,
                            width = posterWidth,
                        )
                    }
                }
            }
        }
    }
}

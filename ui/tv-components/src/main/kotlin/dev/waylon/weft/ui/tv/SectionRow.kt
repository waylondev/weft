package dev.waylon.weft.ui.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
) {
    if (items.isEmpty()) return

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
            Text(
                text = items.size.toString().padStart(2, '0'),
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
        LazyRow(
            state = listState,
            modifier = Modifier.edgeFadeRight(),
            horizontalArrangement = Arrangement.spacedBy(WeftDimen.CardGap),
            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
        ) {
            items(items, key = { it.id.toString() }) { item ->
                if (wide) {
                    WideCard(item = item, onClick = { onItemClick(item) })
                } else {
                    PosterCard(item = item, onClick = { onItemClick(item) }, showBadge = showBadges)
                }
            }
        }
    }
}

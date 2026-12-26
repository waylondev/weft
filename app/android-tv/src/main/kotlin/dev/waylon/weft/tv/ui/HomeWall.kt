package dev.waylon.weft.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.ButtonTone
import dev.waylon.weft.ui.tv.HistoryCard
import dev.waylon.weft.ui.tv.WeftButton
import dev.waylon.weft.ui.tv.edgeFadeRight

@Composable
internal fun ContinueWatchingRow(
    items: List<MediaItem>,
    onResume: (MediaItem) -> Unit,
    entryRequester: FocusRequester? = null,
    /** 往下一按要走哪：这行是横向列表，焦点搜索自己下不去。返回 false 表示没接住。 */
    onExitDown: (() -> Boolean)? = null,
) {
    val listState = rememberLazyListState()
    Column {
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "继续观看",
                style = WeftType.Title,
                color = WeftColors.TextPrimary,
                maxLines = 1,
                softWrap = false,
            )
            Spacer(Modifier.width(14.dp))
            Text(
                text = "${items.size} 条",
                style = WeftType.Mono.copy(fontSize = 12.sp, letterSpacing = 1.sp),
                color = WeftColors.TextSecondary,
            )
        }
        Spacer(Modifier.height(10.dp))
        LazyRow(
            state = listState,
            horizontalArrangement = Arrangement.spacedBy(WeftDimen.CardGap),
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 1200.dp)
                .edgeFadeRight()
                .then(
                    if (onExitDown == null) {
                        Modifier
                    } else {
                        Modifier.onKeyEvent { event ->
                            event.type == KeyEventType.KeyDown &&
                                event.key == Key.DirectionDown &&
                                onExitDown()
                        }
                    },
                ),
        ) {
            items(items.size, key = { items[it].id.toString() }) { index ->
                val item = items[index]
                val modifier = if (index == 0 && entryRequester != null) {
                    Modifier.focusRequester(entryRequester)
                } else {
                    Modifier
                }
                HistoryCard(
                    item = item,
                    onClick = { onResume(item) },
                    modifier = modifier,
                )
            }
        }
        Spacer(Modifier.height(6.dp))
    }
}

/**
 * 源级健康提示。
 *
 * 多源聚合最容易骗人的地方：某个源超时了，它那一块内容就静默消失，
 * 用户以为"这个源里就这么点内容"，实际是没拿到。
 * 这里只交代"谁没来"和给一个重试，不弹红框、不盖内容。
 */
@Composable
internal fun SourceHealthBar(
    names: List<String>,
    onRetry: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(6.dp)
                .height(6.dp)
                .background(WeftColors.Amber, CircleShape),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = "${names.joinToString("、")} 这次没响应，其他源的内容照常显示",
            style = WeftType.Label,
            color = WeftColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Spacer(Modifier.width(14.dp))
        WeftButton(
            text = "重试",
            onClick = onRetry,
            tone = ButtonTone.Ghost,
        )
    }
}

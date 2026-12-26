package dev.waylon.weft.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.waylon.weft.core.model.Counts
import dev.waylon.weft.core.model.MediaComment
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.AmbientBackdrop
import dev.waylon.weft.ui.tv.FocusOnReady
import dev.waylon.weft.ui.tv.ButtonTone
import dev.waylon.weft.ui.tv.ErrorPane
import dev.waylon.weft.ui.tv.FocusableSurface
import dev.waylon.weft.ui.tv.LoadingPane
import dev.waylon.weft.ui.tv.PosterArt
import dev.waylon.weft.ui.tv.WeftButton

/**
 * 评论区。
 *
 * 电视端的评论页不是"信息流"，是"读几条最值得看的"：
 * - 只按热度排，不做倒序与楼层钻取；
 * - 一条评论最多 4 行，超出折叠——三米外没人读长文；
 * - 翻页靠一个按钮，不靠无限滚动（遥控器按到底比翻页更累）。
 */
@Composable
fun CommentsScreen(
    vm: CommentsViewModel,
    title: String,
    onBack: () -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val backFocus = remember { FocusRequester() }
    // 首次进入把焦点给「返回」，避免遥控器方向键落在看不见的地方
    FocusOnReady(requester = backFocus, key = Unit)

    // 滚到接近底部就自动续一页：手机上没人愿意为了"再看一批"把手指挪到底部按钮上，
    // 电视端方向键一路按到底部按钮更是折磨。按钮保留，作为自动加载失败时的手动兜底。
    LaunchedEffect(listState) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .collect { last ->
                val snapshot = vm.state.value
                if (snapshot.canLoadMore && last >= snapshot.items.size - 3) vm.loadMore()
            }
    }

    AmbientBackdrop(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(horizontal = WeftDimen.ScreenPadding)) {
            Spacer(Modifier.height(40.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                WeftButton(
                    text = "返回",
                    icon = Icons.Rounded.ArrowBack,
                    tone = ButtonTone.Ghost,
                    onClick = onBack,
                    focusRequester = backFocus,
                )
                Spacer(Modifier.width(20.dp))
                Column {
                    Text(
                        text = "评论",
                        style = WeftType.Headline,
                        color = WeftColors.TextPrimary,
                    )
                    // 标题已经是「评论」，副标题就别再重复一遍；有片名时带上片名，
                    // 让人一眼知道正在看哪条视频的评论。
                    val hasName = title.isNotBlank() && title != "评论"
                    val subtitle = when {
                        state.total > 0 && hasName -> "共 ${Counts.short(state.total.toLong())} 条 · $title"
                        state.total > 0 -> "共 ${Counts.short(state.total.toLong())} 条"
                        hasName -> title
                        else -> null
                    }
                    if (subtitle != null) {
                        Text(
                            text = subtitle,
                            style = WeftType.Label,
                            color = WeftColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Spacer(Modifier.height(24.dp))

            when {
                state.loading -> LoadingPane()

                state.error != null && state.items.isEmpty() -> Box(Modifier.fillMaxWidth()) {
                    ErrorPane(message = state.error.orEmpty(), onRetry = vm::load)
                }

                state.empty -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopStart) {
                    Text(
                        text = "这个源没有可显示的评论。",
                        style = WeftType.Body,
                        color = WeftColors.TextSecondary,
                    )
                }

                else -> LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 56.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    items(state.items, key = { it.id }) { comment ->
                        CommentCard(comment)
                    }
                    item {
                        Spacer(Modifier.height(12.dp))
                        if (state.canLoadMore) {
                            WeftButton(
                                text = if (state.loadingMore) "加载中…" else "再看一批",
                                onClick = vm::loadMore,
                            )
                        } else {
                            Text(
                                text = state.listEndLabel,
                                style = WeftType.Label,
                                color = WeftColors.TextDisabled,
                                modifier = Modifier.padding(vertical = 16.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 一条评论。
 *
 * 正文默认压到 4 行——热评经常是整段故事，让它铺开会把后面几条全挤出屏幕。
 * 但压掉之后必须能看全：以前这里 `onClick = { }`，卡片看着能按、按下去什么都没发生，
 * 长评论的结尾就永远读不到。现在确认键在"展开/收起"之间切换，
 * 被截断时还留一句「确认键看全文」，遥控器用户不用猜。
 */
@Composable
private fun CommentCard(comment: MediaComment) {
    var expanded by remember(comment.id) { mutableStateOf(false) }
    var truncated by remember(comment.id) { mutableStateOf(false) }
    FocusableSurface(
        onClick = { expanded = !expanded },
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(WeftDimen.RadiusCard),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(WeftColors.SurfaceGlass)
                .padding(horizontal = 22.dp, vertical = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            // 头像用渐变底 + 首字兜底：一张失败的头像不该留下一个黑洞
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(WeftColors.SurfaceHigh),
                contentAlignment = Alignment.Center,
            ) {
                PosterArt(
                    title = comment.author,
                    imageUrl = comment.avatarUrl,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = comment.author,
                        style = WeftType.Label.copy(fontSize = 16.sp),
                        color = WeftColors.Accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.width(16.dp))
                    Icon(
                        imageVector = Icons.Rounded.ThumbUp,
                        contentDescription = null,
                        tint = WeftColors.TextDisabled,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = Counts.short(comment.likes.toLong()),
                        style = WeftType.Label,
                        color = WeftColors.TextDisabled,
                    )
                    if (comment.replies > 0) {
                        Spacer(Modifier.width(14.dp))
                        Text(
                            text = "${comment.replies} 条回复",
                            style = WeftType.Label,
                            color = WeftColors.TextDisabled,
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = cleanCommentText(comment.text),
                    style = WeftType.Body,
                    color = WeftColors.TextPrimary,
                    maxLines = if (expanded) Int.MAX_VALUE else 4,
                    overflow = TextOverflow.Ellipsis,
                    onTextLayout = { if (it.hasVisualOverflow) truncated = true },
                )
                if (truncated) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = if (expanded) "确认键收起" else "确认键看全文",
                        style = WeftType.Label,
                        color = WeftColors.Accent,
                    )
                }
            }
        }
    }
}



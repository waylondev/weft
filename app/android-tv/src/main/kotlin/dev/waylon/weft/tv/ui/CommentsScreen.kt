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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import dev.waylon.weft.core.provider.CommentSort
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.AmbientBackdrop
import dev.waylon.weft.ui.tv.FocusOnReady
import dev.waylon.weft.ui.tv.ButtonTone
import dev.waylon.weft.ui.tv.loadMoreNearEnd
import dev.waylon.weft.ui.tv.ErrorPane
import dev.waylon.weft.ui.tv.ExpandableText
import dev.waylon.weft.ui.tv.FocusableSurface
import dev.waylon.weft.ui.tv.KeywordChip
import dev.waylon.weft.ui.tv.LoadingPane
import dev.waylon.weft.ui.tv.PosterArt
import dev.waylon.weft.ui.tv.WeftButton

/**
 * 评论区。
 *
 * 电视端的评论页不是"信息流"，是"读几条最值得看的"：
 * - 两档排序（热门 / 最新），不做楼层钻取；
 * - 一条评论最多 4 行，超出折叠——三米外没人读长文；
 * - 续页靠滑到底自动来（跟首页、搜索结果、我的库同一个判据），不摆按钮。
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

    // 滚到接近底部就自动续一页：判据跟首页、搜索结果、我的库同一个（[loadMoreNearEnd]）。
    // 不再摆「再看一批」按钮——同一件事在五个页面有五种做法，用户记不住。
    listState.loadMoreNearEnd(enabled = state.canLoadMore, onLoadMore = vm::loadMore)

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
            // 两档排序：热门看"大家认可什么"，最新看"现在大家在说什么"。
            // 换档等于换一条列表，从头取（vm.select 负责重置），排序状态跟着页面走。
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                KeywordChip(
                    text = "热门",
                    onClick = { vm.select(CommentSort.Hot) },
                    forceFocused = state.sort == CommentSort.Hot,
                )
                KeywordChip(
                    text = "最新",
                    onClick = { vm.select(CommentSort.Newest) },
                    forceFocused = state.sort == CommentSort.Newest,
                )
            }
            Spacer(Modifier.height(20.dp))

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
                        val footer = when {
                            state.loadingMore -> "正在加载更多…"
                            state.canLoadMore -> ""
                            else -> state.listEndLabel
                        }
                        if (footer.isNotEmpty()) {
                            Text(
                                text = footer,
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
 * 但压掉之后必须能看全：整张卡片就是一个焦点，确认键在"展开/收起"之间切换，
 * 被截断时 [ExpandableText] 会补一句「确认键看全文」，遥控器用户不用猜。
 */
@Composable
private fun CommentCard(comment: MediaComment) {
    var expanded by remember(comment.id) { mutableStateOf(false) }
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
                ExpandableText(
                    text = cleanCommentText(comment.text),
                    expanded = expanded,
                    style = WeftType.Body,
                    color = WeftColors.TextPrimary,
                )
            }
        }
    }
}



package dev.waylon.weft.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Comment
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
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
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import dev.waylon.weft.core.model.Episode
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.AmbientBackdrop
import dev.waylon.weft.ui.tv.ButtonTone
import dev.waylon.weft.ui.tv.EntryFocusWhenReady
import dev.waylon.weft.ui.tv.ErrorPane
import dev.waylon.weft.ui.tv.ExpandableText
import dev.waylon.weft.ui.tv.FocusableSurface
import dev.waylon.weft.ui.tv.LoadingPane
import dev.waylon.weft.ui.tv.MetaChip
import dev.waylon.weft.ui.tv.PosterArt
import dev.waylon.weft.ui.tv.PosterCard
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyRow
import dev.waylon.weft.tv.download.DownloadEntry
import dev.waylon.weft.ui.tv.WeftButton

/** 动作回话显示多久。跟播放页 HUD 用同一档节奏（1.4s 太短，读不完一行话）。 */
private const val NOTICE_MS = 2600L

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DetailScreen(
    vm: DetailViewModel,
    onPlay: (Episode?) -> Unit,
    onOpenComments: (String) -> Unit = {},
    onOpenRelated: (MediaItem) -> Unit = {},
    onBack: () -> Unit = {},
) {
    val state by vm.state.collectAsStateWithLifecycle()
    // 缓存进度只在这一页显示，直接从仓库订阅，不额外在 ViewModel 里再抄一份状态
    val downloads by vm.offline.collectAsStateWithLifecycle()
    // 「播放」就是这一页的焦点入口：交给全仓统一的入口机制（FocusMemory），
    // 不再用 FocusOnReady 那条老路。以前两条机制同时生效——换页时根节点反复
    // clearFocus(force) + 请求入口，而详情页没有登记入口，于是白跑满 11 轮、
    // 还顺手把 FocusOnReady 刚抢到的焦点清掉。

    AmbientBackdrop(Modifier.fillMaxSize()) {
        val detail = state.detail
        // 详情接口要几百毫秒到几秒，进来时页面上还没有「播放」这个入口。
        // 内容一到位就补发一次落点信号，播放按钮按统一的入口机制接住焦点——
        // 否则进页面只有自绘的假高亮，第一次按确认键没人认领。
        EntryFocusWhenReady(detail != null)
        when {
            state.loading -> LoadingPane()

            detail == null -> Box(Modifier.padding(WeftDimen.ScreenPadding)) {
                ErrorPane(message = state.error ?: "加载失败", onRetry = vm::load)
            }

            else -> {
                // 背景铺满整屏、在 60% 高度处就压到纯底色：
                // 之前只在顶部 360dp 铺图、到底部戛然而止，滚到正文时会出现一条明显的色阶横线。
                // 背景用磨砂而不是原图：很多投稿封面本身就是一张带大字的海报，
                // 原图铺满时那些大字会和真正的标题叠在一起，第一眼像排版崩了。
                PosterArt(
                    title = detail.title,
                    imageUrl = detail.backdropUrl ?: detail.posterUrl,
                    modifier = Modifier
                        .fillMaxSize()
                        .blur(38.dp),
                )
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0f to Color.Black.copy(alpha = 0.90f),
                                0.30f to Color.Black.copy(alpha = 0.84f),
                                0.55f to WeftColors.Void,
                                1f to WeftColors.Void,
                            ),
                        ),
                )
                // 左侧横向压暗：封面可能很花，标题必须永远读得清
                Box(
                    Modifier
                        .fillMaxWidth(0.72f)
                        .fillMaxHeight()
                        .background(
                            Brush.horizontalGradient(
                                colors = listOf(
                                    Color.Black.copy(alpha = 0.88f),
                                    Color.Black.copy(alpha = 0.55f),
                                    Color.Transparent,
                                ),
                            ),
                        ),
                )


                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = WeftDimen.ScreenPadding)
                        .padding(top = 104.dp, bottom = 56.dp),
                ) {
                  // 封面位固定 16:9，按权重分栏（不写死 dp、也不跟着封面比例伸缩）。
                  //
                  // 之前是"按真实比例放大整块海报"：竖版 172dp 宽、遇到超宽封面（B 站不少 2.2:1 的
                  // 投稿图）就变成左上一张巴掌大的窄条，右边标题反而占满整行——85 寸上一眼看过去
                  // 就是排版塌了。封面本来就是横版位（优先用 backdrop），固定比例 + Crop 才稳。
                  Row(
                    horizontalArrangement = Arrangement.spacedBy(36.dp),
                    verticalAlignment = Alignment.Top,
                  ) {
                    Column(Modifier.weight(0.36f)) {
                        // 海报同样只吃触摸：遥控器上"播放"就是海报的等价物，
                        // 多一个可聚焦节点只会让方向键多绕一步。
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(16f / 9f)
                                .clip(RoundedCornerShape(WeftDimen.RadiusCard))
                                .pointerInput(Unit) { detectTapGestures { onPlay(detail.episodes.firstOrNull()) } },
                        ) {
                            Box(Modifier.fillMaxSize()) {
                                PosterArt(
                                    title = detail.title,
                                    // 详情页这一块是"横版主视觉"：有 backdrop 就用它，
                                    // 只有竖版封面时 Crop 居中，至少不会在宽位里露出两条空边。
                                    imageUrl = detail.backdropUrl ?: detail.posterUrl,
                                    modifier = Modifier.fillMaxSize(),
                                )
                                // 海报下沿收一道暗边：背景是模糊大图，海报硬切会在画面上拉出一条
                                // 平直的接缝，像是版式断了。让它沉进背景里。
                                Box(
                                    Modifier
                                        .fillMaxSize()
                                        .background(
                                            Brush.verticalGradient(
                                                0.68f to Color.Transparent,
                                                1f to Color.Black.copy(alpha = 0.45f),
                                            ),
                                        ),
                                )
                            }
                        }
                    }

                    Column(Modifier.weight(0.64f)) {
                        Text(
                            text = detail.title,
                            style = WeftType.Display.copy(fontSize = 34.sp, lineHeight = 40.sp),
                            color = WeftColors.TextPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(14.dp))

                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            detail.providerLabel?.takeIf { it.isNotBlank() }?.let { MetaChip(it.trim()) }
                            if (detail.isLive) MetaChip("直播")
                            detail.author?.takeIf { it.isNotBlank() }?.let { MetaChip("UP 主 · ${it.trim()}") }
                            detail.genres.filter { it.isNotBlank() }.take(3).forEach { MetaChip(it.trim()) }
                            if (detail.metrics.isEmpty()) {
                                detail.year?.let { MetaChip(it.toString()) }
                                detail.rating?.let { MetaChip("评分 ${"%.1f".format(it)}") }
                            }
                        }

                        // 数字事实单独一行：它们是"这条内容有多大"的量化，不该和分类标签混在一排。
                        // 手机横屏右列只有 460dp，播放/弹幕/点赞/时长/年份五项拼成一行放不下，
                        // 原来 maxLines=1 会把最后的年份截成「2019-…」。改成换行排：窄屏两行、宽屏一行。
                        if (detail.metrics.isNotEmpty()) {
                            Spacer(Modifier.height(12.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(18.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                detail.metrics.forEach { metric ->
                                    Text(
                                        text = metric,
                                        style = WeftType.Mono.copy(fontSize = 14.sp),
                                        color = WeftColors.TextSecondary,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(18.dp))
                        // 动作行用 FlowRow：手机横屏右列只有 460dp 上下，五枚按钮一排放不下，
                        // 用 Row 会把最后一枚「缓存」裁成半个空胶囊。窄屏自动换行、宽屏（85 寸）仍是一行。
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            val resume = state.resumeMs
                            WeftButton(
                                text = when {
                                    detail.isLive -> "进入直播"
                                    resume > 5_000 -> "继续播放"
                                    else -> "播放"
                                },
                                icon = Icons.Rounded.PlayArrow,
                                onClick = { onPlay(detail.episodes.firstOrNull()) },
                                entryFocus = true,
                                entryPrimary = true,
                            )
                            WeftButton(
                                text = if (state.favorite) "已收藏" else "收藏",
                                icon = if (state.favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                tone = ButtonTone.Ghost,
                                active = state.favorite,
                                onClick = vm::toggleFavorite,
                            )
                            // 点赞：只给真正的登录态源出现。动作顺序照"播放 → 点赞 → 收藏 → 评论"，
                            // 点赞是比收藏更轻、更常按的动作，放在最靠近主按钮的位置。
                            if (state.likedSupported) {
                                WeftButton(
                                    text = if (state.liked) "已点赞" else "点赞",
                                    // 实心 += 已点赞，空心 = 未点赞：两枚图标形状本身不同，
                                    // 再叠薄荷色，远看也能分出「按过没按过」。之前两枚都是实心
                                    // 拇指，只靠文字区分，肉眼几乎看不出差别。
                                    icon = if (state.liked) Icons.Rounded.ThumbUp else Icons.Outlined.ThumbUp,
                                    tone = ButtonTone.Ghost,
                                    active = state.liked,
                                    onClick = vm::toggleLike,
                                )
                            }
                            if (state.commentsSupported) {
                                WeftButton(
                                    text = "评论",
                                    icon = Icons.Rounded.Comment,
                                    tone = ButtonTone.Ghost,
                                    onClick = { onOpenComments(detail.title) },
                                )
                            }
                            // 缓存：直播没有"缓存"这回事，直接不出现
                            if (!detail.isLive) {
                                val entry = downloads.firstOrNull {
                                    it.mediaId == MediaId(
                                        detail.id.providerId,
                                        detail.playableId,
                                    ).toString()
                                }
                                WeftButton(
                                    text = when (entry?.state) {
                                        null -> "缓存"
                                        DownloadEntry.DONE -> "已缓存"
                                        DownloadEntry.FAILED -> "重试缓存"
                                        else -> "缓存 ${(entry.progress * 100).toInt()}%"
                                    },
                                    icon = when (entry?.state) {
                                        DownloadEntry.DONE -> Icons.Rounded.DownloadDone
                                        null -> Icons.Rounded.Download
                                        DownloadEntry.FAILED -> Icons.Rounded.Refresh
                                        else -> Icons.Rounded.Close
                                    },
                                    tone = ButtonTone.Ghost,
                                    onClick = {
                                        vm.toggleDownload(
                                            playableId = detail.playableId,
                                            title = detail.title,
                                            coverUrl = detail.posterUrl,
                                            durationMs = detail.episodes.firstOrNull()?.durationMs ?: 0,
                                        )
                                    },
                                )
                            }
                        }

                        // 动作的结果就地回话（点赞未登录、写失败）。放在按钮行正下方：
                        // 用户刚按下的那颗按钮旁边，视线不用离开。
                        state.notice?.let { notice ->
                            LaunchedEffect(notice) {
                                delay(NOTICE_MS)
                                vm.clearNotice()
                            }
                            Spacer(Modifier.height(14.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Rounded.Info,
                                    contentDescription = null,
                                    tint = WeftColors.Accent,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = notice,
                                    style = WeftType.Body,
                                    color = WeftColors.TextSecondary,
                                )
                            }
                        }

                        detail.summary?.takeIf { it.isNotBlank() }?.let { summary ->
                            Spacer(Modifier.height(26.dp))
                            Text(
                                text = "简介",
                                style = WeftType.Title.copy(fontSize = 16.sp),
                                color = WeftColors.TextPrimary,
                            )
                            Spacer(Modifier.height(8.dp))
                            // 折叠 3 行 + 确认键展开：简介常有整段长文，全铺开会把选集和相关推荐
                            // 挤出屏幕；只压不给展开，长简介的结尾就永远读不到。展开态跟着条目重置。
                            var summaryExpanded by remember(detail.id.value) { mutableStateOf(false) }
                            ExpandableText(
                                text = summary.trim(),
                                expanded = summaryExpanded,
                                onToggle = { summaryExpanded = !summaryExpanded },
                                style = WeftType.Body,
                                color = WeftColors.TextSecondary.copy(alpha = 0.92f),
                                collapsedLines = 3,
                                modifier = Modifier.fillMaxWidth(0.78f),
                            )
                        }

                        // 只有一个条目时不存在"选"的问题：上面那颗播放按钮点下去就是它。
                        // 再挂一排「正片」小胶囊，等于把内部结构漏给用户。
                        if (detail.episodes.size > 1 && !detail.isLive) {
                            Spacer(Modifier.height(28.dp))
                            Text(
                                text = "选集 · ${detail.episodes.size}",
                                style = WeftType.Title,
                                color = WeftColors.TextPrimary,
                            )
                            Spacer(Modifier.height(12.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                detail.episodes.forEach { episode ->
                                    EpisodeChip(episode = episode, onClick = { onPlay(episode) })
                                }
                            }
                        }
                    }
                    }

                    // 相关推荐以前是 lay 在 Box 里的独立子节点，和上面的滚动内容重叠；
                    // 现在跟在正文同一列里，顺着往下滚就能看到。
                    if (state.related.isNotEmpty()) {
                        Spacer(Modifier.height(44.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier
                                    .width(3.dp)
                                    .height(20.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(WeftColors.Accent),
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = "相关推荐",
                                style = WeftType.Title,
                                color = WeftColors.TextPrimary,
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = "看这条的人也常看这些",
                                style = WeftType.Label,
                                color = WeftColors.TextDisabled,
                            )
                        }
                        Spacer(Modifier.height(16.dp))
                        val showRelatedBadges = dev.waylon.weft.ui.tv.shouldShowBadges(state.related)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(WeftDimen.CardGap)) {
                            items(state.related, key = { it.id.toString() }) { item ->
                                PosterCard(
                                    item = item,
                                    onClick = { onOpenRelated(item) },
                                    showBadge = showRelatedBadges,
                                )
                            }
                        }
                    }
                }

                // 返回圆钮必须排在滚动内容**之后**：Compose 的命中测试按绘制顺序取最上面那个节点，
                // 排在前面时它会被整页的 verticalScroll 盖住——点了没反应，就是这个原因。
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(start = WeftDimen.ScreenPadding, top = 30.dp)
                        .size(52.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color.Black.copy(alpha = 0.5f))
                        .pointerInput(Unit) { detectTapGestures { onBack() } },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ArrowBack,
                        contentDescription = "返回",
                        tint = WeftColors.TextPrimary,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun EpisodeChip(episode: Episode, onClick: () -> Unit) {
    FocusableSurface(
        onClick = onClick,
        modifier = Modifier.height(58.dp),
        shape = RoundedCornerShape(10.dp),
        focusScale = 1.03f,
        glow = false,
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .padding(horizontal = 18.dp)
                .fillMaxHeight(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier
                    .size(26.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.08f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = WeftColors.Accent,
                    modifier = Modifier.size(16.dp),
                )
            }
            Text(
                text = episode.title,
                style = WeftType.Label.copy(fontSize = 15.sp),
                color = WeftColors.TextPrimary,
                maxLines = 1,
            )
        }
    }
}

/**
 * 详情页海报的尺寸。
 *
 * 比列表里的竖版封面略小：详情页的海报要落在模糊背景的 360dp 之内，
 * 按 190×285 会伸出背景底边，海报下沿就悬在实底上，出现一条直线。
 */

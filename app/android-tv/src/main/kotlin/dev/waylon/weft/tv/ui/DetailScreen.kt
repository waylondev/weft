package dev.waylon.weft.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.automirrored.rounded.Comment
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import dev.waylon.weft.core.model.Episode
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.model.PagedState
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.decodeHtmlEntities
import dev.waylon.weft.ui.tv.sanitizeDisplayText
import dev.waylon.weft.ui.tv.AmbientBackdrop
import dev.waylon.weft.ui.tv.ButtonTone
import dev.waylon.weft.ui.tv.EntryFocusWhenReady
import dev.waylon.weft.ui.tv.ErrorPane
import dev.waylon.weft.ui.tv.ExpandableText
import dev.waylon.weft.ui.tv.FocusMemory
import dev.waylon.weft.ui.tv.FocusableSurface
import dev.waylon.weft.ui.tv.LoadingPane
import dev.waylon.weft.ui.tv.MetaChip
import dev.waylon.weft.ui.tv.PosterArt
import dev.waylon.weft.ui.tv.RailPagedFooter
import dev.waylon.weft.ui.tv.loadMoreNearEnd
import dev.waylon.weft.ui.tv.PosterCard
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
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
    /** 进入详情前的列表卡片：收藏时用它补全播放量/日期/时长等结构化快照。 */
    sourceItem: MediaItem? = null,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    // 缓存进度只在这一页显示，直接从仓库订阅，不额外在 ViewModel 里再抄一份状态
    val downloads by vm.offline.collectAsStateWithLifecycle()
    // 「播放」就是这一页的焦点入口：交给全仓统一的入口机制（FocusMemory），
    // 不再用 FocusOnReady 那条老路。以前两条机制同时生效——换页时根节点反复
    // clearFocus(force) + 请求入口，而详情页没有登记入口，于是白跑满 11 轮、
    // 还顺手把 FocusOnReady 刚抢到的焦点清掉。

    // 动作条 ↔ 相关推荐条是上下两段，中间隔着一个不参与焦点的标题行：
    // Compose 的几何最近搜索在这种位置会挑错邻居（真机上从「播放」按 ↓ 落到「已收藏」，
    // 在相关推荐里按 ↓ 会横向挪到隔壁卡），所以这里显式接上向下 / 向上的落点。
    val playRequester = remember { FocusRequester() }
    val railRequester = remember { FocusRequester() }
    /** 选集数字格 / 直播频道网格第一枚：动作条按 ↓ 的落点。 */
    val episodeRequester = remember { FocusRequester() }
    /** 选集最后一行第一枚：相关推荐按 ↑ 回到选集末尾，比直接跳回首枚更连贯。 */
    val episodeLastRequester = remember { FocusRequester() }

    AmbientBackdrop(Modifier.fillMaxSize()) {
        val detail = state.detail
        // 详情接口要几百毫秒到几秒，进来时页面上还没有「播放」这个入口。
        // 内容一到位就补发一次落点信号，播放按钮按统一的入口机制接住焦点——
        // 否则进页面只有自绘的假高亮，第一次按确认键没人认领。
        EntryFocusWhenReady(detail != null)
        // 入口落点统一交给 FocusMemory + 播放按钮自身的 entryFocus 追焦（见 FocusableSurface）。
        // 这里不要再起 repeat(20) 循环：从播放页返回时它会在用户按 ↓ 进入相关推荐后，
        // 仍按 120ms 节拍把焦点抢回播放按钮，真机表现为「↓ 没反应、焦点弹回播放键」。
        when {
            state.loading -> LoadingPane()

            detail == null -> Box(Modifier.padding(WeftDimen.ScreenPadding)) {
                ErrorPane(message = state.error ?: "加载失败", onRetry = vm::load)
            }

            else -> {
                // 背景只留一层"氛围"，不再把封面原图铺满整屏。
                // 上一版 blur(38dp) + 0.90 遮罩，真机上封面里的大字还是透出来，
                // 和前景标题叠在一起（用户原话"详情页怎么改成这么丑了"）：
                // 投稿封面本身就常是一张带标题字的海报，任何"能认出来"的底图都会抢正文。
                // 现在模糊拉到 64dp、遮罩直接压到 0.94 再沉进底色，只保留一点色温，
                // 正文区永远是干净的深色，字怎么排都读得清。
                PosterArt(
                    title = detail.title,
                    imageUrl = detail.backdropUrl ?: detail.posterUrl,
                    modifier = Modifier
                        .fillMaxSize()
                        .blur(64.dp),
                )
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0f to Color.Black.copy(alpha = 0.965f),
                                0.45f to Color.Black.copy(alpha = 0.97f),
                                0.70f to WeftColors.Void,
                                1f to WeftColors.Void,
                            ),
                        ),
                )


                // 整页曾经是一条纵向滚动长列：封面+信息 / 简介 / 选集 / 相关推荐 依次排下去。
                // 手机横屏只有 500 dp 上下，85 寸也只有 540 dp 高，相关推荐永远落在第二屏，
                // 用户的原话是"一屏应该能看完详情和相关推荐"。
                // 现在改成固定一屏三段：上段封面（左）+ 信息（右，只在真的溢出时才内部滚动），
                // 下段相关推荐横向条常驻——相关推荐的卡片封面高度从屏高里算出来，
                // 屏越高条越厚，但永远给正文留够位置。
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val compactPage = maxHeight < 560.dp
                    // 多 P 点播按 ↓ 先到数字选集；直播播单容器（isLive + 多频道）先到频道网格。
                    val hasEpisodes = detail.episodes.size > 1 && !detail.isLive
                    val isChannelList = detail.isLive && detail.episodes.size > 1
                    val hasEpisodeGrid = hasEpisodes || isChannelList
                    // 有没有相关推荐决定「上段吃不吃剩余高度」。
                    // 这里必须一路传到子节点的 Modifier 里：之前只把 Row 的 weight 去掉了，
                    // 但右列仍然 fillMaxHeight，Row 就被这个子节点撑到整屏高，
                    // 动作条（播放/收藏/评论/缓存）整条被顶到屏幕外——A 站这类没有相关推荐
                    // 的内容详情页上「一个按钮都没有」，按确认键却能起播，就是这个原因。
                    val hasRail = state.related.isNotEmpty()

                    // 焦点链全部用声明式 focusProperties：方向键由框架在真实焦点节点间导航，
                    // 目标 requestFocus 后自动把纵向滚动容器带到可见位置。不再 preview 拦截按键、
                    // 不维护按键令牌/协程重试——旧实现在相关推荐异步未组合时会先吞掉 ↓ 却聚焦失败，
                    // 真机表现为「播放键按 ↓ 没反应」。目标段未渲染时不挂对应桥，回退默认几何导航。
                    // 动作条 ↓：多 P 先到选集首枚；无选集但有相关推荐直接到首卡；都没有就走默认。
                    val actionDownModifier = when {
                        hasEpisodeGrid -> Modifier.focusProperties { down = episodeRequester }
                        hasRail -> Modifier.focusProperties { down = railRequester }
                        else -> Modifier
                    }
                    // 选集首枚 ↑ 回播放；选集行 ↓ 进相关推荐。
                    val episodeFirstUpModifier =
                        Modifier.focusProperties { up = playRequester }
                    val episodeDownModifier = if (hasRail) {
                        Modifier.focusProperties { down = railRequester }
                    } else {
                        Modifier
                    }
                    // 相关推荐是页面最后一段：↑ 回选集/动作条（每张卡都挂，避免几何按 x 坐标
                    // 把第 2、3 张卡送到「收藏/点赞」，同一方向落点还变）；↓ 到底即停，
                    // 不允许几何搜索把焦点横向挪到隔壁卡。
                    val railUpModifier = Modifier.focusProperties {
                        up = if (hasEpisodes) episodeLastRequester else playRequester
                    }
                    val railDownModifier =
                        Modifier.focusProperties { down = FocusRequester.Cancel }
                    // 相关推荐和首页内容墙共用同一套卡片尺度：同宽、16:9 封面、两行标题。
                    // 以前这里是小一号的 292×164 宽卡 + 单行小字，3 米外读不清，
                    // 也和首页形成了两种"卡片语言"。侧栏拆掉后整行可用的宽度变宽，
                    // 所以这里按"一行几张算得出来"来定，而不是按屏高拍一个封面高度。
                    val railColumns = 5
                    val railCellWidth = ((maxWidth - WeftDimen.ScreenPadding * 2 - WeftDimen.CardGap * (railColumns - 1)) / railColumns)
                        .coerceAtLeast(150.dp)
                    val railCover = (railCellWidth * 9f / 16f)
                    // 相关推荐横条：触底自动续页（仅 nextPage 非空的真分页源），与首页/搜索共用同一判据。
                    val relatedListState = rememberLazyListState()
                    relatedListState.loadMoreNearEnd(
                        enabled = state.relatedNextPage != null &&
                            state.relatedPaged !is PagedState.Loading,
                        onLoadMore = vm::loadMoreRelated,
                    )
                    // 选集数字格列数：固定宽高/间距，按内容宽反推（与下方数字格同一套常量）。
                    // 放在 Column 外：这里处于 BoxWithConstraintsScope，能直接拿到 maxWidth；
                    // 放进 Column 的内层 lambda 会因多 receiver 隐式解析而编译失败。
                    val episodeColumns = ((maxWidth - WeftDimen.ScreenPadding * 2 + EpisodeCellGap) /
                        (EpisodeCellWidth + EpisodeCellGap)).toInt().coerceIn(6, 14)
                // 整页纵向滚动，而不是"一屏硬塞三段"。
                // 手机横屏只有 ~390dp 高、而一段"封面 + 标题 + 动作 + 选集 + 相关推荐"
                // 最少要 540dp：之前用 weight 硬压上段，结果封面被顶出屏幕、标题只剩一行
                // （用户实拍："详情页怎么改成这么丑了"）。现在每段按自然高度排，
                // 装不下就往下滚——电视上 540dp 仍是一屏到底，手机上按 ↓ 顺着看下去。
                // 与首页内容墙共用官方 pivot 焦点滚动：焦点走到选集末行 / 相关推荐时停在视口偏上，
                // 下方留出预览，而不是「最小可见」把焦点行贴在屏幕底边。横向相关推荐也按同一枢轴对齐。
                WallFocusScope {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = WeftDimen.ScreenPadding)
                        .padding(top = if (compactPage) 40.dp else 52.dp, bottom = if (compactPage) 14.dp else 20.dp),
                ) {
                  // 封面位固定 16:9，按权重分栏（不写死 dp、也不跟着封面比例伸缩）。
                  //
                  // 之前是"按真实比例放大整块海报"：竖版 172dp 宽、遇到超宽封面（B 站不少 2.2:1 的
                  // 投稿图）就变成左上一张巴掌大的窄条，右边标题反而占满整行——85 寸上一眼看过去
                  // 就是排版塌了。封面本来就是横版位（优先用 backdrop），固定比例 + Crop 才稳。
                  Row(
                    // 有相关推荐时这一块吃满剩余高度，把动作条和底栏压到屏幕下方；
                    // 上游没给相关推荐（有些投稿没有）时不能再吃高度，否则中间留出一大片空白，
                    // 标题、简介孤零零悬在顶上，动作条却贴在最底——看起来像页面塌了一半。
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(32.dp),
                    verticalAlignment = Alignment.Top,
                  ) {
                    Column(Modifier.weight(0.38f)) {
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

                    // 右列只按内容高度收敛：整页已经在滚了，这里再套一层内部滚动
                    // 会让遥控器的"往下"在两种滚动容器之间打架。
                    Column(Modifier.weight(0.62f)) {
                        Text(
                            text = detail.title.decodeHtmlEntities().sanitizeDisplayText(),
                            style = WeftType.Display.copy(
                                // 34sp 在 1080p 横屏上会把两行标题顶到封面高度之外，
                                // 标题和封面就不在同一水平线上了；32sp 两行正好和封面齐高。
                                fontSize = if (compactPage) 26.sp else 32.sp,
                                lineHeight = if (compactPage) 31.sp else 38.sp,
                            ),
                            color = WeftColors.TextPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(10.dp))

                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            detail.providerLabel?.takeIf { it.isNotBlank() }?.let { MetaChip(it.trim()) }
                            if (detail.isLive) MetaChip("直播")
                            detail.author?.takeIf { it.isNotBlank() }?.let { MetaChip("UP 主 · ${it.trim().sanitizeDisplayText()}") }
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
                            Spacer(Modifier.height(8.dp))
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

                        detail.summary?.trim()?.takeIf { it.length > 1 }?.let { summary ->
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = "简介",
                                style = WeftType.Title.copy(fontSize = 15.sp),
                                color = WeftColors.TextPrimary,
                            )
                            Spacer(Modifier.height(4.dp))
                            // 简介只做静态信息，不进焦点顺序：一屏版式里它夹在指标和动作条之间，
                            // 一旦可聚焦，从「播放」按 ↓ 会先落在这个大块上（外框几乎铺满半屏），
                            // 既难看又抢了通往相关推荐的唯一一跳。截断交给省略号，仍有疑问的信息
                            // 在评论和相关推荐里能拿到，不必靠这颗按钮换一整行高度。
                            ExpandableText(
                                text = summary.trim().sanitizeDisplayText(),
                                expanded = false,
                                style = WeftType.Body,
                                color = WeftColors.TextSecondary.copy(alpha = 0.92f),
                                // 右列只有两行的高度余量：三行会把动作条挤出可视区（真机上"按钮没了"）。
                                collapsedLines = 2,
                                modifier = Modifier.fillMaxWidth(0.94f),
                            )
                        }

                    }
                    }

                    Spacer(Modifier.height(14.dp))
                    // 动作条横向占满整屏宽，而不是缩在右列里。
                    // 缩在右列（约 620dp）时五枚按钮必然换行，第二行的「缓存」被挤出可视区，
                    // 用户看不到也按不到；整宽之后一行放得下，也和下面相关推荐条对齐。
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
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
                            focusRequester = playRequester,
                            modifier = actionDownModifier,
                            entryFocus = true,
                            entryPrimary = true,
                        )
                        WeftButton(
                            text = if (state.favorite) "已收藏" else "收藏",
                            icon = if (state.favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                            tone = ButtonTone.Ghost,
                            active = state.favorite,
                            modifier = actionDownModifier,
                            onClick = { vm.toggleFavorite(sourceItem) },
                        )
                        // 点赞：只给真正的登录态源出现。顺序固定为 播放 → 收藏 → 点赞 → 评论 → 缓存：
                        // 收藏全源可用、是高频动作，放在主按钮之后；点赞是登录后的源专属动作，跟在收藏后面。
                        if (state.likedSupported) {
                            WeftButton(
                                text = if (state.liked) "已点赞" else "点赞",
                                // 实心 += 已点赞，空心 = 未点赞：两枚图标形状本身不同，
                                // 再叠薄荷色，远看也能分出「按过没按过」。之前两枚都是实心
                                // 拇指，只靠文字区分，肉眼几乎看不出差别。
                                icon = if (state.liked) Icons.Rounded.ThumbUp else Icons.Outlined.ThumbUp,
                                tone = ButtonTone.Ghost,
                                active = state.liked,
                                modifier = actionDownModifier,
                                onClick = vm::toggleLike,
                            )
                        }
                        if (state.commentsSupported) {
                            WeftButton(
                                text = "评论",
                                icon = Icons.AutoMirrored.Rounded.Comment,
                                tone = ButtonTone.Ghost,
                                modifier = actionDownModifier,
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
                                modifier = actionDownModifier,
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

                    // 选集：紧凑数字格（成熟 TV 应用的选集样式）。
                    // 不再用「完整标题横向 chip」：超长标题会占掉大半行，而且横向 LazyRow 嵌在
                    // 外层 verticalScroll 里，滚到后面按 ↓ 要跨两个滚动容器去屏外的相关推荐，
                    // 焦点请求经常失败（真机：选到 P50 后按 ↓ 下不来）。固定列数分行的普通
                    // Row/Column 一次性组合全部集数（几十枚轻量按钮无性能问题），上下左右交给
                    // 框架几何导航；只有第一行挂「↑ 回播放」、最后一行挂「↓ 进相关推荐」。
                    if (detail.episodes.size > 1 && !detail.isLive) {
                        Spacer(Modifier.height(if (compactPage) 10.dp else 14.dp))
                        Text(
                            text = "选集 · 共 ${detail.episodes.size} 集",
                            style = WeftType.Title.copy(fontSize = 15.sp),
                            color = WeftColors.TextSecondary,
                            maxLines = 1,
                        )
                        Spacer(Modifier.height(10.dp))
                        val episodeRows = detail.episodes.chunked(episodeColumns)
                        episodeRows.forEachIndexed { rowIndex, rowEpisodes ->
                            val isFirstRow = rowIndex == 0
                            val isLastRow = rowIndex == episodeRows.lastIndex
                            // 最后一行常不满列（如 100 集 / 每行 14 个，末行只有 2 格）。
                            // 倒数第二行在「下一行同列空缺」的格子上按 ↓，几何搜索会直接跳到
                            // 下方相关推荐、跳过最后几集；这里显式把它接到末行首格，先落进末行，
                            // 末行再按 ↓ 才进相关推荐。中间完整行不挂桥，交给框架按同列几何移动。
                            val nextRow = episodeRows.getOrNull(rowIndex + 1)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(EpisodeCellGap),
                            ) {
                                rowEpisodes.forEachIndexed { colIndex, episode ->
                                    val globalIndex = rowIndex * episodeColumns + colIndex
                                    val downToLastRowStart = !isLastRow &&
                                        nextRow != null && colIndex >= nextRow.size
                                    EpisodeNumberButton(
                                        number = globalIndex + 1,
                                        onClick = { onPlay(episode) },
                                        focusRequester = when {
                                            globalIndex == 0 -> episodeRequester
                                            isLastRow && colIndex == 0 -> episodeLastRequester
                                            else -> null
                                        },
                                        modifier = Modifier
                                            .then(if (isFirstRow) episodeFirstUpModifier else Modifier)
                                            .then(if (isLastRow) episodeDownModifier else Modifier)
                                            .then(
                                                if (downToLastRowStart) {
                                                    Modifier.focusProperties {
                                                        down = episodeLastRequester
                                                    }
                                                } else {
                                                    Modifier
                                                },
                                            ),
                                    )
                                }
                            }
                            if (rowIndex != episodeRows.lastIndex) {
                                Spacer(Modifier.height(EpisodeRowGap))
                            }
                        }
                    }

                    // 直播播单容器：把全部频道按分组铺成可点网格（进播放页后仍可上下换台）。
                    // 与数字选集互斥：点播多 P 走上面的数字格，直播容器走这里的频道名按钮。
                    if (isChannelList) {
                        Spacer(Modifier.height(if (compactPage) 10.dp else 14.dp))
                        ChannelBrowser(
                            episodes = detail.episodes,
                            onPlay = onPlay,
                            firstRequester = episodeRequester,
                            playRequester = playRequester,
                        )
                    }

                    // 相关推荐：从"跟着正文往下滚"改成常驻底栏。
                    // 卡片换成 16:9 宽卡（用 backdrop），同一个封面高度能多放一张，
                    // 也跟首页大图行、继续观看行的卡片语言一致。
                    if (state.related.isNotEmpty()) {
                        Spacer(Modifier.height(if (compactPage) 12.dp else 18.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier
                                    .width(3.dp)
                                    .height(18.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(WeftColors.Accent),
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = "相关推荐",
                                style = WeftType.Title.copy(fontSize = 17.sp),
                                color = WeftColors.TextPrimary,
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        LazyRow(
                            state = relatedListState,
                            horizontalArrangement = Arrangement.spacedBy(WeftDimen.CardGap),
                        ) {
                            itemsIndexed(state.related, key = { _, it -> it.id.toString() }) { index, item ->
                                PosterCard(
                                    item = item,
                                    onClick = { onOpenRelated(item) },
                                    width = railCellWidth,
                                    coverHeight = railCover,
                                    focusRequester = if (index == 0) railRequester else null,
                                    modifier = railUpModifier.then(railDownModifier),
                                    // 相关推荐与当前详情同源，不重复挂源名角标。
                                    showBadge = false,
                                )
                            }
                            // 触底加载 / 失败重试尾部；Idle/End 不占位。失败保留已加载卡片，不卸横条。
                            if (state.relatedPaged is PagedState.Loading ||
                                state.relatedPaged is PagedState.Error
                            ) {
                                item {
                                    RailPagedFooter(
                                        state = state.relatedPaged,
                                        onRetry = vm::loadMoreRelated,
                                        modifier = Modifier
                                            .width(railCellWidth)
                                            .height(railCover)
                                            .then(railUpModifier)
                                            .then(railDownModifier),
                                    )
                                }
                            }
                        }
                    }
                }
                }
                }

            }
        }
    }
}

/** 选集数字格尺寸：固定宽高 + 固定间距，保证每行各列 x 坐标一致，遥控器上下几何导航不串列。 */
private val EpisodeCellWidth = 56.dp
private val EpisodeCellHeight = 44.dp
private val EpisodeCellGap = 8.dp
private val EpisodeRowGap = 8.dp

@Composable
private fun EpisodeNumberButton(
    number: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
) {
    FocusableSurface(
        onClick = onClick,
        modifier = modifier
            .width(EpisodeCellWidth)
            .height(EpisodeCellHeight),
        focusRequester = focusRequester,
        shape = RoundedCornerShape(10.dp),
        focusScale = 1.08f,
        glow = false,
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = number.toString(),
                style = WeftType.Label.copy(fontSize = 16.sp),
                color = WeftColors.TextPrimary,
                maxLines = 1,
            )
        }
    }
}

/** 频道分组里「全部」这一项的内部 key。 */
private const val GROUP_ALL = "__all__"

/** M3U 没有 group-title（或为 Undefined）时归到这一组。 */
private const val GROUP_UNGROUPED = "__ungrouped__"

private val ChannelMinWidth = 208.dp
private val ChannelCellHeight = 58.dp
private val ChannelCellGap = 8.dp

/**
 * 直播播单容器的频道选择：分组横滑筛选 + 固定列宽频道网格。
 *
 * 不嵌 LazyColumn：外层详情页已是 verticalScroll，内嵌滚动容器在遥控器上会出现
 * 「往下滚不动 / 焦点丢失」。一个播单通常一两百个频道、分组后每组只剩十几个，
 * 这里按分组过滤后一次性组合，上下左右交给框架几何导航，焦点桥只接
 * 「动作条→首格」和「首行→分组」两条，与数字选集同一套思路。
 */
@Composable
private fun ChannelBrowser(
    episodes: List<Episode>,
    onPlay: (Episode) -> Unit,
    firstRequester: FocusRequester,
    playRequester: FocusRequester,
) {
    val groups = remember(episodes) {
        val seen = LinkedHashSet<String>()
        episodes.forEach { ep ->
            seen += ep.subtitle?.takeIf { it.isNotBlank() } ?: GROUP_UNGROUPED
        }
        listOf(GROUP_ALL) + seen.toList()
    }
    var selectedGroup by remember(episodes) { mutableStateOf(GROUP_ALL) }
    val filtered = remember(episodes, selectedGroup) {
        episodes.filter { ep ->
            selectedGroup == GROUP_ALL ||
                (ep.subtitle?.takeIf { it.isNotBlank() } ?: GROUP_UNGROUPED) == selectedGroup
        }
    }
    val groupRequester = remember { FocusRequester() }
    val hasGroups = groups.size > 1

    Column(Modifier.fillMaxWidth()) {
        Text(
            text = if (selectedGroup == GROUP_ALL) {
                "频道 · 共 ${episodes.size} 个"
            } else {
                "频道 · ${filtered.size} / ${episodes.size} 个"
            },
            style = WeftType.Label.copy(fontSize = 14.sp),
            color = WeftColors.TextSecondary,
            maxLines = 1,
        )
        Spacer(Modifier.height(10.dp))

        if (hasGroups) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                groups.forEach { group ->
                    ChannelGroupChip(
                        text = when (group) {
                            GROUP_ALL -> "全部"
                            GROUP_UNGROUPED -> "未分类"
                            else -> group
                        },
                        selected = group == selectedGroup,
                        onClick = { selectedGroup = group },
                        // 焦点回到当前选中的分组，而不是固定的「全部」。
                        focusRequester = if (group == selectedGroup) groupRequester else null,
                        modifier = Modifier.focusProperties {
                            up = playRequester
                            // 分组行按 ↓ 一律落到当前列表第一枚，不依赖几何猜测。
                            down = firstRequester
                        },
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
        }

        if (filtered.isEmpty()) {
            Text(
                "这个分组暂无频道",
                style = WeftType.Body,
                color = WeftColors.TextDisabled,
                modifier = Modifier.padding(vertical = 12.dp),
            )
        } else {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val columns = ((maxWidth + ChannelCellGap) / (ChannelMinWidth + ChannelCellGap))
                    .toInt()
                    .coerceIn(2, 5)
                val cellWidth = (maxWidth - ChannelCellGap * (columns - 1)) / columns
                val rows = filtered.chunked(columns)
                rows.forEachIndexed { rowIndex, rowEpisodes ->
                    val isFirstRow = rowIndex == 0
                    val isLastRow = rowIndex == rows.lastIndex
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(ChannelCellGap),
                    ) {
                        rowEpisodes.forEachIndexed { colIndex, episode ->
                            val globalIndex = rowIndex * columns + colIndex
                            ChannelButton(
                                episode = episode,
                                width = cellWidth,
                                showGroup = selectedGroup == GROUP_ALL,
                                onClick = { onPlay(episode) },
                                focusRequester = if (globalIndex == 0) firstRequester else null,
                                modifier = Modifier.focusProperties {
                                    if (isFirstRow) {
                                        up = if (hasGroups) groupRequester else playRequester
                                    }
                                    if (isLastRow) {
                                        // 频道是详情页最后一段：末行 ↓ 停住，避免几何搜索跳到背景。
                                        down = FocusRequester.Cancel
                                    }
                                },
                            )
                        }
                        // 末行不满列时用等宽占位，保证左对齐、列宽与上面各行一致。
                        repeat(columns - rowEpisodes.size) {
                            Spacer(Modifier.width(cellWidth))
                        }
                    }
                    if (!isLastRow) Spacer(Modifier.height(ChannelCellGap))
                }
            }
        }
    }
}

@Composable
private fun ChannelButton(
    episode: Episode,
    width: androidx.compose.ui.unit.Dp,
    showGroup: Boolean,
    onClick: () -> Unit,
    focusRequester: FocusRequester? = null,
    modifier: Modifier = Modifier,
) {
    FocusableSurface(
        onClick = onClick,
        modifier = modifier.width(width).height(ChannelCellHeight),
        focusRequester = focusRequester,
        shape = RoundedCornerShape(10.dp),
        focusScale = 1.05f,
        glow = false,
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = episode.title,
                style = WeftType.Label.copy(fontSize = 14.sp),
                color = WeftColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val group = episode.subtitle
            if (showGroup && !group.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = group,
                    style = WeftType.Label.copy(fontSize = 11.sp),
                    color = WeftColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ChannelGroupChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    focusRequester: FocusRequester? = null,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val background = when {
        focused -> WeftColors.Accent.copy(alpha = 0.22f)
        selected -> WeftColors.Accent.copy(alpha = 0.14f)
        else -> WeftColors.TextPrimary.copy(alpha = 0.05f)
    }
    val borderColor = when {
        focused -> WeftColors.Accent
        selected -> WeftColors.Accent.copy(alpha = 0.45f)
        else -> Color.Transparent
    }
    FocusableSurface(
        onClick = onClick,
        modifier = modifier
            .height(34.dp)
            .clip(RoundedCornerShape(17.dp))
            .background(background)
            .border(1.dp, borderColor, RoundedCornerShape(17.dp))
            .padding(horizontal = 14.dp),
        focusRequester = focusRequester,
        shape = RoundedCornerShape(17.dp),
        focusScale = 1.05f,
        glow = false,
        chrome = false,
        onFocused = { focused = it },
    ) {
        Box(Modifier.fillMaxHeight(), contentAlignment = Alignment.Center) {
            Text(
                text = text,
                style = WeftType.Label.copy(fontSize = 13.sp),
                color = if (focused || selected) WeftColors.TextPrimary else WeftColors.TextSecondary,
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

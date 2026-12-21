package dev.waylon.weft.tv.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.waylon.weft.core.model.FeedSection
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.AmbientBackdrop
import dev.waylon.weft.ui.tv.ButtonTone
import dev.waylon.weft.ui.tv.ErrorPane
import dev.waylon.weft.ui.tv.FocusableSurface
import dev.waylon.weft.ui.tv.MetaChip
import dev.waylon.weft.ui.tv.PosterArt
import dev.waylon.weft.ui.tv.SectionRow
import dev.waylon.weft.ui.tv.WeftButton
import dev.waylon.weft.ui.tv.edgeFadeRight
import dev.waylon.weft.ui.tv.WideCard
import dev.waylon.weft.tv.ui.LocalUiScale
import kotlinx.coroutines.delay

@Composable
fun HomeScreen(
    vm: HomeViewModel,
    onOpen: (MediaItem) -> Unit,
    onResume: (MediaItem) -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()

    if (state.loading && state.sections.isEmpty()) {
        AmbientBackdrop(Modifier.fillMaxSize()) { HomeSkeleton() }
        return
    }

    // hero 用视口比例而不是固定 dp：手机横屏只有 ~390dp 高，电视约 540dp。
    // 之前写死 468dp，在手机上直接高出视口，把下面每一行都顶到了屏幕外。
    //
    // 矮屏（手机横屏）按 40% 取，给下面「继续观看」留出可见的一行；否则 47%。
    val viewportHeight = LocalConfiguration.current.screenHeightDp.dp
    val shortViewport = viewportHeight.value < 500f
    // 手机上整套密度被压到 0.78（见 AdaptedDensity），Hero 如果还按布局 dp 取比例，
    // 视觉上只剩三分之一屏——像一条被切掉的横幅。这里按「视觉高度」反算布局高度：
    // 布局 = 目标视觉高度 / 缩放系数，电视系数为 1 时行为不变。
    val uiScale = LocalUiScale.current
    // 手机上按 0.60 取：0.44 时 Hero 只有约 150dp 视觉高度，眉行/徽章/简介三档全部被挤掉，
    // 首屏只剩一行标题加两个按钮，像一张没做完的横幅。0.60 能放下「眉行+两行标题+徽章+按钮」，
    // 下面「继续观看」仍然露得出标题行。
    // 高度只留「眉行 + 两行标题 + 一排按钮」：大图再高也只是背景，
    // 首屏必须看得见下面第一排内容，否则用户以为整个首页就这一条。
    val visualHero = viewportHeight * if (shortViewport) 0.50f else 0.42f
    val heroHeight = (visualHero / uiScale).coerceIn(176.dp, 480.dp)
    val heroVisualHeight = heroHeight * uiScale
    val heroTitleSize = (heroVisualHeight.value * 0.115f).coerceIn(24f, 54f).sp
    // 「继续观看」整行要在首屏露完：手机上一整行 186dp 卡片会被底部切掉一半，
    // 按视口比例收到 0.8 左右，标题、卡片、下一段标题刚好都在屏内。
    val continueCardHeight = if (shortViewport) WeftDimen.WideCardHeight * 0.80f
    else WeftDimen.WideCardHeight

    // 首屏大图 → 第一排内容 的焦点链：遥控器按 ↓ 必须掉进内容，不能被几何导航送到左侧栏。
    val firstRowRequester = remember { FocusRequester() }

    // 冷启动焦点：落在首屏「立即播放」，而不是左侧导航。
    // 电视用户的第一个动作几乎总是"看点东西"；焦点停在栏目图标上，按确定就跳去别的页面，
    // 这是"打开就能用"和"打开还要先摸方向键"的区别。等首屏数据到位再要，避免 requester 还没绑上。
    val heroPlayFocus = remember { FocusRequester() }
    val heroReady = HomeOrdering.heroes(state.sections, limit = 1).isNotEmpty()
    LaunchedEffect(heroReady) {
        if (!heroReady) return@LaunchedEffect
        kotlinx.coroutines.delay(700)
        runCatching { heroPlayFocus.requestFocus() }
    }

    AmbientBackdrop(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 72.dp),
        ) {
            item {
                // 多条轮播：一条精选不合口味时，用户可以左右换一张，而不是整屏废掉。
                val heroes = HomeOrdering.heroes(state.sections, limit = 5)
                if (heroes.isNotEmpty()) {
                    HeroCarousel(
                        items = heroes,
                        height = heroHeight,
                        visualHeight = heroVisualHeight,
                        titleSize = heroTitleSize,
                        onPlay = onResume,
                        onDetail = onOpen,
                        onDown = { runCatching { firstRowRequester.requestFocus() } },
                        playFocus = heroPlayFocus,
                    )
                } else {
                    Spacer(Modifier.height(WeftDimen.ScreenPadding))
                    Column(Modifier.padding(horizontal = WeftDimen.ScreenPadding)) {
                        Text("今晚看点什么", style = WeftType.Display, color = WeftColors.TextPrimary)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "当前启用了 ${state.activeSources} 个内容源",
                            style = WeftType.Body,
                            color = WeftColors.TextSecondary,
                        )
                    }
                }
            }

            if (state.error != null) {
                item {
                    Box(Modifier.padding(horizontal = WeftDimen.ScreenPadding)) {
                        state.error?.let { ErrorPane(message = it, onRetry = vm::refresh) }
                    }
                }
            }

            val ordered = HomeOrdering.sections(state.sections)
            // 「继续观看」不再占首屏第二块：电视端用户先看内容、再回自己的进度，
            // 而且这行卡片比内容卡矮一截，夹在两排大图之间会把节奏切断。
            itemsIndexed(ordered.take(2), key = { _, s -> s.key }) { index, section ->
                SectionRowBlock(
                    section = section,
                    onOpen = onOpen,
                    vm = vm,
                    firstCardRequester = if (index == 0) firstRowRequester else null,
                )
            }

            if (state.continueWatching.isNotEmpty()) {
                item {
                    Spacer(Modifier.height(WeftDimen.SectionGap))
                    Column(Modifier.padding(horizontal = WeftDimen.ScreenPadding)) {
                        SectionHeader(title = "继续观看", count = state.continueWatching.size)
                        Spacer(Modifier.height(if (shortViewport) 12.dp else 18.dp))
                        LazyRow(
                            modifier = Modifier.edgeFadeRight(),
                            horizontalArrangement = Arrangement.spacedBy(WeftDimen.CardGap),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                        ) {
                            items(state.continueWatching, key = { "h-${it.id}" }) { item ->
                                WideCard(
                                    item = item,
                                    onClick = { onResume(item) },
                                    height = continueCardHeight,
                                )
                            }
                        }
                    }
                }
            }

            items(ordered.drop(2), key = { it.key }) { section ->
                SectionRowBlock(section = section, onOpen = onOpen, vm = vm)
            }

            item {
                Spacer(Modifier.height(WeftDimen.SectionGap))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = WeftDimen.ScreenPadding),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .width(24.dp)
                            .height(1.dp)
                            .background(WeftColors.OutlineSoft),
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = "Weft · 多源聚合 · 经纬成布",
                        style = WeftType.Mono,
                        color = WeftColors.TextDisabled,
                    )
                }
            }
        }
    }
}

/** 行标题：左侧薄荷短竖线作为视觉锚点，右侧跟数量，比纯文字更有编辑感。 */
@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    count: Int? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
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
        count?.let {
            Spacer(Modifier.width(10.dp))
            Text(
                text = it.toString().padStart(2, '0'),
                style = WeftType.Mono.copy(fontSize = 11.sp, letterSpacing = 1.sp),
                color = WeftColors.TextDisabled,
            )
        }
    }
}

@Composable
private fun Hero(
    item: MediaItem,
    height: Dp,
    visualHeight: Dp,
    titleSize: TextUnit,
    onPlay: () -> Unit,
    onDetail: () -> Unit,
    onDown: () -> Unit = {},
    /** 冷启动焦点用：由 HomeScreen 统一持有，Hero 会随轮播重建，requester 不能放在这一层。 */
    playFocus: FocusRequester? = null,
) {
    val compact = visualHeight < 300.dp
    // 阈值按「视觉高度」判：手机上布局高度被放大过（见 HomeScreen 里的反算），
    // 直接用布局高度会误判。三档分别是：眉行 ~195dp、徽章 ~160dp、副标题 ~235dp。
    // 三档按「内容能不能放下」定，而不是按电视的经验值定：
    // 眉行约需 150dp、徽章约需 150dp、简介要再往上到 230dp 才不挤。
    val showEyebrow = visualHeight >= 150.dp
    val showBadges = visualHeight >= 150.dp
    val showSubtitle = visualHeight >= 230.dp
    val tight = !showBadges
    // 焦点由 HomeScreen 持有（playFocus）：Hero 在 Crossfade 里会随轮播重建，
    // requester 放在这里会随之换实例，外面的"冷启动聚焦"就再也追不上它。
    val localPlayFocus = remember { FocusRequester() }
    val buttonFocus = playFocus ?: localPlayFocus
    // 极慢推镜：20s 一个来回，静止时几乎察觉不到，但画面不会「钉死」
    val kenBurns by rememberInfiniteTransition(label = "hero").animateFloat(
        initialValue = 1f,
        targetValue = 1.045f,
        animationSpec = infiniteRepeatable(
            animation = tween(20_000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "kenBurns",
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp)),
    ) {
        PosterArt(
            title = item.title,
            imageUrl = item.backdropUrl ?: item.posterUrl,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = kenBurns
                    scaleY = kenBurns
                },
        )
        // 全屏一层薄纱：B 站的横版封面经常是高亮度外景/白棚，
        // 直接铺满在深色界面里会「炸」出来，压一层之后画面才归位成背景。
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.12f)))
        // 左侧压暗保证标题可读，但右侧要留出画面本身
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        0f to Color.Black.copy(alpha = 0.88f),
                        0.34f to Color.Black.copy(alpha = 0.62f),
                        0.66f to Color.Black.copy(alpha = 0.08f),
                        1f to Color.Transparent,
                    ),
                ),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.30f),
                        0.40f to Color.Transparent,
                        0.78f to WeftColors.Void.copy(alpha = 0.55f),
                        1f to WeftColors.Void,
                    ),
                ),
        )
        // 左下角极光，让 Hero 有「光从画面里透出来」的层次
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            WeftColors.Accent.copy(alpha = 0.18f),
                            Color.Transparent,
                        ),
                        center = Offset(120f, 900f),
                        radius = 900f,
                    ),
                ),
        )

        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth(0.60f)
                .padding(start = WeftDimen.ScreenPadding, bottom = if (tight) 14.dp else if (compact) 20.dp else 44.dp),
        ) {
            if (showEyebrow) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "本次精选",
                        style = WeftType.Mono.copy(fontSize = 11.sp, letterSpacing = 2.4.sp),
                        color = WeftColors.Accent,
                    )
                    Box(
                        Modifier
                            .width(36.dp)
                            .height(1.dp)
                            .background(WeftColors.Accent.copy(alpha = 0.35f)),
                    )
                }
                Spacer(Modifier.height(if (compact) 8.dp else 14.dp))
            }
            HeroTitle(text = item.title, baseSize = titleSize)
            if (showBadges) {
                Spacer(Modifier.height(12.dp))
                val kind = if (item.live) "直播" else "点播"
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // 源给的 badge 经常就是"直播"，再拼一个同字徽章会并排出现两个"直播"
                    item.badge?.takeIf { it != kind && it.isNotBlank() }?.let { MetaChip(it) }
                    item.year?.let { MetaChip(it.toString()) }
                    MetaChip(kind)
                }
            }
            item.subtitle?.takeIf { showSubtitle }?.let {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = it,
                    style = WeftType.Body,
                    color = WeftColors.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(if (compact) 16.dp else 26.dp))
            // 正在看的那条：门面上直接给「看到哪儿了」。没有这一行，Hero 和一张普通海报
            // 没区别——用户得点进去才知道上次停在哪。
            item.progress?.takeIf { it > 0.01f && !item.live }?.let { progress ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        Modifier
                            .width(if (compact) 140.dp else 190.dp)
                            .height(3.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color.White.copy(alpha = 0.18f)),
                    ) {
                        Box(
                            Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(progress.coerceIn(0f, 1f))
                                .background(
                                    Brush.horizontalGradient(
                                        listOf(WeftColors.Accent, WeftColors.Cyan),
                                    ),
                                ),
                        )
                    }
                    Text(
                        text = "已看 ${(progress * 100).toInt()}%",
                        style = WeftType.Mono.copy(fontSize = 11.sp, letterSpacing = 0.6.sp),
                        color = WeftColors.TextSecondary,
                    )
                }
                Spacer(Modifier.height(if (compact) 12.dp else 16.dp))
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.onPreviewKeyEvent { event ->
                    // 遥控器从首屏大图按 ↓ 应该掉进第一排内容，而不是被几何导航送到左侧导航栏
                    if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown) {
                        onDown()
                        true
                    } else {
                        false
                    }
                },
            ) {
                // 几何导航在首屏这一排并不可靠：真机上「立即播放」按右键焦点不动，
                // 「详情」永远拿不到焦点，遥控器只能用触摸代替。这里把左右键显式连起来。
                val detailFocus = remember { FocusRequester() }
                WeftButton(
                    text = "立即播放",
                    icon = Icons.Rounded.PlayArrow,
                    onClick = onPlay,
                    modifier = Modifier.focusProperties { right = detailFocus },
                    focusRequester = buttonFocus,
                )
                WeftButton(
                    text = "详情",
                    icon = Icons.Rounded.Info,
                    onClick = onDetail,
                    tone = ButtonTone.Ghost,
                    modifier = Modifier.focusProperties { left = buttonFocus },
                    focusRequester = detailFocus,
                )
            }
        }
    }
}

/**
 * Hero 标题。
 *
 * 真机上出现过「给我花钱的男人不会伤／心」这种第二行只剩一个字的折行：标题宽度是固定的，
 * 字号又是固定的，长标题就被自动换行切得很丑。这里用 TextMeasurer 从小到大试几档字号，
 * 挑第一个「一行放得下」或「两行且第二行不短于宽度三分之一」的；都不行时用最小字号省略。
 * 纯前端手段，但它是电视大屏上最显眼的一行字，值得为它多测几次。
 */
@Composable
private fun HeroTitle(text: String, baseSize: TextUnit) {
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val maxWidthPx = constraints.maxWidth
        val size = remember(text, baseSize, maxWidthPx) {
            fitTitleSize(measurer, text, baseSize, maxWidthPx)
        }
        Text(
            text = text,
            style = WeftType.Display.copy(
                fontSize = size,
                lineHeight = size * 1.12f,
                letterSpacing = (-1).sp,
                // B 站横版封面经常是白棚/外景，标题压到亮部会发虚。
                // 不继续压暗整张图（画面会闷），只给文字一层柔和投影，暗底上几乎看不见。
                shadow = Shadow(
                    color = Color.Black.copy(alpha = 0.62f),
                    offset = Offset(0f, 3f),
                    blurRadius = 22f,
                ),
            ),
            color = WeftColors.TextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 见 [HeroTitle]。除首档外每档缩 6%，最多缩到 70%，再小就失去门面的气势。 */
private fun fitTitleSize(
    measurer: TextMeasurer,
    text: String,
    baseSize: TextUnit,
    maxWidthPx: Int,
): TextUnit {
    if (maxWidthPx <= 0) return baseSize
    for (step in listOf(1f, 0.94f, 0.88f, 0.82f, 0.76f, 0.70f)) {
        val size = (baseSize.value * step).sp
        val result = measurer.measure(
            text = AnnotatedString(text),
            style = WeftType.Display.copy(
                fontSize = size,
                lineHeight = size * 1.12f,
                letterSpacing = (-1).sp,
            ),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            constraints = Constraints(maxWidth = maxWidthPx),
        )
        val fitsOneLine = result.lineCount <= 1
        val tailLongEnough =
            result.lineCount == 2 && (result.getLineRight(1) - result.getLineLeft(1)) >= maxWidthPx * 0.34f
        if (fitsOneLine || tailLongEnough) return size
    }
    return (baseSize.value * 0.70f).sp
}

@Composable
private fun HomeSkeleton() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(WeftDimen.ScreenPadding),
    ) {
        Spacer(Modifier.height(70.dp))
        Text(
            text = "本次精选",
            style = WeftType.Mono.copy(fontSize = 11.sp, letterSpacing = 2.4.sp),
            color = WeftColors.Accent,
        )
        Spacer(Modifier.height(12.dp))
        Text("正在连接内容源", style = WeftType.Display, color = WeftColors.TextPrimary)
        Spacer(Modifier.height(8.dp))
        Text("正在织入你的片单…", style = WeftType.Body, color = WeftColors.TextSecondary)
        Spacer(Modifier.height(52.dp))
        dev.waylon.weft.ui.tv.SkeletonRow()
        Spacer(Modifier.height(44.dp))
        dev.waylon.weft.ui.tv.SkeletonRow(wide = true)
    }
}

/** 一行内容区（标题 + 横向卡片），首页分两段渲染，中间夹「继续观看」。 */
@Composable
private fun SectionRowBlock(
    section: FeedSection,
    firstCardRequester: FocusRequester? = null,
    onOpen: (MediaItem) -> Unit,
    vm: HomeViewModel,
) {
    Spacer(Modifier.height(WeftDimen.SectionGap))
    SectionRow(
        title = section.title,
        items = section.items,
        onItemClick = onOpen,
        listState = rememberLazyListState(),
        modifier = Modifier.padding(horizontal = WeftDimen.ScreenPadding),
        onReachEnd = { vm.loadMore(section.key) },
        firstCardRequester = firstCardRequester,
    )
}

/**
 * 首屏推荐位轮播。
 *
 * 不做自动轮播：电视端焦点就在这一屏，自动切图会把用户正在读的标题换掉，
 * 也会让「立即播放」按到另一条上。换成明确的左右切换 + 计数，行为可预测。
 */
@Composable
private fun HeroCarousel(
    items: List<MediaItem>,
    height: Dp,
    visualHeight: Dp,
    titleSize: TextUnit,
    onPlay: (MediaItem) -> Unit,
    onDetail: (MediaItem) -> Unit,
    onDown: () -> Unit = {},
    playFocus: FocusRequester? = null,
) {
    var index by remember(items) { mutableIntStateOf(0) }
    val safeIndex = index.coerceIn(0, items.lastIndex)
    val current = items[safeIndex]
    Box(Modifier.fillMaxWidth()) {
        Crossfade(targetState = current, animationSpec = tween(320), label = "heroFade") { item ->
            Hero(
                item = item,
                height = height,
                visualHeight = visualHeight,
                titleSize = titleSize,
                onPlay = { onPlay(item) },
                onDetail = { onDetail(item) },
                onDown = onDown,
                playFocus = playFocus,
            )
        }
        if (items.size > 1) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = WeftDimen.ScreenPadding, bottom = 26.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                HeroStepButton(text = "‹") { index = (safeIndex - 1 + items.size) % items.size }
                Text(
                    text = "${safeIndex + 1}/${items.size}",
                    style = WeftType.Mono,
                    color = WeftColors.TextPrimary,
                )
                HeroStepButton(text = "›") { index = (safeIndex + 1) % items.size }
            }
        }
    }
}

@Composable
private fun HeroStepButton(text: String, onClick: () -> Unit) {
    FocusableSurface(
        onClick = onClick,
        shape = CircleShape,
        focusScale = 1.08f,
        glow = false,
        modifier = Modifier.size(44.dp),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(text = text, style = WeftType.Title, color = WeftColors.TextPrimary)
        }
    }
}

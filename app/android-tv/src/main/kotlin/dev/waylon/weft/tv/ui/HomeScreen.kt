package dev.waylon.weft.tv.ui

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.AmbientBackdrop
import dev.waylon.weft.ui.tv.ButtonTone
import dev.waylon.weft.ui.tv.ErrorPane
import dev.waylon.weft.ui.tv.MetaChip
import dev.waylon.weft.ui.tv.PosterArt
import dev.waylon.weft.ui.tv.SectionRow
import dev.waylon.weft.ui.tv.WeftButton
import dev.waylon.weft.ui.tv.WideCard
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

    AmbientBackdrop(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 72.dp),
        ) {
            item {
                val featured = state.sections.firstOrNull()?.items?.firstOrNull()
                if (featured != null) {
                    Hero(
                        item = featured,
                        onPlay = { onResume(featured) },
                        onDetail = { onOpen(featured) },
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

            if (state.continueWatching.isNotEmpty()) {
                item {
                    Spacer(Modifier.height(WeftDimen.SectionGap))
                    Column(Modifier.padding(horizontal = WeftDimen.ScreenPadding)) {
                        SectionHeader(title = "继续观看", count = state.continueWatching.size)
                        Spacer(Modifier.height(18.dp))
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(WeftDimen.CardGap),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                        ) {
                            items(state.continueWatching, key = { "h-${it.id}" }) { item ->
                                WideCard(item = item, onClick = { onResume(item) })
                            }
                        }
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

            items(state.sections, key = { it.key }) { section ->
                Spacer(Modifier.height(WeftDimen.SectionGap))
                SectionRow(
                    title = section.title,
                    items = section.items,
                    onItemClick = onOpen,
                    listState = rememberLazyListState(),
                    modifier = Modifier.padding(horizontal = WeftDimen.ScreenPadding),
                )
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
    onPlay: () -> Unit,
    onDetail: () -> Unit,
) {
    // 刻意不自动抢焦点：首页初始焦点交给左侧导航，
    // 否则 LazyColumn 会为了「让按钮可见」整页滚动，首屏 Hero 被切掉。
    val playFocus = remember { FocusRequester() }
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
            .height(468.dp)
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
        // 左侧压暗保证标题可读，但右侧要留出画面本身
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        0f to Color.Black.copy(alpha = 0.88f),
                        0.34f to Color.Black.copy(alpha = 0.50f),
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
                .padding(start = WeftDimen.ScreenPadding, bottom = 44.dp),
        ) {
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
            Spacer(Modifier.height(14.dp))
            Text(
                text = item.title,
                style = WeftType.Display.copy(fontSize = 56.sp, lineHeight = 62.sp, letterSpacing = (-1).sp),
                color = WeftColors.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item.badge?.let { MetaChip(it) }
                item.year?.let { MetaChip(it.toString()) }
                MetaChip(if (item.live) "直播" else "点播")
            }
            item.subtitle?.let {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = it,
                    style = WeftType.Body,
                    color = WeftColors.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(26.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                WeftButton(
                    text = "立即播放",
                    icon = Icons.Rounded.PlayArrow,
                    onClick = onPlay,
                    focusRequester = playFocus,
                )
                WeftButton(text = "详情", icon = Icons.Rounded.Info, onClick = onDetail, tone = ButtonTone.Ghost)
            }
        }
    }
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

package dev.waylon.weft.ui.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.waylon.weft.core.model.Counts
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType

@Composable
fun PosterCard(
    item: MediaItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onFocused: (Boolean) -> Unit = {},
    /** 这张卡被列表回收时的回调：上层用它把"光标在这儿"的记账清掉。 */
    onReleased: () -> Unit = {},
    /**
     * 由应用自己的游标决定高亮，不依赖系统焦点。
     *
     * 电视内容墙走「自持游标」：真机上 requestFocus 会返回成功却不给焦点，
     * 懒网格还会把走远的卡连焦点一起回收，只有 forceFocused 能让高亮跟手指令走。
     */
    forcedFocus: Boolean = false,
    /** 这一层是否持有光标：false 时连系统焦点残留的高亮也一起关掉（避免两个框同时亮）。 */
    active: Boolean = true,
    showBadge: Boolean = true,
    /** 角标用危险色（收藏管理模式的「删除」），默认普通黑底。 */
    badgeDanger: Boolean = false,
    /** 遥控器上要「一键跳到结果墙」，只能靠首卡自己的 requester：LazyGrid 本身 requestFocus 不生效。 */
    focusRequester: androidx.compose.ui.focus.FocusRequester? = null,
    /** 本屏焦点入口：触摸滚过之后第一次按方向键，焦点落到这张卡上。 */
    entryFocus: Boolean = false,
    /** 这张卡在列表里的位置：返回还焦点时用来"落回原位置"（原卡可能已被看过过滤藏掉）。 */
    focusIndex: Int? = null,
    /**
     * 卡片宽度由所在行按「这一段能放几张」反算出来。
     *
     * 以前是写死 190dp：960dp 宽的电视上算下来一屏只有 3 张半，而 85 寸屏的
     * 观看距离足够看清 5～6 张，白浪费了大半屏。手机端则由 SectionRow 算成 4 张左右。
     */
    width: Dp = WeftDimen.PosterWidth,
    /**
     * 封面高度。不传就是竖版海报位（宽 × 1.5 里扣掉文字区）。
     *
     * 首页内容墙改成「用可用高度反推一排的高度」之后，封面按 16:9 横版给：
     * 一屏正好两排整卡 + 第三排露一条边，既看得清也看得多。
     */
    coverHeight: Dp? = null,
    /**
     * 右上角自定义标签（如缓存卡的「剩余 mm:ss」）。非空时替代默认时长角标；
     * 传 null 仍显示时长。由调用方决定何时有意义，组件本身不关心进度语义。
     */
    topEndLabel: String? = null,
) {
    // 窄卡上字号、角标内边距都跟着收一档，否则两行标题会把卡片撑破、角标压住封面主体
    val compactCard = width < 168.dp
    // 大卡（一排 4 张的电视墙）字要跟着放大：85 寸三米外读 13sp 等于没写。
    val bigCard = width >= 300.dp
    val textBlock = if (compactCard) TextBlockCompact else TextBlockHeight
    val cover = coverHeight ?: (width * 1.5f - textBlock)
    val height = cover + textBlock
    val badgePadding = if (compactCard) 7.dp else 10.dp
    // 文字区放在封面下方，而不是压在封面上。
    // 压在图上时，两行标题 + 年份/UP主/播放量大概要吃掉封面下半部分四成，
    // 中文长标题还会在词中间折断、被省略号截掉一半——首屏看上去像一墙被裁过的图。
    // 下面这样：图只负责图，字只负责字，卡片总高度不变，行距节奏也不用改。
    FocusableSurface(
        onClick = onClick,
        modifier = modifier
            .width(width)
            .height(height),
        onFocused = onFocused,
        onReleased = onReleased,
        forceFocused = forcedFocus,
        active = active,
        focusRequester = focusRequester,
        focusKey = item.id.toString(),
        focusIndex = focusIndex,
        entryFocus = entryFocus,
    ) {
        Column(Modifier.fillMaxSize()) {
            // 封面高度写死、文字区留固定高度：用 weight 时文字多占一行就会把卡片撑破，
            // 底线那行「2026 · UP主 · 播放量」正好被裁掉一半。
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(cover),
            ) {
                PosterArt(
                    title = item.title,
                    imageUrl = item.posterUrl,
                    modifier = Modifier.fillMaxSize(),
                )

                val badge = item.badge
                if (item.live) {
                    LiveBadge(modifier = Modifier.align(Alignment.TopEnd).padding(badgePadding))
                } else {
                    if (showBadge && badge != null && badge.isNotBlank()) {
                        Badge(
                            text = badge,
                            danger = badgeDanger,
                            modifier = Modifier.align(Alignment.TopStart).padding(badgePadding),
                        )
                    }
                    // 右上角：有观看进度时显示「剩余」（与观看记录卡一致），否则显示时长。
                    // 时长角标让一屏海报墙看得出哪个是正片、哪个是切片。
                    if (topEndLabel != null) {
                        Badge(
                            text = topEndLabel,
                            modifier = Modifier.align(Alignment.TopEnd).padding(badgePadding),
                        )
                    } else {
                        item.durationMs?.takeIf { it > 0 }?.let {
                            DurationBadge(
                                ms = it,
                                modifier = Modifier.align(Alignment.TopEnd).padding(badgePadding),
                                parts = item.parts,
                            )
                        }
                    }
                    // 播放量压在封面左下角；有观看进度条时上移一行，避免和进度条叠在一起。
                    item.views?.takeIf { it > 0 }?.let { views ->
                        PlayCountBadge(
                            views = views,
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(
                                    start = badgePadding,
                                    bottom = if ((item.progress ?: 0f) > 0f) 8.dp else badgePadding,
                                ),
                        )
                    }
                }

                val progress = item.progress
                if (progress != null && progress > 0f) {
                    Column(Modifier.align(Alignment.BottomStart).fillMaxWidth()) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(3.dp)
                                .background(Color.White.copy(alpha = 0.16f)),
                        )
                        Box(
                            Modifier
                                .fillMaxWidth(progress)
                                .height(3.dp)
                                .background(WeftColors.Accent),
                        )
                    }
                }
            }

            // 文字区单独包一层并加内边距：封面出血到卡片边缘，文字左右留边、底部留白，
            // 否则作者/日期行会贴住卡片底边，被 16dp 圆角切掉下半截（A站无日期时最明显）。
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(
                        start = if (compactCard) 10.dp else 12.dp,
                        end = if (compactCard) 10.dp else 12.dp,
                        top = if (compactCard) 5.dp else 7.dp,
                        bottom = if (compactCard) 6.dp else 8.dp,
                    ),
            ) {
                FittedTitle(
                    text = item.title,
                    baseSize = when {
                        compactCard -> 12.sp
                        bigCard -> 16.sp
                        else -> 13.sp
                    },
                    style = WeftType.Label,
                    color = WeftColors.TextPrimary,
                    maxLines = 2,
                    minScale = 0.9f,
                    // 标题吃掉中间剩余高度，元信息行始终贴文字区底边：标题只有一行时，
                    // 空白落在标题与信息之间，而不是卡片下缘那条浪费空间的黑带。
                    modifier = Modifier.fillMaxWidth().weight(1f),
                )
                Spacer(Modifier.height(2.dp))
                CardMetaLine(
                    item = item,
                    fontSize = if (compactCard) 9.sp else 10.sp,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/**
 * 卡片下方文字区高度：两行标题 + 一行元信息，写死才不会把卡片撑破。
 *
 * 68dp 在搜索结果墙里会把最后那行「2025」切掉半个字（那里卡片更宽、标题更容易排到两行），
 * 76dp 是实测刚好放得下两行标题 + 元信息一行、又不至于让封面明显变矮的值。
 */
private val TextBlockHeight = WeftDimen.CardTextBlock

/** 窄卡（电视上一行 5 张那种）的文字区：两行小标题 + 一行元信息，62dp 刚好。 */
private val TextBlockCompact = 62.dp

/** 宽卡的标题 + 元信息两行：比窄卡矮一档，16:9 封面才不会被文字吃掉比例。 */
private val WideTextBlockHeight = 50.dp

/** 次要窄条（详情页底栏）的文字区：只一行标题。 */
private val CompactTextBlockHeight = 26.dp

@Composable
fun WideCard(
    item: MediaItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onFocused: (Boolean) -> Unit = {},
    // 手机横屏整屏只有电视的 3/4 高，卡片保持电视尺寸时首屏放不下一整行，
    // 露半张卡的观感就是"没做完"。这里给的是**封面**高度，文字区在下面另算。
    height: Dp = WeftDimen.WideCardHeight,
    focusRequester: FocusRequester? = null,
    entryFocus: Boolean = false,
    focusIndex: Int? = null,
    // 观看记录卡自己在同一位置写「剩余」，两枚角标叠在一起会糊成一团数字。
    durationBadge: Boolean = true,
    /**
     * 次要用途的窄条（详情页底栏的相关推荐）只要一行标题。
     * 两行标题 + 年份/UP 主的 50dp 文字区，会把这条常驻底栏撑到正文吃不消的厚度。
     */
    compactText: Boolean = false,
) {
    val cardWidth = WeftDimen.WideCardWidth * (height.value / WeftDimen.WideCardHeight.value)
    val textBlock = if (compactText) CompactTextBlockHeight else WideTextBlockHeight
    FocusableSurface(
        onClick = onClick,
        focusRequester = focusRequester,
        focusKey = item.id.toString(),
        focusIndex = focusIndex,
        entryFocus = entryFocus,
        modifier = modifier
            .width(cardWidth)
            .height(height + textBlock),
        onFocused = onFocused,
    ) {
        Column(Modifier.fillMaxSize()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(height),
            ) {
                PosterArt(
                    title = item.title,
                    imageUrl = item.backdropUrl ?: item.posterUrl,
                    modifier = Modifier.fillMaxSize(),
                )
                if (item.live) {
                    LiveBadge(modifier = Modifier.align(Alignment.TopEnd).padding(10.dp))
                } else {
                    // 宽卡是首页的直播/大图行用，但同一条内容也可能不是直播；
                    // 时长角标跟窄卡保持一致，用户不用在两套卡片之间重新学怎么看。
                    val duration = item.durationMs?.takeIf { it > 0 && durationBadge }
                    duration?.let {
                        DurationBadge(
                            ms = it,
                            modifier = Modifier.align(Alignment.TopEnd).padding(10.dp),
                            parts = item.parts,
                        )
                    }
                    item.views?.takeIf { it > 0 }?.let { views ->
                        PlayCountBadge(
                            views = views,
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(
                                    start = 10.dp,
                                    bottom = if ((item.progress ?: 0f) > 0f) 8.dp else 10.dp,
                                ),
                        )
                    }
                }

                val progress = item.progress
                if (progress != null && progress > 0f) {
                    Column(Modifier.align(Alignment.BottomStart).fillMaxWidth()) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(3.dp)
                                .background(Color.White.copy(alpha = 0.16f)),
                        )
                        Box(
                            Modifier
                                .fillMaxWidth(progress)
                                .height(3.dp)
                                .background(WeftColors.Accent),
                        )
                    }
                }
            }

            // 文字不再压在封面上：同一页里两种卡片各写一套排版，
            // 阅读节奏会跟着行距来回跳，看着像两拨人拼起来的页面。
            // 文字区统一左右 / 底部内边距，避免作者行贴圆角底边被切。
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(start = 12.dp, end = 12.dp, top = 7.dp, bottom = 6.dp),
            ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (item.live) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = WeftColors.Accent,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                }
                FittedTitle(
                    text = item.title,
                    baseSize = 14.sp,
                    style = WeftType.Label,
                    color = WeftColors.TextPrimary,
                    maxLines = 1,
                    minScale = 0.9f,
                    modifier = Modifier.weight(1f),
                )
            }
                if (!compactText) {
                    // 元信息贴文字区底边：标题与信息之间的弹性留白是呼吸间距，不是卡片下缘黑带。
                    Spacer(Modifier.weight(1f))
                    CardMetaLine(
                        item = item,
                        fontSize = 11.sp,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

/** 封面左下角的播放量角标：指标压在图上，不占用下方本来就窄的文字行。 */
@Composable
fun PlayCountBadge(views: Long, modifier: Modifier = Modifier) {
    val label = Counts.short(views)
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color.Black.copy(alpha = 0.62f))
            .padding(horizontal = 7.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.PlayArrow,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.92f),
            modifier = Modifier.size(11.dp),
        )
        Text(
            text = label,
            style = WeftType.Mono.copy(fontSize = 10.sp),
            color = Color.White.copy(alpha = 0.92f),
        )
    }
}

/**
 * 卡片底部元信息行：作者（弹性省略）· 完整年月日（固定不压缩）。
 *
 * 新源把作者/播放/日期放在结构化字段里；只有旧源还把信息拼在 [MediaItem.subtitle]，
 * 那时整行回退到「年份 · 副标题」，保证 A站之外的源不丢信息、也不重复显示。
 * 播放量统一由封面的 [PlayCountBadge] 承载，这里不再占宽度。
 */
@Composable
fun CardMetaLine(item: MediaItem, fontSize: TextUnit, modifier: Modifier = Modifier) {
    val author = item.author?.trim()?.sanitizeDisplayText()?.takeIf { it.isNotEmpty() }
    val date = cardDate(item.publishedAt) ?: item.year?.toString()
    val hasStructured = item.author != null || item.views != null || item.publishedAt != null

    if (!hasStructured) {
        val fallback = listOfNotNull(
            item.year?.toString(),
            item.subtitle?.takeIf { it.isNotBlank() && !it.equals(item.title, ignoreCase = true) },
        ).joinToString(" · ").takeIf { it.isNotBlank() }?.sanitizeDisplayText()
        if (fallback != null) {
            Text(
                text = fallback,
                style = WeftType.Mono.copy(fontSize = fontSize),
                color = WeftColors.TextSecondary.copy(alpha = 0.75f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = modifier,
            )
        }
        return
    }

    if (author == null && date == null) return

    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        if (author != null) {
            Text(
                text = author,
                style = WeftType.Label.copy(fontSize = fontSize),
                color = WeftColors.TextSecondary.copy(alpha = 0.9f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
        if (author != null && date != null) {
            Text(
                text = "·",
                style = WeftType.Mono.copy(fontSize = fontSize),
                color = WeftColors.TextSecondary.copy(alpha = 0.5f),
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
        if (date != null) {
            Text(
                text = date,
                style = WeftType.Mono.copy(fontSize = fontSize),
                color = WeftColors.TextSecondary.copy(alpha = 0.7f),
                maxLines = 1,
            )
        }
    }
}

/** 后端日期可能是 `yyyy-MM-dd` 或带时间/斜杠；统一截成年月日，认不出就返回 null（回退年份）。 */
private fun cardDate(raw: String?): String? {
    val d = raw?.trim()
        ?.substringBefore('T')
        ?.substringBefore(' ')
        ?.replace('/', '-')
        .orEmpty()
    return if (d.length >= 10 && d[4] == '-' && d[7] == '-') d.take(10) else null
}

@Composable
fun Badge(text: String, modifier: Modifier = Modifier, danger: Boolean = false) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(
                if (danger) WeftColors.Danger.copy(alpha = 0.92f)
                // 信息角标压在封面图上，而封面常含大字标题或亮部；底色与文字对比度对齐
                // DurationBadge（0.72 黑 + 近白字），避免「剩余 10:44」「已缓存」等长角标
                // 和封面文字叠在一起发灰、难以辨认。危险角标仍是红底深字。
                else Color.Black.copy(alpha = 0.72f),
            )
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            text = text,
            style = WeftType.Mono,
            color = if (danger) WeftColors.Void else Color.White.copy(alpha = 0.92f),
            // 来源角标可能是较长的全名（如 Internet Archive），单行省略，避免换行把角标撑高。
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 时长角标。时长未知时不显示——宁可少一个角标，也不要一个「--:--」。
 * 超过一小时的按 h:mm:ss 给，避免「97:12」这种读不出量级写法。
 *
 * [parts] 是分 P 数。合集的总时长经常是十几二十小时（63 集的教程 = 21:21:24），
 * 那个数字放在卡片上没人能读，改显示「63P」——B 站自己也是这么标的。
 */
@Composable
fun DurationBadge(ms: Long, modifier: Modifier = Modifier, parts: Int? = null) {
    val totalSec = (ms / 1000).coerceAtLeast(0)
    val label = when {
        parts != null && parts > 1 && totalSec >= 3600 -> "${parts}P"
        // 拿不到 P 数但时长离谱（十几小时）：只报量级，别把 21:21:24 摆到卡片上
        totalSec >= 36_000 -> "${totalSec / 3600}h"
        totalSec >= 3600 -> "%d:%02d:%02d".format(totalSec / 3600, (totalSec % 3600) / 60, totalSec % 60)
        else -> "%d:%02d".format(totalSec / 60, totalSec % 60)
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color.Black.copy(alpha = 0.62f))
            .padding(horizontal = 7.dp, vertical = 2.dp),
    ) {
        Text(text = label, style = WeftType.Mono, color = Color.White.copy(alpha = 0.92f))
    }
}

@Composable
fun LiveBadge(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(WeftColors.Danger.copy(alpha = 0.9f))
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(text = "LIVE", style = WeftType.Mono, color = Color.White)
    }
}

/**
 * 观看记录卡：宽卡 + 右上角「剩余 mm:ss」。
 *
 * 之前「我的」页把片名又写在卡片右边一遍，等于同一句话出现两次；
 * 真正需要一眼看到的是"还剩多少"，所以把它压成一个角标，卡片本身不动。
 */
@Composable
fun HistoryCard(
    item: MediaItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onFocused: (Boolean) -> Unit = {},
    focusIndex: Int? = null,
    focusRequester: androidx.compose.ui.focus.FocusRequester? = null,
    /** 管理模式：右上角换成危险「删除」角标并隐藏「剩余时间」；点击由外部决定为删除。 */
    manageMode: Boolean = false,
) {
    Box(modifier = modifier.width(WeftDimen.WideCardWidth).height(WeftDimen.WideCardHeight)) {
        WideCard(
            item = item,
            onClick = onClick,
            onFocused = onFocused,
            durationBadge = false,
            focusIndex = focusIndex,
            focusRequester = focusRequester,
        )
        if (manageMode) {
            // 删除角标统一放左上角，与收藏 / 缓存网格卡的管理态位置一致；
            // 右上角固定留给「剩余时间」，避免两枚角标在同一位置切换。
            Badge(
                text = "删除",
                danger = true,
                modifier = Modifier.align(Alignment.TopStart).padding(10.dp),
            )
        } else {
            formatRemainingLabel(item.durationMs, item.progress ?: 0f)?.let { label ->
                Badge(
                    text = label,
                    modifier = Modifier.align(Alignment.TopEnd).padding(10.dp),
                )
            }
        }
    }
}

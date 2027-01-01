package dev.waylon.weft.tv.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.waylon.weft.core.playback.HotMoment
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.FocusableSurface

@Composable
internal fun BottomBar(
    actions: List<OsdAction>,
    selectedIndex: Int,
    positionMs: Long,
    durationMs: Long,
    bufferedMs: Long,
    live: Boolean,
    hotMoments: List<HotMoment> = emptyList(),
    onJumpTo: (Long) -> Unit = {},
    onSeek: ((Long) -> Unit)? = null,
    /** 遥控器落在第几个高能时间点上；-1 表示焦点还在下面那排按钮上。 */
    selectedHotIndex: Int = -1,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    0.26f to Color.Black.copy(alpha = 0.45f),
                    0.62f to Color.Black.copy(alpha = 0.82f),
                    1f to Color.Black.copy(alpha = 0.97f),
                ),
            )
            // 控制条以前总高约 160dp（540dp 高的电视上占三成），用户的原话是
            // "下面的按钮太大，占了 1/4 屏幕"。这里把上下留白、行距、按钮一起收，
            // 目标是 ~120dp（两成出头），既保住"两米外看得清"，又把画面还回去。
            .padding(start = 48.dp, end = 48.dp, top = 12.dp, bottom = 12.dp),
    ) {
        // 高能时刻：进度条上方一行，按下去直接跳到那一刻。
        // 长录播用遥控器拖进度条是折磨，这一行是"从哪开始看"的答案。
        if (!live && hotMoments.isNotEmpty()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    // 只写"弹幕最密的 3 处"用户不知道能不能按——电视上没有第二只手去点。
                    // 提示里必须出现按键，才有人会按一次 ↑。
                    text = when {
                        selectedHotIndex >= 0 -> "高能 · 确认键跳转"
                        hotMoments.size == 1 -> "高能 · 按 ↑ 跳到最刷屏处"
                        else -> "高能 · 按 ↑ 走向最热的 ${hotMoments.size} 处"
                    },
                    style = WeftType.Mono.copy(fontSize = 11.sp, letterSpacing = 1.2.sp),
                    color = WeftColors.Accent,
                )
                hotMoments.forEachIndexed { index, moment ->
                    FocusableSurface(
                        onClick = { onJumpTo(moment.startMs) },
                        modifier = Modifier.height(30.dp),
                        shape = RoundedCornerShape(50),
                        focusScale = 1.02f,
                        glow = false,
                        focusBorderColor = Color.White,
                        forceFocused = index == selectedHotIndex,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxHeight()
                                .background(Color.White.copy(alpha = 0.10f))
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = formatTime(moment.startMs),
                                style = WeftType.Mono.copy(fontSize = 12.sp),
                                color = WeftColors.TextPrimary,
                            )
                            Text(
                                text = "${moment.count}",
                                style = WeftType.Mono.copy(fontSize = 11.sp),
                                color = Color.White.copy(alpha = 0.55f),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (live) {
                // 直播没有可拖动的时间轴：不显示走动的已播时间、进度填充与拖动圆点，
                // 只保留右侧 LIVE 标识，避免用户误以为能快进或拖动进度。
                Spacer(Modifier.weight(1f))
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(RoundedCornerShape(50))
                        .background(WeftColors.Danger),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "直播",
                    style = WeftType.Mono.copy(fontSize = 14.sp),
                    color = WeftColors.Danger,
                    maxLines = 1,
                    softWrap = false,
                )
            } else {
                Text(
                    text = formatTime(positionMs),
                    style = WeftType.Mono.copy(fontSize = 14.sp),
                    color = Color.White.copy(alpha = 0.92f),
                    maxLines = 1,
                    softWrap = false,
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 18.dp),
                ) {
                    ProgressBar(
                        positionMs = positionMs,
                        durationMs = durationMs,
                        bufferedMs = bufferedMs,
                        live = live,
                        onSeek = onSeek,
                    )
                }
                Text(
                    text = formatTime(durationMs),
                    style = WeftType.Mono.copy(fontSize = 14.sp),
                    color = Color.White.copy(alpha = 0.72f),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            actions.forEachIndexed { index, action ->
                if (action.trailing) return@forEachIndexed
                ControlButton(
                    icon = action.icon,
                    label = action.label,
                    primary = action.primary,
                    selected = index == selectedIndex,
                    onClick = action.onClick,
                )
            }
            Spacer(Modifier.weight(1f))
            actions.forEachIndexed { index, action ->
                if (!action.trailing) return@forEachIndexed
                ControlButton(
                    icon = action.icon,
                    label = action.label,
                    primary = action.primary,
                    selected = index == selectedIndex,
                    onClick = action.onClick,
                )
            }
        }
    }
}

/**
 * 贴屏幕最底的那条细线进度。
 *
 * 控制条一收起，用户就彻底不知道"放到哪儿了、还剩多少"——只能靠再按一次遥控器把
 * 整块控制条叫出来，看片时很打断。这条线一直贴着底边（不挡画面、不参与焦点），
 * 控制条亮起来时它自动让位，因为那时下面已经有一条可拖的大进度条了。
 */
@Composable
internal fun SeekHairline(
    positionMs: Long,
    durationMs: Long,
    bufferedMs: Long,
    accent: Color,
) {
    if (durationMs <= 0L) return
    val fraction by animateFloatAsState(
        targetValue = (positionMs.toFloat() / durationMs).coerceIn(0f, 1f),
        animationSpec = tween(400),
        label = "hairline",
    )
    val buffered by animateFloatAsState(
        targetValue = (bufferedMs.toFloat() / durationMs).coerceIn(0f, 1f),
        animationSpec = tween(400),
        label = "hairlineBuffered",
    )
    val h = 3.dp
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(h)
            .background(Color.White.copy(alpha = 0.14f)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(buffered)
                .fillMaxHeight()
                .background(Color.White.copy(alpha = 0.3f)),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth(fraction)
                .fillMaxHeight()
                .background(accent),
        )
    }
}

@Composable
internal fun ProgressBar(
    positionMs: Long,
    durationMs: Long,
    bufferedMs: Long,
    live: Boolean,
    onSeek: ((Long) -> Unit)? = null,
) {
    val fraction = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val bufferedFraction = if (durationMs > 0) (bufferedMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val animatedFraction by animateFloatAsState(
        targetValue = fraction,
        animationSpec = tween(280),
        label = "progress",
    )
    val trackColor = Color.White.copy(alpha = 0.26f)

    // 触摸屏上进度条是"唯一的定位手段"（遥控器可以按左右键），必须能拖、能点。
    // 拖动期间用 dragFraction 顶替动画值，松手才真正 seek —— 否则每一帧都在跳，
    // 解码器会被 seek 淹没，画面卡住不动。
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    val seekable = onSeek != null && durationMs > 0 && !live
    val shownFraction = dragFraction ?: animatedFraction
    val dragging = dragFraction != null
    // 触摸命中区比视觉轨道高得多：18dp 的轨道用手指点不中，这里给到 34dp
    val hitHeight = if (seekable) 34.dp else 18.dp
    val barHeight = if (dragging) 6.dp else 4.dp

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(hitHeight)
            .then(
                if (!seekable) Modifier else Modifier
                    .pointerInput(durationMs) {
                        detectTapGestures { offset ->
                            val f = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                            onSeek.invoke((f * durationMs).toLong())
                        }
                    }
                    .pointerInput(durationMs) {
                        detectDragGestures(
                            onDragStart = { offset ->
                                dragFraction = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                            },
                            onDrag = { change, _ ->
                                change.consume()
                                dragFraction = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                            },
                            onDragEnd = {
                                dragFraction?.let { f -> onSeek.invoke((f * durationMs).toLong()) }
                                dragFraction = null
                            },
                            onDragCancel = { dragFraction = null },
                        )
                    },
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(barHeight)
                .clip(RoundedCornerShape(50))
                .background(trackColor),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth(bufferedFraction)
                .height(barHeight)
                .clip(RoundedCornerShape(50))
                .background(Color.White.copy(alpha = 0.40f)),
        )
        if (shownFraction > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(shownFraction)
                    .height(barHeight)
                    .clip(RoundedCornerShape(50))
                    .background(
                        if (live) {
                            Brush.horizontalGradient(listOf(WeftColors.Danger, WeftColors.Danger))
                        } else {
                            Brush.horizontalGradient(listOf(WeftColors.AccentDeep, WeftColors.Accent))
                        },
                    ),
            )
        }
        // 拖动时把「已播部分」的尾巴收起来，避免缩略图的圆点跟着缩略图宽度抖动
        if (shownFraction > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(shownFraction)
                    .height(hitHeight),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Box(
                    Modifier
                        .size(if (dragging) 19.dp else 15.dp)
                        .drawBehind {
                            drawCircle(
                                brush = Brush.radialGradient(
                                    listOf(WeftColors.Accent.copy(alpha = 0.55f), Color.Transparent),
                                ),
                                radius = size.minDimension,
                            )
                        }
                        .clip(RoundedCornerShape(50))
                        .background(Color.White),
                )
            }
        }
        // 拖动中的时间气泡：手指挡住轨道，时间得抬到上面去
        dragFraction?.let { f ->
            Box(
                modifier = Modifier
                    .fillMaxWidth(f)
                    .height(hitHeight),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Box(
                    modifier = Modifier
                        .offset(x = 22.dp, y = (-30).dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color(0xF20B0E13))
                        .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(50))
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                ) {
                    Text(
                        text = formatTime((f * durationMs).toLong()),
                        style = WeftType.Mono.copy(fontSize = 14.sp),
                        color = Color.White,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

@Composable
internal fun ControlButton(
    icon: ImageVector,
    label: String,
    primary: Boolean = false,
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(50)
    // 手机（密度被压到 0.78）上按钮要顶到 44dp 左右手指才按得稳；
    // 电视 540dp 高，40dp 已经是"看得清、按得准"的上限——再大就吃掉小半个屏幕画面。
    val onPhone = dev.waylon.weft.tv.ui.LocalUiScale.current < 0.95f
    val btnHeight = if (onPhone) 42.dp else 34.dp
    val bg = if (primary) WeftColors.Accent else Color.White.copy(alpha = 0.10f)
    val fg = if (primary) WeftColors.Void else WeftColors.TextPrimary

    FocusableSurface(
        onClick = onClick,
        modifier = Modifier.height(btnHeight),
        shape = shape,
        focusScale = 1.05f,
        glow = false,
        focusBorderColor = if (primary) Color.White else WeftColors.Accent,
        forceFocused = selected,
    ) {
        Row(
            modifier = Modifier
                .clip(shape)
                .background(bg)
                .padding(horizontal = 13.dp)
                .height(btnHeight),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = fg,
                modifier = Modifier.size(if (onPhone) 17.dp else 15.dp),
            )
            Text(
                text = label,
                style = WeftType.Label.copy(fontSize = if (onPhone) 14.sp else 12.5.sp, letterSpacing = 0.2.sp),
                color = fg,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

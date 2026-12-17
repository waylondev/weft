package dev.waylon.weft.ui.tv

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType

@Composable
fun LoadingPane(modifier: Modifier = Modifier, label: String = "正在织入内容…") {
    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(color = WeftColors.Accent, strokeWidth = 3.dp)
        Spacer(Modifier.height(18.dp))
        Text(text = label, style = WeftType.Label, color = WeftColors.TextSecondary)
    }
}

@Composable
fun ErrorPane(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 64.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = Icons.Rounded.WifiOff,
            contentDescription = null,
            tint = WeftColors.TextSecondary,
            modifier = Modifier.size(40.dp),
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = message,
            style = WeftType.Body,
            color = WeftColors.TextSecondary,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))
        WeftButton(text = "重试", icon = Icons.Rounded.Refresh, onClick = onRetry, tone = ButtonTone.Ghost)
    }
}

@Composable
fun EmptyPane(
    title: String,
    hint: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 64.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text = title, style = WeftType.Title, color = WeftColors.TextPrimary)
        Spacer(Modifier.height(10.dp))
        Text(
            text = hint,
            style = WeftType.Body,
            color = WeftColors.TextSecondary,
            textAlign = TextAlign.Center,
        )
    }
}

/** 骨架屏：用呼吸动画代替转圈，避免首屏空白刺眼。 */
@Composable
fun SkeletonRow(modifier: Modifier = Modifier, wide: Boolean = false) {
    val transition = rememberInfiniteTransition(label = "skeleton")
    val alpha by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 0.55f,
        animationSpec = infiniteRepeatable(
            animation = tween(900),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "skeletonAlpha",
    )
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(WeftDimen.CardGap)) {
        repeat(7) {
            Box(
                modifier = Modifier
                    .width(if (wide) WeftDimen.WideCardWidth else WeftDimen.PosterWidth)
                    .height(if (wide) WeftDimen.WideCardHeight else WeftDimen.PosterHeight)
                    .clip(RoundedCornerShape(WeftDimen.RadiusCard))
                    .background(WeftColors.SurfaceHigh)
                    .alpha(alpha),
            )
        }
    }
}

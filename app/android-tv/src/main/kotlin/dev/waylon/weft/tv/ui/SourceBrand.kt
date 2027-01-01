package dev.waylon.weft.tv.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.RssFeed
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.waylon.weft.tv.R

/**
 * 站点品牌色：只用于「这是哪个源」的识别徽标，不参与主操作配色（主色仍是 accent 青）。
 * 已知源用各自官方 / 稳定的品牌色，未知源按 id 稳定取色，保证新源接入后徽标不重样、不造假。
 */
internal fun sourceBrandColor(providerId: String): Color = when (providerId) {
    "bili" -> Color(0xFFFB7299)
    "acfun" -> Color(0xFFFF4D5E)
    "peertube" -> Color(0xFFF05A28)
    "archive" -> Color(0xFF6E7B8B)
    "playlist" -> Color(0xFF38BDF8)
    "subscription" -> Color(0xFF7C6BFF)
    "demo" -> Color(0xFF8A90A6)
    else -> BRAND_PALETTE[(providerId.hashCode() and 0x7fffffff) % BRAND_PALETTE.size]
}

private val BRAND_PALETTE = listOf(
    Color(0xFF7C6BFF),
    Color(0xFFFFB65C),
    Color(0xFF4FD3FF),
    Color(0xFF5BE0BE),
    Color(0xFFFF8A6B),
)

/** 已知源的官方图形标识（白色矢量）；没有内置素材的源走 [sourceLogoVector]，再不行才首字兜底。 */
private fun sourceLogoRes(providerId: String): Int? = when (providerId) {
    "bili" -> R.drawable.ic_source_bili
    "acfun" -> R.drawable.ic_source_acfun
    else -> null
}

/**
 * 没有官方 logo 素材的源，用统一线性图标表达其能力 / 形态，与官方 logo 共用同一套
 * 「品牌实色底 + 白色图形」语言，避免首页源行、设置源管理里只剩首字占位。
 * 图标只表义，不冒充官方商标。
 */
private fun sourceLogoVector(providerId: String): ImageVector? = when (providerId) {
    "peertube" -> Icons.Rounded.Hub
    "archive" -> Icons.Rounded.Archive
    "playlist" -> Icons.Rounded.PlaylistPlay
    "subscription" -> Icons.Rounded.RssFeed
    "demo" -> Icons.Rounded.Movie
    else -> null
}

/**
 * 站点徽标：已知源显示官方图形 logo，其余显示统一能力图标；都没有时才用
 * 「品牌色淡底 + 显示名首字」兜底，保证新源接入不空白。
 *
 * [corner] 同时控制 logo 方块与字母兜底方块的圆角。
 */
@Composable
internal fun SourceMark(
    providerId: String,
    displayName: String,
    modifier: Modifier = Modifier,
    size: Dp = 22.dp,
    corner: Dp = 7.dp,
) {
    val logoRes = sourceLogoRes(providerId)
    val logoVector = sourceLogoVector(providerId)
    if (logoRes != null || logoVector != null) {
        // 官方 App 图标式：品牌实色圆角底 + 白色图形，远看是彩色品牌图标，
        // 而不是「色块里放一个字母」的占位。
        Box(
            modifier = modifier
                .size(size)
                .clip(RoundedCornerShape(corner))
                .background(sourceBrandColor(providerId)),
            contentAlignment = Alignment.Center,
        ) {
            if (logoRes != null) {
                Image(
                    painter = painterResource(logoRes),
                    // 相邻胶囊已有站名文字，这里是装饰图形，避免读屏把站名念两遍。
                    contentDescription = null,
                    modifier = Modifier.size(size * 0.72f),
                    contentScale = ContentScale.Fit,
                    colorFilter = ColorFilter.tint(Color.White),
                )
            } else {
                Icon(
                    imageVector = logoVector!!,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(size * 0.66f),
                )
            }
        }
        return
    }

    val color = sourceBrandColor(providerId)
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(corner))
            .background(color.copy(alpha = 0.18f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = displayName.trim().firstOrNull()?.toString() ?: "?",
            color = color,
            fontSize = (size.value * 0.52f).sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

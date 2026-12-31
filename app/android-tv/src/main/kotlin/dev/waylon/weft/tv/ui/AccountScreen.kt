package dev.waylon.weft.tv.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.ButtonTone
import dev.waylon.weft.ui.tv.FocusableSurface
import dev.waylon.weft.ui.tv.WeftButton

/**
 * 账号页：电视端扫码登录。
 *
 * 电视的交互限制决定了这里只能是「扫」，不是「输」：
 * 手机上已经登录哔哩哔哩的人，扫一下即可把登录态带到电视上。
 */
@Composable
fun AccountScreen(vm: AccountViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(WeftColors.Void)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = WeftDimen.ScreenPadding),
    ) {
        Spacer(Modifier.height(22.dp))
        Text("账号", style = WeftType.Display.copy(fontSize = 34.sp), color = WeftColors.TextPrimary)
        Spacer(Modifier.height(6.dp))
        Text(
            text = "扫码登录${vm.providerName}",
            style = WeftType.Body,
            color = WeftColors.TextSecondary,
        )

        Spacer(Modifier.height(20.dp))
        if (state.loggedIn) {
            LoggedInPanel(state, onLogout = vm::logout)
        } else {
            ScanPanel(state, onRefresh = vm::requestQr, providerName = vm.providerName)
        }

        // 仅展示源自己给出的能力 / 限制提示（如画质边界）；没有就不占行，不写通用免责长句。
        val hint = vm.loginHint
        if (!hint.isNullOrBlank()) {
            Spacer(Modifier.height(16.dp))
            Text(
                text = hint,
                style = WeftType.Mono.copy(fontSize = 13.sp),
                color = WeftColors.TextDisabled,
                maxLines = 4,
            )
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun ScanPanel(
    state: AccountViewModel.UiState,
    onRefresh: () -> Unit,
    providerName: String,
) {
    // 二维码尺寸跟着可用宽度走：1080p 上是 340dp，640x360dp 的盒子上自动缩到 ~210dp，
    // 右侧说明列也保留最小可读宽度，不再被挤成单字一行。
    BoxWithConstraints {
    // 窄屏（逻辑宽度 < 480dp，低端盒子）：横排会把说明列挤成单字竖排，改上下结构
    val compact = maxWidth < 480.dp
    // 横屏电视高度有限，而本容器在 verticalScroll 内 maxHeight=Infinity，不能用它约束；
    // 直接按屏幕逻辑高度给二维码封顶，保证首屏完整看到二维码和按钮，不必滚动寻找。
    val screenHeightDp = LocalConfiguration.current.screenHeightDp.dp
    val qrSize = if (compact) {
        minOf(200.dp, maxWidth * 0.6f).coerceAtLeast(140.dp)
    } else {
        minOf(300.dp, maxWidth * 0.38f, screenHeightDp - 188.dp).coerceAtLeast(168.dp)
    }
    val gap = minOf(44.dp, maxWidth * 0.05f)
    if (compact) {
        Column {
            Box(
                modifier = Modifier
                    .size(qrSize)
                    .clip(RoundedCornerShape(WeftDimen.RadiusPanel))
                    .background(androidx.compose.ui.graphics.Color.White),
                contentAlignment = Alignment.Center,
            ) {
                val qr = state.qrContent
                if (qr != null) {
                    val bitmap = remember(qr) { QrCode.render(qr, 600) }
                    Image(
                        bitmap = bitmap,
                        contentDescription = "${providerName}登录二维码",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.size(qrSize * 0.86f),
                    )
                } else if (state.generating) {
                    CircularProgressIndicator(color = WeftColors.AccentDeep, strokeWidth = 3.dp)
                } else {
                    Text("二维码不可用", style = WeftType.Title.copy(fontSize = 16.sp), color = WeftColors.Void)
                }
            }
            Spacer(Modifier.height(16.dp))
            StatusLine(state)
            Spacer(Modifier.height(12.dp))
            val compactFocus = remember { FocusRequester() }
            LaunchedEffect(Unit) { runCatching { compactFocus.requestFocus() } }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                WeftButton(
                    text = "重新获取",
                    icon = Icons.Rounded.Refresh,
                    tone = ButtonTone.Primary,
                    onClick = onRefresh,
                    focusRequester = compactFocus,
                )
            }
        }
        return@BoxWithConstraints
    }
    Row(verticalAlignment = Alignment.Top) {
        // 二维码必须是纯白底：任何玻璃 Blur 都会让摄像头对不上焦
        Box(
            modifier = Modifier
                .size(qrSize)
                .clip(RoundedCornerShape(WeftDimen.RadiusPanel))
                .background(androidx.compose.ui.graphics.Color.White),
            contentAlignment = Alignment.Center,
        ) {
            val qr = state.qrContent
            if (qr != null) {
                val bitmap = remember(qr) { QrCode.render(qr, 720) }
                Image(
                    bitmap = bitmap,
                    contentDescription = "${providerName}登录二维码",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(qrSize * 0.88f),
                )
            } else if (state.generating) {
                CircularProgressIndicator(color = WeftColors.AccentDeep, strokeWidth = 3.dp)
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("二维码不可用", style = WeftType.Title.copy(fontSize = 18.sp), color = WeftColors.Void)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "点右侧「重新获取」",
                        style = WeftType.Mono.copy(fontSize = 13.sp),
                        color = WeftColors.Void.copy(alpha = 0.6f),
                    )
                }
            }
        }

        Spacer(Modifier.width(gap))

        Column(Modifier.weight(1f)) {
            StatusLine(state)
            Spacer(Modifier.height(14.dp))
            Step(1, "打开手机${providerName} App")
            Step(2, "右上角「扫一扫」，对准左侧二维码")
            Step(3, "在手机上确认登录，本页会自动跳转")

            Spacer(Modifier.height(18.dp))
            val primaryFocus = remember { FocusRequester() }
            // 进页面就把焦点落在主按钮上：否则焦点留在左侧导航，用户会以为"点了没反应"
            LaunchedEffect(Unit) {
                runCatching { primaryFocus.requestFocus() }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                WeftButton(
                    text = "重新获取",
                    icon = Icons.Rounded.Refresh,
                    tone = ButtonTone.Primary,
                    onClick = onRefresh,
                    focusRequester = primaryFocus,
                )
            }
        }
    }
    }
}

@Composable
private fun StatusLine(state: AccountViewModel.UiState) {
    val color = when (state.tone) {
        AccountViewModel.Tone.Ok -> WeftColors.Accent
        AccountViewModel.Tone.Warn -> WeftColors.Amber
        AccountViewModel.Tone.Info -> WeftColors.TextPrimary
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = state.status,
            style = WeftType.Title.copy(fontSize = 20.sp, fontWeight = FontWeight.Medium),
            color = color,
            maxLines = 2,
            lineHeight = 28.sp,
        )
    }
}

@Composable
private fun Step(index: Int, text: String) {
    Row(
        modifier = Modifier.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(CircleShape)
                .background(WeftColors.SurfaceHigh),
            contentAlignment = Alignment.Center,
        ) {
            Text("$index", style = WeftType.Mono.copy(fontSize = 13.sp), color = WeftColors.Accent)
        }
        Spacer(Modifier.width(12.dp))
        Text(text, style = WeftType.Body.copy(fontSize = 16.sp), color = WeftColors.TextSecondary)
    }
}

@Composable
private fun LoggedInPanel(state: AccountViewModel.UiState, onLogout: () -> Unit) {
    // nav 偶发失败时 user 为空，但凭证是有效的：照样显示已登录面板，不留白屏
    val user = state.user
    val name = user?.name?.takeIf { it.isNotBlank() } ?: "已登录" 
    val logoutFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { logoutFocus.requestFocus() } }
    FocusableSurface(
        onClick = {},
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(WeftDimen.RadiusPanel),
        focusScale = 1.0f,
        glow = false,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(
                        listOf(WeftColors.SurfaceHigh, WeftColors.Surface),
                    ),
                )
                .padding(horizontal = 28.dp, vertical = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(88.dp)
                    .clip(CircleShape)
                    .background(WeftColors.SurfaceHigh),
                contentAlignment = Alignment.Center,
            ) {
                if (!user?.avatarUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = user.avatarUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth()
                            .clip(CircleShape),
                    )
                } else {
                    Text(
                        name.take(1),
                        style = WeftType.Headline.copy(fontSize = 30.sp),
                        color = WeftColors.Accent,
                    )
                }
            }
            Spacer(Modifier.width(22.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = name,
                    style = WeftType.Headline.copy(fontSize = 26.sp),
                    color = WeftColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val uid = user?.id?.takeIf { it.isNotBlank() }
                if (uid != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "UID $uid",
                        style = WeftType.Mono.copy(fontSize = 14.sp),
                        color = WeftColors.TextSecondary,
                    )
                }
            }
            Spacer(Modifier.width(20.dp))
            WeftButton(
                text = "退出登录",
                icon = Icons.AutoMirrored.Rounded.Logout,
                tone = ButtonTone.Ghost,
                onClick = onLogout,
                focusRequester = logoutFocus,
            )
        }
    }
}

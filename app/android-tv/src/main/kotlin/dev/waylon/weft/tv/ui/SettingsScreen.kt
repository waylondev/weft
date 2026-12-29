package dev.waylon.weft.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.platform.LocalContext
import dev.waylon.weft.tv.diag.DiagGate
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.ButtonTone
import dev.waylon.weft.ui.tv.FocusableSurface
import dev.waylon.weft.ui.tv.WeftButton

@Composable
fun SettingsScreen(
    vm: SettingsViewModel,
    onOpenAccount: (String) -> Unit = {},
    onOpenDiagnostics: () -> Unit = {},
    onOpenAi: () -> Unit = {},
    onOpenSources: () -> Unit = {},
) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val accountSources by vm.accountSources.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(WeftColors.Void)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = WeftDimen.ScreenPadding),
    ) {
        Spacer(Modifier.height(40.dp))
        Text("设置", style = WeftType.Display.copy(fontSize = 42.sp), color = WeftColors.TextPrimary)
        Spacer(Modifier.height(6.dp))
        Text("播放偏好与本地数据", style = WeftType.Body, color = WeftColors.TextSecondary)

        Spacer(Modifier.height(34.dp))
        val firstRow = remember { FocusRequester() }
        dev.waylon.weft.ui.tv.EntryFocusEffect(firstRow)
        SettingRow(
            title = "清晰度上限",
            description = "只影响候选排序；若该内容只有超上限的地址，仍会正常播放",
            value = settings.maxQuality.label,
            onClick = vm::cycleQuality,
            entryFocus = true,
            focusRequester = firstRow,
        )
        Spacer(Modifier.height(14.dp))
        SettingRow(
            title = "自动连播",
            description = "多集内容播放结束后自动进入下一集",
            value = if (settings.autoplayNext) "开" else "关",
            onClick = vm::toggleAutoplay,
        )
        Spacer(Modifier.height(14.dp))
        SettingRow(
            title = "弹幕",
            description = "总开关：关掉后进任何视频都不显示弹幕，播放页里还能临时打开",
            value = if (settings.danmakuEnabled) "开" else "关",
            onClick = vm::toggleDanmaku,
        )
        Spacer(Modifier.height(14.dp))
        SettingRow(
            title = "分批候选策略",
            description = "首选 HLS、丢弃 AV1（电视盒子对 AV1 支持参差）",
            value = "默认",
            onClick = {},
        )

        Spacer(Modifier.height(34.dp))
        Text("内容源", style = WeftType.Title, color = WeftColors.TextPrimary)
        Spacer(Modifier.height(12.dp))
        SettingRow(
            title = "源管理",
            description = "开关各视频源、导入 M3U 播单；点进去改，返回就在这里",
            value = "进入",
            onClick = onOpenSources,
        )

        Spacer(Modifier.height(34.dp))
        Text("账号", style = WeftType.Title, color = WeftColors.TextPrimary)
        Spacer(Modifier.height(12.dp))
        if (accountSources.isEmpty()) {
            // 没有任何源提供登录能力时只给说明，不摆一个点了没反应的假入口。
            Text(
                "当前视频源暂不支持登录；不登录也能看全部内容，后续接入支持账号的站点会在这里出现。",
                style = WeftType.Body,
                color = WeftColors.TextDisabled,
            )
        } else {
            accountSources.forEachIndexed { index, source ->
                if (index > 0) Spacer(Modifier.height(14.dp))
                SettingRow(
                    title = "${source.name} · 扫码登录",
                    description = "电视上没法打字：手机扫一扫把登录态带过来，凭证只存在本机；云端能力以「我的库」为准",
                    value = if (source.loggedIn) "已登录" else "未登录",
                    onClick = { onOpenAccount(source.id) },
                )
            }
        }

        Spacer(Modifier.height(34.dp))
        Text("AI 助手", style = WeftType.Title, color = WeftColors.TextPrimary)
        Spacer(Modifier.height(12.dp))
        SettingRow(
            title = "自然语言检索",
            description = "把「给四岁孩子看二十分钟以内的动画」翻成检索条件；不配置时功能完全不出现",
            value = when {
                settings.ai.usable -> "已开启"
                settings.ai.configured -> "已配置 · 未开启"
                else -> "未配置"
            },
            onClick = onOpenAi,
        )

        Spacer(Modifier.height(34.dp))
        Text("诊断", style = WeftType.Title, color = WeftColors.TextPrimary)
        Spacer(Modifier.height(12.dp))
        SettingRow(
            title = "真机自检与日志",
            description = "设备 / 解码器 / 起播耗时 / 丢帧，一屏可拍照；也可用浏览器取日志",
            value = "打开",
            onClick = onOpenDiagnostics,
        )
        Spacer(Modifier.height(14.dp))
        // 正式包里这个端口是默认关的：无鉴权、同网段谁都能看。
        // 需要取日志时在这里开，用完可以关掉，不用为了一次排障留一个常开端口。
        val context = LocalContext.current
        var portOn by remember { mutableStateOf(DiagGate.enabled(context)) }
        SettingRow(
            title = "局域网诊断端口",
            description = "在同一 Wi-Fi 下用浏览器打开 电视IP:8388 取日志；正式包默认关闭",
            value = if (portOn) "已开启" else "已关闭",
            onClick = {
                val next = !portOn
                portOn = next
                DiagGate.setEnabled(context, next)
            },
        )

        Spacer(Modifier.height(34.dp))
        Text("本地数据", style = WeftType.Title, color = WeftColors.TextPrimary)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            WeftButton(
                text = "清空观看记录",
                icon = Icons.Rounded.Delete,
                tone = ButtonTone.Ghost,
                onClick = vm::clearHistory,
            )
        }

        Spacer(Modifier.height(40.dp))
        Text("关于", style = WeftType.Title, color = WeftColors.TextPrimary)
        Spacer(Modifier.height(10.dp))
        Text(
            text = "Weft 是织布机上横穿的那根纬线：自己不产生内容，只把一根根线连成一块布。\n" +
                "把多个视频源织进同一块屏幕——薄壳 + 可插拔 Provider，业务逻辑全在纯 Kotlin 层。",
            style = WeftType.Body,
            color = WeftColors.TextSecondary,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            "版本 ${dev.waylon.weft.tv.BuildConfig.VERSION_NAME} · Compose for TV · Media3",
            style = WeftType.Mono,
            color = WeftColors.TextDisabled,
        )
        Spacer(Modifier.height(60.dp))
    }
}

@Composable
private fun SettingRow(
    title: String,
    description: String,
    value: String,
    onClick: () -> Unit,
    entryFocus: Boolean = false,
    focusRequester: FocusRequester? = null,
) {
    FocusableSurface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        focusScale = 1.01f,
        glow = false,
        entryFocus = entryFocus,
        // 设置页的入口就是"第一条设置"本身：焦点空着时方向键不该把人弹到左边菜单去，
        // 那一跳就是用户说的"一按下它从首页跳到源管理"。
        entryPrimary = entryFocus,
        focusRequester = focusRequester,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = WeftType.Title.copy(fontSize = 20.sp), color = WeftColors.TextPrimary)
                Spacer(Modifier.height(4.dp))
                Text(description, style = WeftType.Mono.copy(fontSize = 14.sp), color = WeftColors.TextSecondary)
            }
            Spacer(Modifier.width(20.dp))
            Text(value, style = WeftType.Label.copy(fontSize = 16.sp), color = WeftColors.Accent)
        }
    }
}

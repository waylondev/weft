package dev.waylon.weft.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.ButtonTone
import dev.waylon.weft.ui.tv.FocusableSurface
import dev.waylon.weft.ui.tv.MetaChip
import dev.waylon.weft.ui.tv.WeftButton

@Composable
fun SourcesScreen(vm: SourcesViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(WeftColors.Void)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = WeftDimen.ScreenPadding),
    ) {
        Spacer(Modifier.height(40.dp))
        Text("源管理", style = WeftType.Display.copy(fontSize = 42.sp), color = WeftColors.TextPrimary)
        Spacer(Modifier.height(6.dp))
        Text(
            "内容来自插件化的视频源，开关与播单都由你决定",
            style = WeftType.Body,
            color = WeftColors.TextSecondary,
        )

        Spacer(Modifier.height(28.dp))
        state.providers.forEach { provider ->
            ProviderRow(
                id = provider.id,
                name = provider.displayName,
                capabilities = provider.capabilities,
                enabled = state.enabled[provider.id] == true,
                onToggle = { vm.toggleProvider(provider.id, it) },
            )
            Spacer(Modifier.height(12.dp))
        }

        Spacer(Modifier.height(30.dp))
        Text("导入 M3U 播单", style = WeftType.Title, color = WeftColors.TextPrimary)
        Spacer(Modifier.height(6.dp))
        Text(
            "把公开播单地址粘进来即可。Weft 不内置任何播单，也不对播单内容的授权负责。",
            style = WeftType.Body,
            color = WeftColors.TextSecondary,
        )
        Spacer(Modifier.height(14.dp))
        Text("推荐播单（公开列表，一键加入）", style = WeftType.Label, color = WeftColors.TextSecondary)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SUGGESTED_PLAYLISTS.forEach { (label, url) ->
                WeftButton(
                    text = label,
                    icon = Icons.Rounded.Add,
                    tone = ButtonTone.Ghost,
                    onClick = { vm.addSuggested(url) },
                )
            }
        }
        Spacer(Modifier.height(18.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            val fieldRequester = remember { FocusRequester() }
            val keyboard = LocalSoftwareKeyboardController.current
            var fieldFocused by remember { mutableStateOf(false) }
            LaunchedEffect(fieldFocused) {
                if (fieldFocused) keyboard?.show()
            }
            Box(
                modifier = Modifier
                    .width(560.dp)
                    .height(58.dp)
                    .border(
                        width = if (fieldFocused) 2.dp else 1.dp,
                        color = if (fieldFocused) WeftColors.Accent else WeftColors.Outline,
                        shape = RoundedCornerShape(10.dp),
                    )
                    .background(WeftColors.Surface, RoundedCornerShape(10.dp))
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (state.input.isEmpty()) {
                    Text("https://example.com/playlist.m3u", style = WeftType.Mono, color = WeftColors.TextDisabled)
                }
                BasicTextField(
                    value = state.input,
                    onValueChange = vm::onInputChange,
                    singleLine = true,
                    textStyle = TextStyle(color = WeftColors.TextPrimary, fontSize = 16.sp),
                    cursorBrush = SolidColor(WeftColors.Accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { vm.addPlaylist() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(fieldRequester)
                        .onFocusChanged {
                            fieldFocused = it.isFocused
                            if (it.isFocused) keyboard?.show()
                        },
                )
            }
            Spacer(Modifier.width(14.dp))
            WeftButton(text = "添加播单", icon = Icons.Rounded.Add, onClick = vm::addPlaylist)
        }

        state.message?.let { message ->
            Spacer(Modifier.height(12.dp))
            Text(message, style = WeftType.Mono, color = WeftColors.Amber)
        }

        if (state.playlists.isNotEmpty()) {
            Spacer(Modifier.height(22.dp))
            state.playlists.forEach { playlist ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MetaChip("M3U")
                    Spacer(Modifier.width(12.dp))
                    Text(playlist.name, style = WeftType.Body, color = WeftColors.TextPrimary)
                    Spacer(Modifier.width(12.dp))
                    Text(playlist.url, style = WeftType.Mono, color = WeftColors.TextDisabled)
                    Spacer(Modifier.width(16.dp))
                    WeftButton(
                        text = "移除",
                        icon = Icons.Rounded.Delete,
                        tone = ButtonTone.Ghost,
                        onClick = { vm.removePlaylist(playlist.id) },
                    )
                }
                Spacer(Modifier.height(10.dp))
            }
        }

        Spacer(Modifier.height(60.dp))
    }
}

/**
 * 推荐播单只收录「公开托管、地址长期稳定」的 IPTV 列表。
 * weft 不镜像、不内置这些内容，授权与可用性由列表维护方负责。
 */
private val SUGGESTED_PLAYLISTS = listOf(
    "iptv-org 中国" to "https://iptv-org.github.io/iptv/countries/cn.m3u",
    "iptv-org 全球" to "https://iptv-org.github.io/iptv/index.m3u",
    "Free-TV" to "https://raw.githubusercontent.com/Free-TV/IPTV/master/playlist.m3u8",
)

/**
 * 每个源的一句话定位。
 *
 * 放在 UI 而不是 ProviderDescriptor 里：这是「给用户看的卖点」，不是能力契约，
 * 由产品侧维护更合适；新源忘了写也只是少一行说明，不影响功能。
 */
/**
 * 内容质量档位。首屏观感几乎完全由「开了哪些源」决定，
 * 与其让用户自己试出来哪个源画质烂，不如在启用前就说清楚。
 * 只有 [Tier.Main] 会进默认体验；其余都是「你自己知道自己在干嘛」时才开。
 */
private enum class Tier(val label: String) {
    Main("主源"),
    Supplement("补充"),
    Own("自建"),
    Debug("仅调试"),
}

private val PROVIDER_TIER = mapOf(
    "bili" to Tier.Main,
    "acfun" to Tier.Supplement,
    "archive" to Tier.Supplement,
    "peertube" to Tier.Supplement,
    "playlist" to Tier.Own,
    "demo" to Tier.Debug,
)

private val TIER_COLOR = mapOf(
    Tier.Main to WeftColors.Accent,
    Tier.Supplement to WeftColors.Cyan,
    Tier.Own to WeftColors.Violet,
    Tier.Debug to WeftColors.TextDisabled,
)

private val PROVIDER_BLURB = mapOf(
    "bili" to "哔哩哔哩 · 分区排行、多 P、弹幕评论，扫码可同步云端收藏",
    "acfun" to "A站 · 分区排行与弹幕，内容量较少，按需开启",
    "archive" to "Internet Archive · 公共领域老片，画质参差，按需开",
    "peertube" to "PeerTube · 联邦式开源平台，需要填实例地址",
    "playlist" to "M3U 播单 · 你自己导入的 IPTV / 直播列表",
    "demo" to "演示源 · 离线样例，画质低，只用来查播放链路",
)

/** 能力枚举 → 用户看得懂的中文。枚举名直接上屏是开发者视角，不是产品视角。 */
private val CAPABILITY_LABEL = mapOf(
    "FEED" to "首页",
    "SEARCH" to "搜索",
    "LIVE" to "直播",
    "SUBTITLE" to "字幕",
    "DANMAKU" to "弹幕",
    "PGC" to "影视库",
    "DOWNLOAD" to "离线",
)

@Composable
private fun ProviderRow(
    id: String,
    name: String,
    capabilities: Set<dev.waylon.weft.core.model.Capability>,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    FocusableSurface(
        onClick = { onToggle(!enabled) },
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        focusScale = 1.01f,
        glow = false,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(name, style = WeftType.Title.copy(fontSize = 20.sp), color = WeftColors.TextPrimary)
                    PROVIDER_TIER[id]?.let { tier ->
                        Spacer(Modifier.width(10.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(TIER_COLOR.getValue(tier).copy(alpha = 0.14f))
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = tier.label,
                                style = WeftType.Mono.copy(fontSize = 11.sp),
                                color = TIER_COLOR.getValue(tier),
                            )
                        }
                    }
                    PROVIDER_BLURB[id]?.let { blurb ->
                        Spacer(Modifier.width(14.dp))
                        Text(
                            text = blurb,
                            style = WeftType.Body.copy(fontSize = 14.sp),
                            color = WeftColors.TextDisabled,
                            maxLines = 1,
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    capabilities.take(5).forEach { capability ->
                        MetaChip(CAPABILITY_LABEL[capability.name] ?: capability.name)
                    }
                }
            }
            Box(
                modifier = Modifier
                    .width(84.dp)
                    .height(34.dp)
                    .background(
                        if (enabled) WeftColors.AccentDeep else WeftColors.SurfaceHigh,
                        RoundedCornerShape(50),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (enabled) "已启用" else "已关闭",
                    style = WeftType.Label,
                    color = if (enabled) WeftColors.Accent else WeftColors.TextSecondary,
                )
            }
        }
    }
}

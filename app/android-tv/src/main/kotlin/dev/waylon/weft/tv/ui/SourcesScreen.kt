package dev.waylon.weft.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.waylon.weft.provider.playlist.PlaylistNames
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
        Text("添加播单", style = WeftType.Title, color = WeftColors.TextPrimary)
        Spacer(Modifier.height(6.dp))
        Text(
            "粘贴 M3U 播单地址即可添加",
            style = WeftType.Body,
            color = WeftColors.TextSecondary,
        )
        Spacer(Modifier.height(14.dp))
        Text("推荐播单", style = WeftType.Label, color = WeftColors.TextSecondary)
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
                // TODO(compose): 迁移到 TextFieldState 重载；涉及输入法/光标与外部清空同步，需真机验证。
                @Suppress("DEPRECATION")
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
            WeftButton(text = "添加", icon = Icons.Rounded.Add, onClick = vm::addPlaylist)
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
                    Text(
                        PlaylistNames.displayName(playlist.name, playlist.url),
                        style = WeftType.Body,
                        color = WeftColors.TextPrimary,
                        maxLines = 1,
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        playlist.url,
                        style = WeftType.Mono,
                        color = WeftColors.TextDisabled,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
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

        Spacer(Modifier.height(34.dp))
        Text("添加订阅源", style = WeftType.Title, color = WeftColors.TextPrimary)
        Spacer(Modifier.height(6.dp))
        Text(
            "填 CMS 采集接口（api.php/provide/vod）或 TVBox / LibreTV 的 JSON 订阅地址。Weft 只提供解析能力，不内置、不分发任何地址与内容。",
            style = WeftType.Body,
            color = WeftColors.TextSecondary,
        )
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .width(560.dp)
                    .height(58.dp)
                    .border(1.dp, WeftColors.Outline, RoundedCornerShape(10.dp))
                    .background(WeftColors.Surface, RoundedCornerShape(10.dp))
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (state.subscriptionInput.isEmpty()) {
                    Text(
                        "https://example.com/api.php/provide/vod",
                        style = WeftType.Mono,
                        color = WeftColors.TextDisabled,
                    )
                }
                // TODO(compose): 迁移到 TextFieldState 重载；涉及输入法/光标与外部清空同步，需真机验证。
                @Suppress("DEPRECATION")
                BasicTextField(
                    value = state.subscriptionInput,
                    onValueChange = vm::onSubscriptionInputChange,
                    singleLine = true,
                    textStyle = TextStyle(color = WeftColors.TextPrimary, fontSize = 16.sp),
                    cursorBrush = SolidColor(WeftColors.Accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { vm.addSubscription() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.width(14.dp))
            WeftButton(text = "添加", icon = Icons.Rounded.Add, onClick = vm::addSubscription)
        }

        if (state.subscriptions.isNotEmpty()) {
            Spacer(Modifier.height(18.dp))
            state.subscriptions.forEach { subscription ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MetaChip(if (subscription.kind == "TVBOX") "JSON" else "CMS")
                    Spacer(Modifier.width(12.dp))
                    Text(
                        subscription.name,
                        style = WeftType.Body,
                        color = WeftColors.TextPrimary,
                        maxLines = 1,
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        subscription.url,
                        style = WeftType.Mono,
                        color = WeftColors.TextDisabled,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(16.dp))
                    WeftButton(
                        text = "移除",
                        icon = Icons.Rounded.Delete,
                        tone = ButtonTone.Ghost,
                        onClick = { vm.removeSubscription(subscription.id) },
                    )
                }
                Spacer(Modifier.height(10.dp))
            }
        }

        Spacer(Modifier.height(60.dp))
    }
}

/** 推荐播单只收录公开托管、地址长期稳定的 IPTV 列表；Weft 不镜像、不内置内容。 */
// 只保留对国内网络相对有价值的公开列表；「全球」「Free-TV」以海外频道为主、国内大多无法播放，
// 且全球列表条目数万、首次解析很慢，真机反馈「另外两个用不成」，故不再作为推荐入口
//（用户仍可自行粘贴任意 M3U 地址；已添加到本地的播单可在下方手动移除）。
// 公开 IPTV 列表的频道可用性受上游与网络影响，不保证全部可播。
private val SUGGESTED_PLAYLISTS = listOf(
    "iptv-org 中国" to "https://iptv-org.github.io/iptv/countries/cn.m3u",
)

/**
 * 每个源的一句话定位：只讲用户能得到什么，不写技术架构。
 * 源名已由 [ProviderRow] 标题（Provider.displayName）单独展示，这里不再重复前缀，避免同一行念两遍。
 */
private val PROVIDER_BLURB = mapOf(
    "bili" to "分区、搜索、弹幕、直播",
    "acfun" to "分区、搜索、弹幕",
    "archive" to "公共领域影片",
    "peertube" to "独立创作者视频 · 科技 / 教育 / 纪录片",
    "playlist" to "自建直播与片单 · 支持 M3U 地址",
    "subscription" to "自填采集接口 / TVBox 配置",
    "demo" to "离线样片",
)

/** 能力枚举 → 用户看得懂的中文。枚举名直接上屏是开发者视角，不是产品视角。 */
/**
 * 能力位的中文标签。用穷尽 when 而不是字符串 Map：新增 Capability 时编译器强制补标签，
 * 避免漏配后回退显示英文枚举名（曾漏 COMMENT，源管理出现「COMMENT」）。
 */
private val dev.waylon.weft.core.model.Capability.label: String
    get() = when (this) {
        dev.waylon.weft.core.model.Capability.FEED -> "首页"
        dev.waylon.weft.core.model.Capability.SEARCH -> "搜索"
        dev.waylon.weft.core.model.Capability.LIVE -> "直播"
        dev.waylon.weft.core.model.Capability.SUBTITLE -> "字幕"
        dev.waylon.weft.core.model.Capability.DANMAKU -> "弹幕"
        dev.waylon.weft.core.model.Capability.COMMENT -> "评论"
        dev.waylon.weft.core.model.Capability.PGC -> "影视库"
        dev.waylon.weft.core.model.Capability.DOWNLOAD -> "离线"
        dev.waylon.weft.core.model.Capability.AUTHOR_COLLECTION -> "作者合集"
    }

/**
 * 开关外观：纯展示、不单独抢焦点。整行 [FocusableSurface] 已可点击切换，
 * 再放一个可聚焦 Switch 会造成一行两个焦点、遥控器焦点链混乱。
 *
 * 源管理的 ProviderRow 与设置页的布尔开关行共用同一外观，保证全站开关一致。
 */
@Composable
internal fun SwitchVisual(enabled: Boolean) {
    Box(
        modifier = Modifier
            .width(52.dp)
            .height(30.dp)
            .clip(RoundedCornerShape(50))
            .background(if (enabled) WeftColors.AccentDeep else WeftColors.SurfaceHigh),
        contentAlignment = if (enabled) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .padding(3.dp)
                .size(24.dp)
                .clip(CircleShape)
                .background(if (enabled) WeftColors.Accent else WeftColors.TextSecondary),
        )
    }
}

/**
 * 开关行右侧的统一尾部：状态文字 + [SwitchVisual]。
 * 仅作展示，整行 [FocusableSurface] 负责点击 / 遥控确认，避免一行两个焦点。
 * 源管理用「已启用/已关闭」，设置页布尔项用「已开启/已关闭」，外观与间距保持一致。
 */
@Composable
internal fun SwitchStatusTrailing(
    enabled: Boolean,
    enabledText: String = "已开启",
    disabledText: String = "已关闭",
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = if (enabled) enabledText else disabledText,
            style = WeftType.Label,
            color = if (enabled) WeftColors.Accent else WeftColors.TextSecondary,
        )
        Spacer(Modifier.width(12.dp))
        SwitchVisual(enabled)
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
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
            // 与首页源行共用同一枚品牌徽标，设置里也能一眼认出每个源。
            SourceMark(
                providerId = id,
                displayName = name,
                size = 42.dp,
                corner = 12.dp,
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(name, style = WeftType.Title.copy(fontSize = 20.sp), color = WeftColors.TextPrimary)
                    PROVIDER_BLURB[id]?.let { blurb ->
                        Spacer(Modifier.width(14.dp))
                        Text(
                            text = blurb,
                            style = WeftType.Body.copy(fontSize = 14.sp),
                            color = WeftColors.TextDisabled,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                // 能力可能超过一行（如 B站有 6 个）：自动换行完整展示，不能 take(5) 截掉「评论」。
                // MetaChip 是纯展示、不参与遥控器焦点，FlowRow 换行不会出现方向键找不到邻居的问题。
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    capabilities.forEach { capability ->
                        MetaChip(capability.label)
                    }
                }
            }
            Spacer(Modifier.width(18.dp))
            SwitchStatusTrailing(enabled, enabledText = "已启用", disabledText = "已关闭")
        }
    }
}

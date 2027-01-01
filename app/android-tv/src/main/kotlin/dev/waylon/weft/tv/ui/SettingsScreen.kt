package dev.waylon.weft.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.waylon.weft.core.analytics.WeftAnalytics
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.FocusableSurface

/**
 * 设置：只放系统 / 播放层面的偏好。
 *
 * 与内容相关的东西（账号、我的库、收藏、缓存、观看记录及其清空）一律在「我的」，
 * 这里不重复放入口；诊断 / 日志属于排障能力，不在常规设置里暴露。
 * 例外是「本地使用记录」：它属于隐私 / 数据控制（独立采集模块，可关、可导出、可清空），
 * 与播放偏好放在同一层更容易被找到。每行标题 + 当前值已自解释，不再堆说明文字。
 */
@Composable
fun SettingsScreen(
    vm: SettingsViewModel,
    onOpenAi: () -> Unit = {},
    onOpenSources: () -> Unit = {},
    onOpenAnalytics: () -> Unit = {},
) {
    val settings by vm.settings.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(WeftColors.Void)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = WeftDimen.ScreenPadding),
    ) {
        Spacer(Modifier.height(40.dp))
        Text("设置", style = WeftType.Display.copy(fontSize = 42.sp), color = WeftColors.TextPrimary)

        Spacer(Modifier.height(34.dp))
        val firstRow = remember { FocusRequester() }
        dev.waylon.weft.ui.tv.EntryFocusEffect(firstRow)
        SettingRow(
            title = "清晰度",
            value = settings.maxQuality.label,
            onClick = vm::cycleQuality,
            entryFocus = true,
            focusRequester = firstRow,
        )
        Spacer(Modifier.height(14.dp))
        SettingRow(
            title = "自动连播",
            onClick = vm::toggleAutoplay,
            trailing = { SwitchStatusTrailing(settings.autoplayNext) },
        )
        Spacer(Modifier.height(14.dp))
        SettingRow(
            title = "弹幕",
            onClick = vm::toggleDanmaku,
            trailing = { SwitchStatusTrailing(settings.danmakuEnabled) },
        )

        Spacer(Modifier.height(34.dp))
        Text("内容源", style = WeftType.Title, color = WeftColors.TextPrimary)
        Spacer(Modifier.height(12.dp))
        SettingRow(
            title = "源管理",
            value = "已启用 ${settings.enabledProviderIds.size} 个",
            onClick = onOpenSources,
        )

        Spacer(Modifier.height(34.dp))
        Text("隐私与本地数据", style = WeftType.Title, color = WeftColors.TextPrimary)
        Spacer(Modifier.height(12.dp))
        SettingRow(
            title = "本地使用记录",
            value = if (WeftAnalytics.isEnabled) "记录中" else "已关闭",
            onClick = onOpenAnalytics,
        )

        // AI 是可选项：从没填过地址/密钥就整块不出现，避免普通用户被"未配置"干扰；
        // 只要配置过（哪怕暂时关闭）就保留入口，方便进去启用或修改。
        if (settings.ai.configured) {
            Spacer(Modifier.height(34.dp))
            Text("AI 助手", style = WeftType.Title, color = WeftColors.TextPrimary)
            Spacer(Modifier.height(12.dp))
            SettingRow(
                title = "自然语言检索",
                value = if (settings.ai.usable) "已开启" else "未开启",
                onClick = onOpenAi,
            )
        }

        Spacer(Modifier.height(40.dp))
        Text("关于", style = WeftType.Title, color = WeftColors.TextPrimary)
        Spacer(Modifier.height(10.dp))
        Text(
            "版本 ${dev.waylon.weft.tv.BuildConfig.VERSION_NAME}",
            style = WeftType.Mono,
            color = WeftColors.TextDisabled,
        )
        Spacer(Modifier.height(60.dp))
    }
}

@Composable
private fun SettingRow(
    title: String,
    onClick: () -> Unit,
    value: String? = null,
    entryFocus: Boolean = false,
    focusRequester: FocusRequester? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    FocusableSurface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        focusScale = 1.01f,
        glow = false,
        entryFocus = entryFocus,
        // 设置页的入口就是"第一条设置"本身：焦点空着时方向键不该把人弹到左边菜单去。
        entryPrimary = entryFocus,
        focusRequester = focusRequester,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = WeftType.Title.copy(fontSize = 20.sp), color = WeftColors.TextPrimary)
            Spacer(Modifier.weight(1f))
            if (trailing != null) {
                trailing()
            } else {
                Text(
                    text = value.orEmpty(),
                    style = WeftType.Label.copy(fontSize = 16.sp),
                    color = WeftColors.Accent,
                )
            }
        }
    }
}

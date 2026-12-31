package dev.waylon.weft.tv.ui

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.waylon.weft.core.analytics.AnalyticsEvent
import dev.waylon.weft.core.analytics.WeftAnalytics
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.EntryFocusEffect
import dev.waylon.weft.ui.tv.FocusableSurface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 「本地使用记录」设置/审计页。
 *
 * 数据来自独立的 :core:analytics 模块：只存本机、无网络。这里提供透明可审计的
 * 开关、统计、导出 JSON、复制最近记录与清空；所有控件都是 TV 焦点友好的可聚焦行。
 */
@Composable
fun AnalyticsScreen() {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    var enabled by remember { mutableStateOf(WeftAnalytics.isEnabled) }
    var tick by remember { mutableIntStateOf(0) }
    var confirmClear by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var stats by remember { mutableStateOf<WeftAnalytics.Stats?>(null) }
    var events by remember { mutableStateOf<List<AnalyticsEvent>>(emptyList()) }

    LaunchedEffect(tick) {
        withContext(Dispatchers.IO) {
            stats = WeftAnalytics.stats()
            events = WeftAnalytics.recent(40)
        }
    }
    LaunchedEffect(confirmClear) {
        if (confirmClear) {
            delay(3000)
            confirmClear = false
        }
    }
    LaunchedEffect(message) {
        if (message != null) {
            delay(3200)
            message = null
        }
    }

    val firstRow = remember { FocusRequester() }
    EntryFocusEffect(firstRow)

    WallFocusScope {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(WeftColors.Void)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = WeftDimen.ScreenPadding),
        ) {
            Spacer(Modifier.height(40.dp))
            Text("本地使用记录", style = WeftType.Display.copy(fontSize = 42.sp), color = WeftColors.TextPrimary)
            Spacer(Modifier.height(12.dp))
            Text(
                "仅保存在这台设备，不会上传；用于后续 AI 个性化与定制。可随时关闭、导出或清空。",
                style = WeftType.Label.copy(fontSize = 17.sp),
                color = WeftColors.TextSecondary,
            )

            Spacer(Modifier.height(28.dp))
            DataRow(
                title = "记录使用行为",
                value = if (enabled) "开启" else "关闭",
                onClick = {
                    val next = !enabled
                    enabled = next
                    WeftAnalytics.setEnabled(next)
                    tick++
                },
                focusRequester = firstRow,
                entryFocus = true,
            )

            Spacer(Modifier.height(14.dp))
            StatsCard(stats)

            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ActionButton("导出 JSON 文件", modifier = Modifier.weight(1f)) {
                    val file = WeftAnalytics.exportJson()
                    message = if (file != null) "已导出：${file.absolutePath}" else "导出失败，请重试"
                }
                ActionButton("复制最近 40 条", modifier = Modifier.weight(1f)) {
                    val json = events.joinToString(prefix = "[", postfix = "]") { it.toJson().toString() }
                    clipboard.setText(AnnotatedString(json))
                    message = "已复制最近 ${events.size} 条到剪贴板"
                }
                ActionButton(
                    text = if (confirmClear) "再按一次确认清空" else "清空全部记录",
                    danger = confirmClear,
                    modifier = Modifier.weight(1f),
                ) {
                    if (confirmClear) {
                        WeftAnalytics.clear()
                        confirmClear = false
                        tick++
                        message = "已清空全部本地记录"
                    } else {
                        confirmClear = true
                    }
                }
            }

            if (message != null) {
                Spacer(Modifier.height(14.dp))
                Text(
                    message.orEmpty(),
                    style = WeftType.Label.copy(fontSize = 16.sp),
                    color = WeftColors.Accent,
                )
            }

            Spacer(Modifier.height(34.dp))
            Text("最近记录", style = WeftType.Title, color = WeftColors.TextPrimary)
            Spacer(Modifier.height(12.dp))

            if (events.isEmpty()) {
                Text(
                    "暂无记录。浏览页面、搜索、收藏或观看后会出现在这里。",
                    style = WeftType.Label.copy(fontSize = 16.sp),
                    color = WeftColors.TextDisabled,
                )
            } else {
                events.forEach { event ->
                    EventRow(event) {
                        clipboard.setText(AnnotatedString(event.toJson().toString()))
                        message = "已复制该条记录"
                    }
                    Spacer(Modifier.height(10.dp))
                }
            }

            Spacer(Modifier.height(60.dp))
        }
    }
}

@Composable
private fun StatsCard(stats: WeftAnalytics.Stats?) {
    Surface(
        color = WeftColors.Surface,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 18.dp)) {
            Text(
                "共 ${stats?.total ?: 0} 条 · 今日 ${stats?.today ?: 0} 条 · 占用 ${formatBytes(stats?.bytes ?: 0)}",
                style = WeftType.Title.copy(fontSize = 18.sp),
                color = WeftColors.TextPrimary,
            )
            if ((stats?.lastTs ?: 0L) > 0L) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "最近活动：${formatTime(stats!!.lastTs)}",
                    style = WeftType.Label.copy(fontSize = 15.sp),
                    color = WeftColors.TextSecondary,
                )
            }
        }
    }
}

@Composable
private fun DataRow(
    title: String,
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
            Text(value, style = WeftType.Label.copy(fontSize = 16.sp), color = WeftColors.Accent)
        }
    }
}

@Composable
private fun ActionButton(
    text: String,
    modifier: Modifier = Modifier,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    FocusableSurface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        focusScale = 1.01f,
        glow = false,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text,
                style = WeftType.Label.copy(fontSize = 17.sp),
                color = if (danger) WeftColors.Danger else WeftColors.Accent,
            )
        }
    }
}

@Composable
private fun EventRow(event: AnalyticsEvent, onClick: () -> Unit) {
    FocusableSurface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        focusScale = 1.005f,
        glow = false,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 13.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    typeLabel(event.type),
                    style = WeftType.Label.copy(fontSize = 15.sp),
                    color = WeftColors.Accent,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    formatTime(event.ts),
                    style = WeftType.Mono.copy(fontSize = 13.sp),
                    color = WeftColors.TextDisabled,
                )
            }
            val summary = summaryOf(event)
            if (summary.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    summary,
                    style = WeftType.Title.copy(fontSize = 16.sp),
                    color = WeftColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun summaryOf(event: AnalyticsEvent): String {
    val p = event.props
    return when {
        !p["title"].isNullOrBlank() -> p.getValue("title")
        !p["query"].isNullOrBlank() -> "搜索：${p.getValue("query")}"
        event.type == "screen_view" -> event.screen.ifBlank { p["screen"].orEmpty() }
        else -> p.entries.take(3).joinToString("  ") { "${it.key}=${it.value}" }
    }
}

private fun typeLabel(type: String): String = when (type) {
    "app_open" -> "打开应用"
    "app_background" -> "切到后台"
    "screen_view" -> "浏览页面"
    "search" -> "搜索"
    "favorite_add" -> "加入收藏"
    "favorite_remove" -> "取消收藏"
    "favorite_clear" -> "清空收藏"
    "history_view" -> "开始观看"
    "progress" -> "播放进度"
    "history_clear" -> "清空观看记录"
    "setting_change" -> "修改设置"
    "source_toggle" -> "源开关"
    else -> type
}

private fun formatTime(ts: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(ts))

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> "%.1f MB".format(Locale.US, bytes / 1048576.0)
    bytes >= 1024L -> "%.1f KB".format(Locale.US, bytes / 1024.0)
    else -> "$bytes B"
}

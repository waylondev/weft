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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.WifiTethering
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.waylon.weft.tv.BuildConfig
import dev.waylon.weft.tv.diag.Diag
import dev.waylon.weft.tv.diag.DiagServer
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.ButtonTone
import dev.waylon.weft.ui.tv.WeftButton
import kotlinx.coroutines.delay

/**
 * 真机自检屏：用户在电视上看一眼、拍一张，开发就能定位。
 * 所有读数都来自 [Diag]，不再需要 adb / logcat。
 */
@Composable
fun DiagnosticsScreen() {
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    var exportTip by remember { mutableStateOf<String?>(null) }

    // 每秒重取一次读数：播放中也能看到丢帧/码率在变
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000)
            tick++
        }
    }

    @Suppress("UNUSED_EXPRESSION")
    tick

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(WeftColors.Void)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = WeftDimen.ScreenPadding, vertical = 40.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("诊断", style = WeftType.Display.copy(fontSize = 42.sp), color = WeftColors.TextPrimary)
            Spacer(Modifier.width(16.dp))
            Text(
                "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                style = WeftType.Mono.copy(fontSize = 15.sp),
                color = WeftColors.TextDisabled,
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "拍下这一屏发给开发即可定位问题 · 也可以在电脑浏览器打开下面的地址取完整日志",
            style = WeftType.Body.copy(fontSize = 15.sp),
            color = WeftColors.TextSecondary,
        )

        Spacer(Modifier.height(26.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MetricTile("起播耗时", if (Diag.firstFrameMs >= 0) "${Diag.firstFrameMs} ms" else "未播放", WeftColors.Accent, Modifier.weight(1f))
            MetricTile("丢帧", "${Diag.droppedFrames} 帧", if (Diag.droppedFrames > 0) WeftColors.Amber else WeftColors.TextPrimary, Modifier.weight(1f))
            MetricTile("缓冲", "${Diag.rebufferCount} 次", if (Diag.rebufferCount > 0) WeftColors.Amber else WeftColors.TextPrimary, Modifier.weight(1f))
            MetricTile("码率", if (Diag.bitrateKbps > 0) "${Diag.bitrateKbps} kbps" else "-", WeftColors.Cyan, Modifier.weight(1f))
            MetricTile("冷启动", if (Diag.coldStartMs >= 0) "${Diag.coldStartMs} ms" else "-", WeftColors.TextPrimary, Modifier.weight(1f))
        }

        Spacer(Modifier.height(24.dp))
        InfoBlock(
            title = "设备",
            lines = listOf(Diag.deviceLine, Diag.socLine, Diag.osLine, Diag.screenLine, Diag.memoryLine),
        )

        if (Diag.codecLines.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            InfoBlock(title = "硬解能力", lines = Diag.codecLines)
        }

        Spacer(Modifier.height(14.dp))
        InfoBlock(
            title = "播放",
            lines = listOf(
                "当前内容   ${Diag.sessionTitle}",
                "解码器     ${Diag.decoderName}（初始化 ${if (Diag.decoderInitMs >= 0) "${Diag.decoderInitMs} ms" else "-"}）",
                "视频格式   ${Diag.videoFormat}",
                "音频欠载   ${Diag.audioUnderruns} 次",
                "最近错误   ${Diag.lastError}",
            ),
        )

        Spacer(Modifier.height(14.dp))
        InfoBlock(
            title = "网络与上报",
            accent = true,
            lines = listOf(
                "本机地址   ${Diag.localIp}",
                if (Diag.serverPort > 0) "上报地址   http://${Diag.localIp}:${Diag.serverPort}/"
                else "上报服务   未启动 ${Diag.serverError ?: ""}",
                "导出文件   ${Diag.lastExportPath ?: "尚未导出"}",
            ),
        )

        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            WeftButton(
                text = "导出到文件",
                icon = Icons.Rounded.Download,
                tone = ButtonTone.Primary,
                onClick = {
                    exportTip = Diag.export(context)?.let { "已导出：$it" } ?: "导出失败"
                    tick++
                },
            )
            WeftButton(
                text = "重启上报服务",
                icon = Icons.Rounded.WifiTethering,
                tone = ButtonTone.Ghost,
                onClick = {
                    DiagServer.restart()
                    exportTip = null
                    tick++
                },
            )
            WeftButton(
                text = "刷新",
                icon = Icons.Rounded.Refresh,
                tone = ButtonTone.Ghost,
                onClick = { tick++ },
            )
        }
        exportTip?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, style = WeftType.Mono.copy(fontSize = 14.sp), color = WeftColors.Accent)
        }

        Spacer(Modifier.height(22.dp))
        InfoBlock(
            title = "日志尾 18 条",
            lines = Diag.eventsTail(18).map { it.take(150) },
        )

        Spacer(Modifier.height(60.dp))
    }
}

@Composable
private fun MetricTile(
    label: String,
    value: String,
    tone: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .height(86.dp)
            .background(WeftColors.Surface, RoundedCornerShape(14.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Text(label, style = WeftType.Label.copy(fontSize = 13.sp), color = WeftColors.TextSecondary)
        Spacer(Modifier.height(6.dp))
        Text(
            value,
            style = WeftType.Mono.copy(fontSize = 19.sp),
            color = tone,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun InfoBlock(title: String, lines: List<String>, accent: Boolean = false) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(WeftColors.Surface, RoundedCornerShape(16.dp))
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        Text(
            title,
            style = WeftType.Label.copy(fontSize = 13.sp),
            color = if (accent) WeftColors.Accent else WeftColors.TextDisabled,
        )
        Spacer(Modifier.height(4.dp))
        lines.filter { it.isNotBlank() }.forEach { line ->
            Text(
                line,
                style = WeftType.Mono.copy(fontSize = 14.sp),
                color = if (accent) WeftColors.TextPrimary else WeftColors.TextSecondary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

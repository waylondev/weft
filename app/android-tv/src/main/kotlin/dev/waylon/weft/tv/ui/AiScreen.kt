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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.ButtonTone
import dev.waylon.weft.ui.tv.WeftButton

/**
 * AI 助手设置页。默认关闭、不预填地址密钥；兼容 OpenAI 协议；
 * 「测试一次」真实发请求，配错时能立刻看到回执。
 */
@Composable
fun AiScreen(vm: AiViewModel, onBack: () -> Unit = {}) {
    val state by vm.state.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(WeftColors.Void)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = WeftDimen.ScreenPadding),
    ) {
        Spacer(Modifier.height(40.dp))
        Text("AI 助手", style = WeftType.Display.copy(fontSize = 42.sp), color = WeftColors.TextPrimary)
        Spacer(Modifier.height(6.dp))
        Text(
            text = "把一句话变成搜索条件，结果仍来自真实搜索。",
            style = WeftType.Body,
            color = WeftColors.TextSecondary,
        )

        Spacer(Modifier.height(30.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            WeftButton(
                text = if (state.ai.enabled) "已开启" else "已关闭",
                icon = if (state.ai.enabled) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                tone = if (state.ai.enabled) ButtonTone.Primary else ButtonTone.Ghost,
                onClick = { vm.setEnabled(!state.ai.enabled) },
            )
            Text(
                text = "关闭后搜索照常使用",
                style = WeftType.Body,
                color = WeftColors.TextDisabled,
            )
        }

        Spacer(Modifier.height(26.dp))
        Field(
            label = "接口地址",
            hint = "OpenAI 兼容地址，可填到 /v1",
            value = state.ai.baseUrl,
            onValueChange = vm::setBaseUrl,
        )
        Spacer(Modifier.height(14.dp))
        Field(
            label = "模型名",
            hint = "gpt-4o-mini / deepseek-chat / qwen-plus …",
            value = state.ai.model,
            onValueChange = vm::setModel,
        )
        Spacer(Modifier.height(14.dp))
        Field(
            label = "API Key",
            hint = "仅保存在本机",
            value = state.ai.apiKey,
            onValueChange = vm::setApiKey,
            secret = true,
        )

        Spacer(Modifier.height(26.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            WeftButton(
                text = when (state.probe) {
                    AiViewModel.Probe.Running -> "正在测试…"
                    else -> "测试一次"
                },
                icon = Icons.Rounded.PlayArrow,
                onClick = vm::test,
                tone = ButtonTone.Ghost,
            )
            WeftButton(text = "返回", icon = Icons.AutoMirrored.Rounded.ArrowBack, tone = ButtonTone.Ghost, onClick = onBack)
        }

        Spacer(Modifier.height(16.dp))
        Text(
            text = "测试句：${state.sample}",
            style = WeftType.Mono,
            color = WeftColors.TextDisabled,
        )
        state.probeResult?.let { result ->
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (state.probe == AiViewModel.Probe.Ok) {
                        Icons.Rounded.CheckCircle
                    } else {
                        Icons.Rounded.ErrorOutline
                    },
                    contentDescription = null,
                    tint = if (state.probe == AiViewModel.Probe.Ok) WeftColors.Accent else WeftColors.TextSecondary,
                )
                Spacer(Modifier.width(10.dp))
                Text(text = result, style = WeftType.Body, color = WeftColors.TextSecondary)
            }
        }

        Spacer(Modifier.height(30.dp))
        Text("隐私", style = WeftType.Title, color = WeftColors.TextPrimary)
        Spacer(Modifier.height(8.dp))
        Text(
            text = "仅发送你的搜索词；观看历史、收藏、登录态不会上传。\n" +
                "1.5 秒无响应自动改用普通搜索。",
            style = WeftType.Body,
            color = WeftColors.TextSecondary,
        )
        Spacer(Modifier.height(60.dp))
    }
}

@Composable
private fun Field(
    label: String,
    hint: String,
    value: String,
    onValueChange: (String) -> Unit,
    secret: Boolean = false,
) {
    var focused by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = WeftType.Title.copy(fontSize = 18.sp), color = WeftColors.TextPrimary)
            Spacer(Modifier.width(12.dp))
            Text(hint, style = WeftType.Mono.copy(fontSize = 13.sp), color = WeftColors.TextDisabled)
        }
        Spacer(Modifier.height(8.dp))
        // 直接用边框 Box 承载输入框，不再套一层空点击的可聚焦表面，
        // 否则遥控器焦点会先停在没有动作的外层，确认键进不了输入框。
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .border(
                    width = if (focused) 2.dp else 1.dp,
                    color = if (focused) WeftColors.Accent else WeftColors.Outline,
                    shape = RoundedCornerShape(10.dp),
                )
                .background(WeftColors.Surface, RoundedCornerShape(10.dp))
                .padding(horizontal = 16.dp, vertical = 14.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (value.isEmpty()) {
                Text("（未填写）", style = WeftType.Body, color = WeftColors.TextDisabled)
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(color = WeftColors.TextPrimary, fontSize = 17.sp),
                cursorBrush = SolidColor(WeftColors.Accent),
                visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (secret) KeyboardType.Password else KeyboardType.Uri,
                    imeAction = ImeAction.Done,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { focused = it.isFocused },
            )
        }
    }
}

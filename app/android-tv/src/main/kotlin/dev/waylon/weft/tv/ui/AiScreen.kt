package dev.waylon.weft.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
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
import dev.waylon.weft.ui.tv.FocusableSurface
import dev.waylon.weft.ui.tv.WeftButton

/**
 * AI 助手设置页。
 *
 * 设计上三条原则：
 * 1. **默认关闭**，且不预填任何地址与密钥——谁的服务谁付账，应用不替用户做主；
 * 2. 兼容 OpenAI 协议即可，地址可以填到 `/v1`，也容忍带 `/chat/completions` 的写法；
 * 3. 必须能给一次真实回执：点「测试」真发一次请求，把理解结果原样显示，
 *    否则用户配错了也无从知晓（搜索页按设计会静默降级）。
 *
 * 电视上打字不便，这几个框主要是"一次性配置"；手机端用触屏输入更顺手，同一份代码。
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
            text = "只用来把一句话翻成检索条件或片单骨架。不猜片名、不编内容，看到的每一行都来自真实搜索；不上传观看历史。",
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
                text = "关闭时所有 AI 入口都不出现，搜索照旧按关键词工作",
                style = WeftType.Body,
                color = WeftColors.TextDisabled,
            )
        }

        Spacer(Modifier.height(26.dp))
        Field(
            label = "接口地址",
            hint = "https://api.openai.com/v1 · 任何 OpenAI 兼容网关都行",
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
            hint = "只保存在这台设备的设置文件里，随请求发给上面这个地址",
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
            WeftButton(text = "返回设置", icon = Icons.Rounded.ArrowBack, tone = ButtonTone.Ghost, onClick = onBack)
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
        Text("隐私边界", style = WeftType.Title, color = WeftColors.TextPrimary)
        Spacer(Modifier.height(8.dp))
        Text(
            text = "· 只发送你这一句话（截断到 200 字）；观看历史、收藏、登录态都不外发。\n" +
                "· 解析超时 1.5 秒即放弃，回退成按原话检索——AI 不在链路上时搜索完全不受影响。\n" +
                "· 换设备需要重新填：配置只保存在这台设备上。",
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
        FocusableSurface(
            onClick = {},
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            focusScale = 1.0f,
            glow = false,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(
                        width = if (focused) 2.dp else 1.dp,
                        color = if (focused) WeftColors.Accent else WeftColors.Outline,
                        shape = RoundedCornerShape(10.dp),
                    )
                    .background(WeftColors.Surface, RoundedCornerShape(10.dp))
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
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
}

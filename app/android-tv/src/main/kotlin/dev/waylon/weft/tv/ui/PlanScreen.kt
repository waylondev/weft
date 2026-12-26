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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.ButtonTone
import dev.waylon.weft.ui.tv.FocusOnReady
import dev.waylon.weft.ui.tv.SectionRow
import dev.waylon.weft.ui.tv.WeftButton
import dev.waylon.weft.ui.tv.tvKeyboardGuard

/**
 * 一句话片单。
 *
 * 与「搜索」的区别写在文案里：搜索是"我知道自己要什么"，这里是"你告诉我想什么样的晚上"。
 * 结果不是一个大列表，而是几行带理由的片单——每行标题就是模型给的那句理由，
 * 副标题如实写出实际用的检索词，用户能看见"AI 到底把我这句话理解成了什么"。
 */
@Composable
fun PlanScreen(
    vm: PlanViewModel,
    onOpen: (MediaItem) -> Unit,
    onBack: () -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    var inputFocused by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()
    // 这一页只有一个动作，进页焦点直接给它；按上才去改那句话。
    val runRequester = remember { FocusRequester() }
    FocusOnReady(requester = runRequester, key = Unit)

    // 标题行固定在滚动区之外：焦点进页时 Compose 会把目标裹进可见区、整页上移，
    // 标题就会被屏幕顶缘切掉一半（模拟器 1920×1080 实测）。滚动交给下面的表单区。
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 56.dp, vertical = 34.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            WeftButton(
                text = "返回",
                icon = Icons.Rounded.ArrowBack,
                tone = ButtonTone.Ghost,
                onClick = onBack,
            )
            Spacer(Modifier.width(22.dp))
            Column {
                Text("一句话片单", style = WeftType.Title, color = WeftColors.TextPrimary)
                Text(
                    text = "不用想关键词。说个场景，AI 拆成几组检索词，每一行的片子都来自真实搜索。",
                    style = WeftType.Body,
                    color = WeftColors.TextSecondary,
                )
            }
        }

        Spacer(Modifier.height(26.dp))

        Column(modifier = Modifier.weight(1f).verticalScroll(scroll)) {
            val shape = RoundedCornerShape(16.dp)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(66.dp)
                    .clip(shape)
                    .background(WeftColors.Surface)
                    .border(
                        width = if (inputFocused) 1.5.dp else 1.dp,
                        color = if (inputFocused) WeftColors.Accent else WeftColors.OutlineSoft,
                        shape = shape,
                    )
                    .padding(horizontal = 22.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (state.input.isEmpty()) {
                    Text(
                        text = "例如：想看点解压的，别超过十分钟",
                        style = WeftType.Body,
                        color = WeftColors.TextDisabled,
                    )
                }
                BasicTextField(
                    value = state.input,
                    onValueChange = vm::setInput,
                    singleLine = true,
                    textStyle = WeftType.Body.copy(color = WeftColors.TextPrimary),
                    cursorBrush = SolidColor(WeftColors.Accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { vm.run() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        // 遥控器上别让键盘跟着焦点糊上来，按确认才弹（见 tvKeyboardGuard）
                        .tvKeyboardGuard()
                        .onFocusChanged { inputFocused = it.isFocused },
                )
            }

            Spacer(Modifier.height(16.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                WeftButton(
                    text = when {
                        state.running -> "正在编排…"
                        else -> "生成片单"
                    },
                    icon = Icons.Rounded.AutoAwesome,
                    focusRequester = runRequester,
                    entryFocus = true,
                    entryPrimary = true,
                    onClick = vm::run,
                )
                Spacer(Modifier.width(14.dp))
                WeftButton(
                    text = "换个例子",
                    tone = ButtonTone.Ghost,
                    onClick = vm::useSample,
                )
                Spacer(Modifier.width(18.dp))
                Text(
                    text = if (vm.available) {
                        "生成后如果某一行是空的，说明那组词没搜到东西，不会用占位卡片补上。"
                    } else {
                        "AI 还没接上：到「设置 · AI 助手」填接口地址、模型和密钥，回来这里就能用。"
                    },
                    style = WeftType.Label,
                    color = WeftColors.TextDisabled,
                )
            }

            // 这一句一定要紧跟在按钮下面：以前它排在页面最底部，
            // 一行都没排出来时用户眼前只有那几个场景按钮，看不到任何解释。
            state.message?.let { msg ->
                Spacer(Modifier.height(18.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(WeftColors.Glass)
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                ) {
                    Text(msg, style = WeftType.Body, color = WeftColors.TextSecondary)
                }
            }

            if (state.rows.isEmpty()) {
                Spacer(Modifier.height(30.dp))
                Text(
                    text = "或者挑一个现成的场景",
                    style = WeftType.Label,
                    color = WeftColors.TextDisabled,
                )
                Spacer(Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    vm.samples.forEach { sample ->
                        WeftButton(
                            text = sample,
                            tone = ButtonTone.Ghost,
                            onClick = { vm.setSample(sample) },
                        )
                    }
                }
            }

            if (state.rows.isNotEmpty()) {
                Spacer(Modifier.height(30.dp))
                Column(verticalArrangement = Arrangement.spacedBy(26.dp)) {
                    state.rows.forEach { row ->
                        val listState = rememberLazyListState()
                        SectionRow(
                            title = row.title,
                            subtitle = "检索词：${row.intent.keywords}",
                            items = row.items,
                            onItemClick = onOpen,
                            listState = listState,
                        )
                    }
                }
            }

            if (state.rows.isNotEmpty()) {
                Spacer(Modifier.height(24.dp))
                Text(
                    text = "片单只解释「为什么这么排」，不替你决定看哪个——点开还是详情页，自己挑。",
                    style = WeftType.Label,
                    color = Color(0xFF5C6673),
                )
            }

            Spacer(Modifier.height(40.dp))
        }
    }
}

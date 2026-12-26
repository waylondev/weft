package dev.waylon.weft.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.waylon.weft.core.model.FeedSection
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.FocusOnReady
import dev.waylon.weft.ui.tv.GlassPanel
import dev.waylon.weft.ui.tv.KeywordChip

/**
 * 全部分区：chip 行放不下的那些，一屏列全。
 *
 * 存在的理由不是"再多一个二级页"，而是 chip 行必须短：分区表按接口能力全接上了，
 * 二十来枚挤在一行里，用户每次找"纪录片"都要横着扫一遍。这里铺成网格，一眼看全。
 * 选完即收起——这是"换个片看"的入口，不是另一个目的地。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CategoryPanel(
    sections: List<FeedSection>,
    selectedKey: String,
    onPick: (String) -> Unit,
    onClose: () -> Unit,
) {
    // 返回键先收面板，而不是退出首页
    androidx.activity.compose.BackHandler(enabled = true) { onClose() }
    val pickRequester = remember { FocusRequester() }
    // 焦点落在当前选中的那一枚上：打开面板就能看到"我原来在哪"，一次按键就能换到隔壁。
    // 没有选中项（理论上不该发生）就落在第一枚——**不能一个都不落**，否则焦点留在面板背后的
    // 首页网格上，用户按确认键是在改背后的东西。
    val focusKey = if (sections.any { it.key == selectedKey }) selectedKey else sections.firstOrNull()?.key
    FocusOnReady(requester = pickRequester, key = focusKey, attempts = 8, intervalMs = 60)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(WeftColors.Void.copy(alpha = 0.74f))
            .padding(horizontal = 40.dp, vertical = 12.dp)
            // 只吃触摸：clickable 默认可获焦，遥控器确认键会落到遮罩上把面板关掉。
            .pointerInput(Unit) { detectTapGestures { onClose() } },
        contentAlignment = Alignment.Center,
    ) {
        // 高度写死不靠内容自适应：真机上量出的高度会塌成 0，内容向下溢出被屏幕裁掉。
        GlassPanel(modifier = Modifier.fillMaxWidth(0.92f).height(300.dp)) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 26.dp, vertical = 14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("全部分区", style = WeftType.Title.copy(fontSize = 20.sp), color = WeftColors.TextPrimary)
                    Spacer(Modifier.width(10.dp))
                    Text("确认键切过去 · 返回收起", style = WeftType.Body, color = WeftColors.TextDisabled)
                    Spacer(Modifier.weight(1f))
                    KeywordChip(text = "收起", onClick = onClose)
                }
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    sections.forEach { section ->
                        val selected = section.key == selectedKey
                        KeywordChip(
                            text = HomeTabs.labelOf(section),
                            onClick = { onPick(section.key) },
                            focusRequester = if (section.key == focusKey) pickRequester else null,
                            forceFocused = selected,
                        )
                    }
                }
            }
        }
    }
}

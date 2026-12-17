package dev.waylon.weft.tv.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.waylon.weft.core.model.SubtitleDocument

/**
 * 自绘字幕层。
 *
 * 为什么不用播放器自带的字幕渲染：电视端 3 米外看，Media3 默认字幕又小又没底衬，
 * 亮场景下基本读不清。这里按"大字 + 半透明底 + 居中"重画，并且和弹幕一样按帧推进，
 * 不会因为页面 500ms 的状态节流出现延迟切换。
 *
 * 位置刻意留在底部控制条上方，控制条弹出时不会互相压住。
 */
@Composable
fun SubtitleLayer(
    document: SubtitleDocument,
    positionProvider: () -> Long,
    modifier: Modifier = Modifier,
) {
    var clock by remember(document) { mutableLongStateOf(0L) }
    LaunchedEffect(document) {
        while (true) {
            withFrameNanos { clock = positionProvider() }
        }
    }

    val cue = document.cueAt(clock) ?: return
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Box(
            modifier = Modifier
                .padding(bottom = 108.dp, start = 96.dp, end = 96.dp)
                .background(Color.Black.copy(alpha = 0.62f), RoundedCornerShape(8.dp))
                .padding(horizontal = 18.dp, vertical = 8.dp),
        ) {
            Text(
                text = cue.text,
                color = Color.White,
                fontSize = 26.sp,
                fontWeight = FontWeight.Medium,
                lineHeight = 36.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

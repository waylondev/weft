package dev.waylon.weft.tv.ui

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.waylon.weft.core.model.FeedSection
import dev.waylon.weft.tv.player.TvKeyBus
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftType

/**
 * 网格列数：与 [LazyVerticalGrid] 的排布必须是同一个数，上下移动按它换算行。
 *
 * 六列是"一屏列全"的上限：二十二个分区正好四行。再少一列就要多滚一屏，
 * 再多一行就出屏，都偏离了这个面板"一眼看全"的用途。
 */
private const val COLUMNS = 6

/**
 * 全部分区：当前源的分区一屏列全。
 *
 * 存在的理由不是"再多一个二级页"，而是 chip 行必须短：分区表按接口能力全接上了，
 * 二十来枚挤在一行里，用户每次找"纪录片"都要横着扫一遍。这里铺成网格，一眼看全。
 * 选完即收起——这是"换个片看"的入口，不是另一个目的地。
 *
 * 遥控器不走 Compose 焦点：面板用调用方持有的游标（[cursor] / [onCursor]），按键统一从
 * [TvKeyBus] 进（与播放页同一套）。理由是真机上"给面板要焦点"这条路反复失效——
 * `requestFocus()` 会正常返回却不真的给焦点，于是方向键作用在背后的首页网格上、
 * 确认键改的是背后的卡；换窗口（Dialog）又会绕开 `Activity.dispatchKeyEvent`，
 * 描边因为输入态没更新而整片消失。游标 + forceFocused 两头都不依赖：
 * 高亮由应用自己的索引画，按键由应用自己在最外层接。
 *
 * 游标状态由 [HomeScreen] 持有而不是面板内部 remember：面板跟着 `categoriesOpen` 反复进出组合，
 * 状态挂在面板里就可能在一次重组中被重建（真机复现：手指点开后按下的第一个方向键，游标高亮
 * 停回起点不动）。归属跟着"面板是否打开"走，才是最稳的锚点。
 */
@Composable
internal fun CategoryPanel(
    sections: List<FeedSection>,
    /** 当前源的显示名：面板只列这一个源的分区，标题里得写清是哪个源。 */
    sourceName: String = "",
    selectedKey: String,
    cursor: Int,
    onCursor: (Int) -> Unit,
    onPick: (String) -> Unit,
    onClose: () -> Unit,
) {
    val gridState = rememberLazyGridState()
    // 按键入口只挂一次，所以体内读到的必须是"最新一帧"的值，不能是首帧捕获的那一份。
    val latestCursor by rememberUpdatedState(cursor)
    val latestSections by rememberUpdatedState(sections)
    val latestOnCursor by rememberUpdatedState(onCursor)
    val latestOnPick by rememberUpdatedState(onPick)
    val latestOnClose by rememberUpdatedState(onClose)

    // 同一行内左右移动不跨行：跨行在网格里像"跳了一格"，用户按右键不该换行。
    fun moveWithinRow(step: Int) {
        val target = latestCursor + step
        if (target in latestSections.indices && target / COLUMNS == latestCursor / COLUMNS) {
            latestOnCursor(target)
        }
    }

    fun moveBetweenRows(step: Int) {
        val target = latestCursor + step * COLUMNS
        if (target in latestSections.indices) latestOnCursor(target)
    }

    // 只挂一次：面板开着就一直是同一个入口，跟着每次组合重挂只会制造空窗期。
    DisposableEffect(Unit) {
        val handler: (Int, Int) -> Boolean = handler@{ keyCode, action ->
            if (action != KeyEvent.ACTION_DOWN) return@handler false
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> { moveWithinRow(-1); true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { moveWithinRow(1); true }
                KeyEvent.KEYCODE_DPAD_UP -> { moveBetweenRows(-1); true }
                KeyEvent.KEYCODE_DPAD_DOWN -> { moveBetweenRows(1); true }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    latestSections.getOrNull(latestCursor)?.let { latestOnPick(it.key) }
                    true
                }
                // 返回键先收面板，而不是退出首页
                KeyEvent.KEYCODE_BACK -> { latestOnClose(); true }
                else -> false
            }
        }
        TvKeyBus.push(handler)
        onDispose { TvKeyBus.remove(handler) }
    }

    // 游标被切掉一半时才滚，而且只补露不出来的那几像素：分区不止四行（接了别的源就更多），
    // 一屏放不下；而"半截可见"在网格看来也算可见——不按像素对齐，高亮就会卡在面板下沿被切一半。
    LaunchedEffect(cursor) {
        val info = gridState.layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.index == cursor } ?: return@LaunchedEffect
        val below = item.offset.y + item.size.height - info.viewportEndOffset
        when {
            below > 0 -> gridState.animateScrollBy(below.toFloat())
            item.offset.y < 0 -> gridState.animateScrollBy(item.offset.y.toFloat())
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            // 遮罩只压到 0.5：面板是"在首页上换个分区看"，背后的内容还该看得见，
            // 压成 0.74 就是一整块黑，像跳到了另一个页面。
            .background(WeftColors.Void.copy(alpha = 0.52f))
            // 只吃触摸：clickable 默认可获焦，遥控器确认键会落到遮罩上把面板关掉。
            .pointerInput(Unit) { detectTapGestures { onClose() } },
        contentAlignment = Alignment.TopCenter,
    ) {
        // 一块贴着顶部的整幅面板，不再是悬在中间的小卡片：
        // 分区是"内容区的目录"，从哪来、回哪去都该和 chip 行对齐，居中悬浮会让人找不到视线起点。
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 40.dp, vertical = 10.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(WeftColors.Surface.copy(alpha = 0.98f))
                .padding(horizontal = 26.dp, vertical = 18.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .width(3.dp)
                        .height(18.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(WeftColors.Accent),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "全部分区",
                    style = WeftType.Title.copy(fontSize = 22.sp),
                    color = WeftColors.TextPrimary,
                )
                if (sourceName.isNotBlank()) {
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = sourceName,
                        style = WeftType.Label,
                        color = WeftColors.Accent,
                    )
                }
                Spacer(Modifier.width(14.dp))
                Text("确认键切换 · 返回收起", style = WeftType.Body, color = WeftColors.TextDisabled)
                Spacer(Modifier.weight(1f))
                // 收起不再是角落里的胶囊，而是右上一枚图标位：它跟标题同一行，读起来像"关闭"。
                CategoryCloseChip(onClose)
            }
            Spacer(Modifier.height(16.dp))
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Fixed(COLUMNS),
                cacheWindow = WallGrid.FocusCacheWindow,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(236.dp),
            ) {
                itemsIndexed(sections, key = { _, section -> section.key }) { index, section ->
                    CategoryTile(
                        text = HomeTabs.labelOf(section),
                        // 两行：面板是"全部分区"的最后一站，长名（A 站"新鲜事&正能量"这类）
                        // 在六列里一行放不下，折行也不能省成省略号。
                        maxLines = 2,
                        selected = section.key == selectedKey,
                        focused = index == cursor,
                        onClick = { onPick(section.key) },
                    )
                }
            }
        }
    }
}

/**
 * 面板里的分区格。
 *
 * 和 chip 行同一套语言（窄胶囊、弱底、无描边），只在"高亮"时用主色：白色描边 + 白字
 * 在一屏 22 个格子上会变成一墙霓虹灯，比背景内容还抢眼。
 */
@Composable
private fun CategoryTile(
    text: String,
    maxLines: Int,
    selected: Boolean,
    focused: Boolean,
    onClick: () -> Unit,
) {
    val bg = when {
        focused -> WeftColors.Accent.copy(alpha = 0.22f)
        selected -> WeftColors.Accent.copy(alpha = 0.14f)
        else -> WeftColors.TextPrimary.copy(alpha = 0.05f)
    }
    val border = if (focused) WeftColors.Accent else if (selected) WeftColors.Accent.copy(alpha = 0.45f) else Color.Transparent
    val textColor = if (focused) WeftColors.TextPrimary else if (selected) WeftColors.Accent else WeftColors.TextSecondary
    Box(
        modifier = Modifier
            .height(52.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(10.dp))
            .pointerInput(Unit) { detectTapGestures { onClick() } },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = WeftType.Label.copy(fontSize = 15.sp, lineHeight = 18.sp),
            color = textColor,
            maxLines = maxLines,
            textAlign = TextAlign.Center,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 6.dp),
        )
    }
}

/** 面板右上角的关闭位：一个圆形图标，不抢标题的视觉重量。 */
@Composable
private fun CategoryCloseChip(onClose: () -> Unit) {
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(RoundedCornerShape(50))
            .background(WeftColors.TextPrimary.copy(alpha = 0.06f))
            .pointerInput(Unit) { detectTapGestures { onClose() } },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Rounded.Close,
            contentDescription = "收起",
            tint = WeftColors.TextSecondary,
            modifier = Modifier.size(18.dp),
        )
    }
}

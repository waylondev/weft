package dev.waylon.weft.tv.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.waylon.weft.core.model.FeedSection
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.ButtonTone
import dev.waylon.weft.ui.tv.ErrorPane
import dev.waylon.weft.ui.tv.FocusableSurface
import dev.waylon.weft.ui.tv.FocusMemory
import dev.waylon.weft.ui.tv.HistoryCard
import dev.waylon.weft.ui.tv.PosterCard
import dev.waylon.weft.ui.tv.WeftButton
import dev.waylon.weft.ui.tv.loadMoreNearEnd
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.runtime.remember
import dev.waylon.weft.tv.player.TvKeyBus
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableIntStateOf

@Composable
internal fun HomeContent(
    section: FeedSection?,
    onOpen: (MediaItem) -> Unit,
    gridState: LazyGridState,
    /** 冷启动焦点落点：内容墙首卡。 */
    entryRequester: FocusRequester?,
    /** 内容墙首卡的焦点入口：分区行往下落到它身上。 */
    wallRequester: FocusRequester,
    /** 首卡往上：有分区行就回分区行，没有就交给 Compose。 */
    headerExitUp: (() -> Boolean)? = null,
    /** 内容墙是否接管遥控器（自持游标）。由首页在"进内容区/回顶部"时切换。 */
    wallActive: Boolean = false,
    /** 从分区行按 ↓ 主动进墙时递增：强制回到第一排第一张（详情返回的位置恢复不受影响）。 */
    entryTick: Int = 0,
    /** 光标在第一排再往上：交回上面的分区行/页签。 */
    onWallExit: () -> Unit = {},
    loadingMore: Boolean,
    /** 续页失败/超时：墙尾给触摸可点的重试；TV 滚到底会自动重试，不进遥控器焦点链。 */
    loadMoreError: Boolean = false,
    onRetryLoadMore: () -> Unit = {},
    /** 这一屏的第一页还在路上。 */
    loadingSection: Boolean = false,
    /** 这一区已经翻到上游给不出下一页：墙尾如实说一句，别让用户以为翻页坏了。 */
    endHint: String? = null,
    emptyHint: String = "这个分区暂时没有内容",
    onLoadMore: () -> Unit,
    error: String?,
    onRetry: () -> Unit,
    failedSources: List<String>,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val pad = if (compact) 30.dp else WeftDimen.ScreenPadding
    val items = section?.items.orEmpty()

    // 续页靠滑到底自动触发，和搜索结果、我的库同一处逻辑；这里不再摆「加载更多」按钮。
    gridState.loadMoreNearEnd(enabled = section != null && section.providerId.isNotBlank(), onLoadMore = onLoadMore)

    // 从详情/播放返回的落点恢复，放在下面 cursor 声明之后（它只写游标）。

    BoxWithConstraints(modifier) {
        // 列数按"这一屏有多宽"算，而不是写死：同一个 APK 要落在 960dp 的盒子和 4K 电视上。
        // 阈值与搜索结果、我的库共用 [WallGrid] 一处，三页才对得齐。
        val columns = WallGrid.columns(maxWidth, compact)
        val gap = WeftDimen.CardGap
        // 格宽自己算：LazyVerticalGrid 只负责摆格子，卡片要知道自己到底多宽多高。
        val cellWidth = (maxWidth - pad * 2 - gap * (columns - 1)) / columns
        // 封面按 16:9 是理想值；但一屏必须完整放下两排，所以还要按**可用高度**反推一次，
        // 取两者的小值：高屏（85 寸）走 16:9，矮屏（手机横屏）自动收一点高度，
        // 保证第二排不被切。第三排刻意露出约 40dp，是"下面还有"的提示。
        val gapV = 18.dp
        val available = maxHeight - 6.dp - 48.dp
        val peek = if (available >= 600.dp) 40.dp else 0.dp
        val maxCoverByHeight = (available - gapV - peek) / 2 - WeftDimen.CardTextBlock
        val naturalCover = WallGrid.coverHeight(cellWidth = cellWidth)
        val coverHeight = if (maxCoverByHeight >= naturalCover) {
            naturalCover
        } else {
            // 兜底不让封面缩成一条：至少留理想值的 62%，宁可让第三排放不下。
            maxCoverByHeight.coerceAtLeast(naturalCover * 0.62f)
        }

        // ---- 遥控器：内容墙自持游标 ----
        // 这一版不再跟 Compose 焦点较劲。真机反复验证过两件事：
        // 1) requestFocus() 会「正常返回却不真的给焦点」，重试多少帧都没用；
        // 2) 懒网格把走远的卡片连同焦点一起回收，Compose 还不补发失焦回调，
        //    上层记账会一直以为"光标在那张已经不存在的卡上"——画面没有描边、上下键全无反应。
        // 所以按电视 App 的成熟做法来：应用自己持一个游标 → forceFocused 画高亮 →
        // 按键在 Activity 层的 TvKeyBus 先过一遍（与播放页、分区面板同一套）。
        // 左右在本行内走，上下按列数跨行，到底自动续页，第一排再往上交回分区行。
        val cardCount = items.size
        // 「错误条」是整行 item，卡片在网格里的序号要加上它。
        val headerCount = if (error != null) 1 else 0
        // 从详情/播放返回要落回"原来那张卡"：记的是首页自己的游标，不借系统焦点。
        //
        // 以前这里靠 FocusMemory 的返回标志，而首页的光标是应用自持的（卡片不再拿系统焦点），
        // 那个标志既不会写准、也不会被消费——结果是每次从详情回来都落回第一张，
        // 更糟的是它还拿内容列表当触发条件，续页一次就把画面滚回旧位置（"到底又跳回顶部"）。
        var cursor by remember(section?.key) {
            mutableIntStateOf(if (HomeSpot.key == section?.key) HomeSpot.cursor else 0)
        }
        val latestCursor by rememberUpdatedState(cursor)
        // 仅当用户用手指拖动过网格时，下一次遥控器按键才把游标对齐到当前可见排。
        // 遥控器逐行下移造成的滚动不算“触摸滚走”：绝不能用可见区反推游标，否则目标排在
        // 视口外、尚未组合时，游标会被第一可见卡拉回去，在最后可见排与第一排之间振荡，
        // 画面反复跳顶，看起来像“加载后又回到开头、内容重复”。
        var userTouched by remember { mutableStateOf(false) }
        // cursor 会随 section.key 变化被 remember 重建（启动时 section 为 null、内容到达后 key 才确定，
        // 至少重建一次），而按键 handler 常驻在 DisposableEffect(wallActive) 里、不会跟着重注册；
        // 直接在 handler 里写 cursor 可能写到已废弃的旧 state，UI 仍读新 state，表现为方向键全无反应、
        // 游标恒为 0（真机复现：推荐页 RIGHT/DOWN 都不动）。用 updatedState 始终调用当前组合的 setter。
        val latestSetCursor by rememberUpdatedState<(Int) -> Unit> { value -> cursor = value }
        val latestItems by rememberUpdatedState(items)
        val latestColumns by rememberUpdatedState(columns)
        val latestLoadMore by rememberUpdatedState(onLoadMore)
        val latestOpen by rememberUpdatedState(onOpen)
        val latestWallExit by rememberUpdatedState(onWallExit)
        val latestSectionKey by rememberUpdatedState(section?.key)

        // 游标任何变化都同步给 HomeSpot：首页被详情/其他一级页盖住再回来时，局部 remember
        // 已销毁，靠它恢复到最后位置（也覆盖触摸滑动后、应用游标尚未移动的情况）。
        LaunchedEffect(cursor, section?.key) {
            HomeSpot.key = section?.key
            HomeSpot.cursor = cursor
        }

        // 进详情/播放前记下"哪一区、第几张"。遥控器确定键与触摸/鼠标点击必须走同一处：
        // 只在确定键里记录时，触摸进入后 HomeSpot 仍是旧值，返回游标归零，
        // "整排可见"跟随效应会把本来停在中部的网格强行拉回顶部（真机复现）。
        val markAndOpen: (MediaItem, Int) -> Unit = { item, index ->
            HomeSpot.key = latestSectionKey
            HomeSpot.cursor = index
            latestOpen(item)
        }
        // 换分区：游标必须回第一张，连滚动位置一起回顶。
        // 之前这里只做 clamp（游标 >= 条数才夹回），于是从「更多」挑一个新区之后，
        // 游标还停在上一区的那一排上，新内容直接从中间开始显示——用户原话
        // "新切换的主题还停留在最下面"。只有"同一区内容变少"才走 clamp，
        // 换 key 一定回零。
        var cursorSection by remember { mutableStateOf<String?>(section?.key) }
        LaunchedEffect(section?.key, cardCount) {
            val key = section?.key
            if (key != cursorSection) {
                cursorSection = key
                cursor = 0
                runCatching { gridState.scrollToItem(0) }
            } else if (cursor >= cardCount) {
                cursor = (cardCount - 1).coerceAtLeast(0)
            }
        }

        // 从分区行按 ↓ 主动进墙：无论之前停在第几排，都回到这一区第一排第一张并滚到顶。
        // 只由显式 entryTick 触发；从详情/播放返回靠 HomeSpot 恢复原卡，不能被这里清零。
        LaunchedEffect(entryTick) {
            if (entryTick > 0) {
                cursor = 0
                runCatching { gridState.scrollToItem(0) }
            }
        }

        // 滚动画面上已经由上面的 cursor 初值 + 下面的"整排可见"跟随逻辑负责，
        // 这里不再有任何"恢复时把画面顶回去"的代码。

        // 注意：判空只能写在 handler 体内。写成 DisposableEffect 的守卫会让"首帧还没有内容"
        // 那次组合永远不再注册（key 没变、effect 不重跑），结果就是"内容出来了，方向键还是没人接"。
        DisposableEffect(wallActive) {
            if (!wallActive) return@DisposableEffect onDispose { }
            val handler: (Int, Int) -> Boolean = handler@{ keyCode, action ->
                if (action != android.view.KeyEvent.ACTION_DOWN) return@handler false
                android.util.Log.i("WeftKey", "wall key=$keyCode")
                val total = latestItems.size
                if (total == 0) return@handler false
                val cols = latestColumns.coerceAtLeast(1)
                val rawCur = latestCursor.coerceIn(0, total - 1)
                // 触摸滑动只滚画面、不移动自持游标：只有“刚用手指拖过”才在按键瞬间把游标
                // 对齐到当前可见排的排首。遥控器自己逐行移动时，目标排可能还在视口外、尚未
                // 组合，这里绝不能拿第一可见卡反推重置，否则游标会在最后可见排与第一排之间
                // 振荡，画面反复跳回顶部，看起来像“加载后又回到开头、内容重复”。
                val visibleCards = gridState.layoutInfo.visibleItemsInfo
                    .mapNotNull { vi -> (vi.index - headerCount).takeIf { it >= 0 } }
                val cur = if (userTouched) {
                    userTouched = false
                    val firstVisible = visibleCards.minOrNull() ?: rawCur
                    (firstVisible / cols * cols).coerceIn(0, total - 1)
                } else {
                    rawCur
                }
                when (keyCode) {
                    android.view.KeyEvent.KEYCODE_DPAD_LEFT -> {
                        if (cur % cols == 0) return@handler true
                        latestSetCursor(cur - 1)
                        true
                    }
                    android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (cur % cols == cols - 1 || cur + 1 >= total) return@handler true
                        latestSetCursor(cur + 1)
                        true
                    }
                    android.view.KeyEvent.KEYCODE_DPAD_UP -> {
                        val target = cur - cols
                        if (target < 0) {
                            android.util.Log.i("WeftKey", "wall UP at top -> exit")
                            // 已经在第一排：放开墙，把按键权还给上面那一排。
                            // 必须**消费**这一下（true）：系统焦点这时候还停在分区行/页签上
                            // （进墙时故意没清），交回几何导航反而会让它自己再挪一格。
                            latestWallExit()
                            true
                        } else {
                            latestSetCursor(target)
                            true
                        }
                    }
                    android.view.KeyEvent.KEYCODE_DPAD_DOWN -> {
                        android.util.Log.i("WeftKey", "wall DOWN cur=$cur raw=$rawCur vis=${visibleCards.size} total=$total cols=$cols")
                        val target = cur + cols
                        // 已经站在最后一排：这一下 DOWN 就是"我要更多"，直接续页。
                        if (target >= total) latestLoadMore() else latestSetCursor(target)
                        true
                    }
                    android.view.KeyEvent.KEYCODE_DPAD_CENTER,
                    android.view.KeyEvent.KEYCODE_ENTER,
                    android.view.KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                        // 进详情/播放前记下"哪一区、第几张"，返回时落回原卡；与触摸点击同一入口。
                        latestItems.getOrNull(cur)?.let { markAndOpen(it, cur) }
                        true
                    }
                    android.view.KeyEvent.KEYCODE_BACK -> {
                        // 内容墙内返回：先回分区行并放开墙按键，不直接退出应用。
                        latestWallExit()
                        true
                    }
                    else -> false
                }
            }
            // 栈式注册：播放页/分区面板盖在上面，它们一退这一层就自动恢复，
            // 不会再出现"从播放页回到首页，内容墙彻底点不动"。
            TvKeyBus.push(handler)
            onDispose { TvKeyBus.remove(handler) }
        }

        // 游标那一排必须**整排**可见：高亮只要被裁掉一半，电视上看着就等于"高亮没了"。
        // 用卡片实测几何（offset/size）算精确位移，不再用"行数 × 行高"估——估算会半排半排地偏。
        // 只跟随「游标移动」（遥控器方向键）。分页 append 会让 cardCount 变化，
        // 若把它也当 key，触摸滑到底加载后会用停在顶部的旧游标把画面猛拉回顶（真机复现的「加载后跳回顶端」）。
        LaunchedEffect(cursor) {
            if (cardCount == 0) return@LaunchedEffect
            val cols = columns.coerceAtLeast(1)
            val gridIndex = headerCount + cursor
            // 这里必须有"等布局"的耐心：从详情返回时这一帧网格还没量出任何可见项，
            // 早先遇到空布局就直接 return，等于永远不滚——用户看到的就是"从深处看完视频回来，
            // 画面停在第一排，原来那张卡不见了"。空布局要等到有可见项再算，最多等 8 帧。
            var rounds = 0
            while (rounds < 8) {
                rounds++
                val info = gridState.layoutInfo
                val visible = info.visibleItemsInfo
                if (visible.isEmpty()) {
                    withFrameNanos { }
                    continue
                }
                val target = visible.firstOrNull { it.index == gridIndex }
                if (target != null) {
                    val below = target.offset.y + target.size.height - info.viewportEndOffset
                    val above = target.offset.y - info.viewportStartOffset
                    val delta = when {
                        above < 0 -> above
                        below > 0 -> below
                        else -> 0
                    }
                    if (delta == 0) return@LaunchedEffect
                    gridState.scrollBy(delta.toFloat())
                } else {
                    // 目标卡还没进组合（刚跨到视口外的下一排，或快速移动）：按行高估算会有偏差，
                    // 直接把目标格滚进视口，下一帧再做最小位移精修，避免下一次按键时它仍不可见。
                    gridState.scrollToItem(gridIndex)
                }
                withFrameNanos { }
            }
        }

        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            state = gridState,
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectDragGestures { _, _ -> userTouched = true }
                },
            contentPadding = PaddingValues(start = pad, end = pad, top = 6.dp, bottom = 48.dp),
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalArrangement = Arrangement.spacedBy(gapV),
        ) {
            error?.let { message ->
                item(span = { GridItemSpan(maxLineSpan) }) {
                    ErrorPane(message = message, onRetry = onRetry)
                }
            }

            // 这里不摆「继续观看」：首页就是"这个分区现在有什么"，
            // 续播入口在「我的 · 观看记录」，两者不混在一屏。

            if (items.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.fillMaxWidth().height(220.dp), contentAlignment = Alignment.Center) {
                        // 正在取第一页时不能说"没有内容"——那句话会让人直接退出去。
                        if (loadingSection) {
                            Text(
                                text = "正在加载…",
                                style = WeftType.Body,
                                color = WeftColors.TextSecondary,
                            )
                        } else {
                            // 不是"还在加载"就必须给出口：一页没取到（超时/失败/确实空）时，
                            // 只写一句话会让遥控器无处可去——这里永远配一个能按的重试。
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = emptyHint,
                                    style = WeftType.Body,
                                    color = WeftColors.TextSecondary,
                                )
                                Spacer(Modifier.height(14.dp))
                                WeftButton(text = "重试", onClick = onRetry, tone = ButtonTone.Ghost)
                            }
                        }
                    }
                }
            }

            itemsIndexed(items, key = { _, item -> item.id.toString() }) { index, item ->
                // 只有第一张卡承担"冷启动落点"；「继续观看」在的时候它已经接走了。
                val isFirst = index == 0
                // 卡宽就吃这一格的实际宽度（上面算好的 cellWidth），封面固定 16:9。
                PosterCard(
                        item = item,
                        onClick = { markAndOpen(item, index) },
                        width = cellWidth,
                        coverHeight = coverHeight,
                        modifier = when {
                            // 内容墙首卡往上就是分区行：几何搜索会一路飞到顶栏，
                            // 把中间那一整行分区跳过去——真机上用户按 ↑ 会直接落在源胶囊上。
                            isFirst && headerExitUp != null ->
                                Modifier.crossFocus(Key.DirectionUp) { headerExitUp() }

                            else -> Modifier
                        },
                        // 第一张卡保留 requester：冷启动落点与"从上面往下"的交接仍走它。
                        focusRequester = if (isFirst) wallRequester else null,
                        // 高亮由应用自己的游标决定，不依赖系统焦点（真机上后者随时可能空掉）。
                        forcedFocus = wallActive && index == cursor,
                        active = wallActive,
                        entryFocus = isFirst,
                        // 返回还焦点靠它落回"原来的位置"：看过即隐藏的墙里，原卡常常已经不在了。
                        focusIndex = index,
                        // 整面墙都是当前选中的同一个源，左上角再挂「B站/A站」是重复信息，
                        // 还压住封面；源标识只在「我的」这类全源混合列表里出现。
                        showBadge = false,
                )
            }

            if (loadingMore) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                        Text("正在加载更多…", style = WeftType.Body, color = WeftColors.TextSecondary)
                    }
                }
            }

            if (loadMoreError && !loadingMore) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.fillMaxWidth().padding(vertical = 14.dp), contentAlignment = Alignment.Center) {
                        Text(
                            text = "加载失败，点此重试",
                            style = WeftType.Body,
                            color = WeftColors.Accent,
                            modifier = Modifier.clickable(onClick = onRetryLoadMore),
                        )
                    }
                }
            }

            // 单个源挂了不盖整页，只在末尾交代一句「谁没来」，点一下重试。
            if (failedSources.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    SourceHealthBar(names = failedSources, onRetry = onRetry)
                }
            }
        }

        // 「到底了」贴在墙的下沿，而不是做成列表最后一项：
        // 最后一项永远组合不出来，光标也走不进去，写了等于没写。
        //
        // 但它只在**光标走到最后一排**时才浮出来：早先只要 hasMore=false 就常驻，
        // 首屏还停在第一排、卡片正往下铺满屏幕时，这行字横在卡片中间，
        // 既挡内容又让人误以为"这里没东西了"。
        // 判据用游标而不是 canScrollForward：网格底部还有留白，"滚不动"会晚一步才成立。
        val cols = columns.coerceAtLeast(1)
        val lastRowStart = ((items.size - 1) / cols) * cols
        // 焦点到最后一排，或触摸 / 滚动把最后一张卡滚进视口，都给到底提示。
        // 末行常常只剩 1 张卡：遥控器从倒数第二行按 DOWN 会被「没有下一页」拦住、
        // 焦点落不到末卡，只看焦点游标会漏提示，因此再用末卡可见性兜底。
        val lastCardGridIndex = headerCount + items.size - 1
        val lastCardVisible = gridState.layoutInfo.visibleItemsInfo
            .any { it.index == lastCardGridIndex }
        val reachedEnd = cursor >= lastRowStart || lastCardVisible
        if (endHint != null && items.isNotEmpty() && !loadingMore && !loadMoreError && reachedEnd) {
            Text(
                text = endHint,
                style = WeftType.Mono,
                color = WeftColors.TextDisabled,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 8.dp)
                    .clip(RoundedCornerShape(50))
                    .background(WeftColors.Void.copy(alpha = 0.72f))
                    .padding(horizontal = 14.dp, vertical = 5.dp),
            )
        }
    }
}

/**
 * 胶囊的三层视觉语言。
 *
 * 一行里混着三类东西——页面（推荐/热门）、内容源（B站/A站）、分区（动画/影视）——
 * 之前它们尺寸完全一样，用户分不清哪一行是"换页"、哪一行是"换频道"。
 * 现在字号 24 / 15 / 13、高度 46 / 34 / 30、字重 Bold / Medium / Regular，
 * 三米外也能一眼分出层级。
 */
internal enum class PillTier { Page, Source, Chip }

/**
 * 胶囊：页签、源、分区 chip 共用。
 *
 * 选中态用底色 + 描边双保险：只描边的话，电视上隔三米看不出哪个是当前分区。
 */
@Composable
internal fun Pill(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    tier: PillTier = PillTier.Chip,
    small: Boolean = false,
    /** 这一枚的焦点入口：方向键桥要能把焦点直接放到它身上。 */
    focusRequester: FocusRequester? = null,
    /** 第二入口：同一枚可能被两处（"回到原位"、逐格横滚）分别指向。 */
    altRequester: FocusRequester? = null,
    /** 焦点落到这一枚上时回调一次（真）：分区"焦点即切"靠它，不用再按确认键。 */
    onFocus: (() -> Unit)? = null,
    /** 这一排是否持有光标：内容墙接管时关掉，系统焦点残留也不会多亮一个框。 */
    active: Boolean = true,
    /** 应用游标正停在这一枚上：高亮照游标画，不等系统焦点。 */
    forceFocused: Boolean = false,
    /**
     * 按键桥必须挂在**这一枚**的 modifier 上，不能挂在它们所在的 Row 上。
     *
     * Compose 只把按键派发给焦点路径上的节点：Row 自己不可聚焦，就不在路径里，
     * 挂在它身上的 onPreviewKeyEvent 永远收不到事件（真机表现：分区行按下键，
     * 几何搜索把光标搬回左上角那枚「推荐」页签）。
     */
    keyModifier: Modifier = Modifier,
) {
    val isPage = tier == PillTier.Page
    val isSource = tier == PillTier.Source
    // 分区胶囊：未选就是"纯文字"（无底无边），选中是 accent 淡填充。
    // 以前每枚都描一圈白边，一排十来个看起来像贴了一行标签贴纸，用户原话"这一堆比较丑"。
    // 分区的语义本来就轻——它只是"换个内容看"，不该和页面级抢视觉重量。
    var focusedRaw by remember { mutableStateOf(false) }
    val focused = (focusedRaw || forceFocused) && active
    val bg by animateColorAsState(
        targetValue = when {
            selected -> WeftColors.Accent.copy(alpha = 0.18f)
            isPage -> Color.Transparent
            isSource -> Color.White.copy(alpha = 0.05f)
            focused -> Color.White.copy(alpha = 0.10f)
            else -> Color.Transparent
        },
        label = "pillBg",
    )
    val fg = if (selected) WeftColors.Accent else WeftColors.TextSecondary
    val height = when (tier) {
        PillTier.Page -> 46.dp
        PillTier.Source -> 34.dp
        PillTier.Chip -> if (small) 30.dp else 32.dp
    }
    val fontSize = when (tier) {
        PillTier.Page -> 24.sp
        PillTier.Source -> 15.sp
        PillTier.Chip -> if (small) 12.5.sp else 14.sp
    }
    FocusableSurface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        focusScale = 1.04f,
        glow = false,
        chrome = false,
        focusRequester = focusRequester,
        altRequester = altRequester,
        onFocused = { isFocused ->
            focusedRaw = isFocused
            if (isFocused) onFocus?.invoke()
        },
        modifier = Modifier.height(height).then(keyModifier),
    ) {
        Row(
            modifier = Modifier
                // 只吃高度、不吃宽度：胶囊宽度必须跟着文字走。
                // 原来写 fillMaxSize，放进 Row 里第一个胶囊就把整行吃掉，
                // 「热门」和「搜索」被挤成 0 宽——电视上就是只剩一个巨大的「推荐」。
                .fillMaxHeight()
                .clip(RoundedCornerShape(50))
                .background(bg)
                // 焦点框：电视上"光标在哪"必须一眼可见。以前分区只有一层淡底，
                // 隔三米根本看不出焦点；现在有焦点就描一圈 accent。
                .border(
                    width = when {
                        focused -> 2.dp
                        isSource -> 1.dp
                        else -> 0.dp
                    },
                    color = when {
                        focused -> WeftColors.Accent
                        !isSource -> Color.Transparent
                        selected -> WeftColors.Accent.copy(alpha = 0.45f)
                        else -> WeftColors.Outline.copy(alpha = 0.6f)
                    },
                    shape = RoundedCornerShape(50),
                )
                .padding(horizontal = when (tier) { PillTier.Page -> 6.dp; PillTier.Source -> 12.dp; else -> 14.dp }),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            icon?.let {
                Icon(
                    imageVector = it,
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(if (small) 14.dp else 16.dp),
                )
            }
            Text(
                text = text,
                style = WeftType.Label.copy(
                    fontSize = fontSize,
                    fontWeight = when (tier) {
                        PillTier.Page -> FontWeight.Bold
                        PillTier.Source -> FontWeight.Medium
                        else -> FontWeight.Normal
                    },
                ),
                color = if (selected) WeftColors.Accent else if (focused) WeftColors.TextPrimary else fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun HomeSkeleton() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(WeftDimen.ScreenPadding),
    ) {
        Spacer(Modifier.height(70.dp))
        Text(
            text = "WEFT · 首页",
            style = WeftType.Mono.copy(fontSize = 11.sp, letterSpacing = 2.4.sp),
            color = WeftColors.Accent,
        )
        Spacer(Modifier.height(12.dp))
        Text("正在连接内容源", style = WeftType.Display, color = WeftColors.TextPrimary)
        Spacer(Modifier.height(8.dp))
        Text("正在织入你的片单…", style = WeftType.Body, color = WeftColors.TextSecondary)
        Spacer(Modifier.height(52.dp))
        dev.waylon.weft.ui.tv.SkeletonRow()
        Spacer(Modifier.height(44.dp))
        dev.waylon.weft.ui.tv.SkeletonRow(wide = true)
    }
}

/**
 * 首页上次停在哪一区第几张。
 *
 * 只服务一件事：从详情/播放退回来，光标落在原来那张卡上。
 * 之所以不放在 Compose 状态里：首页组合在切到详情时会被销毁，`remember` 一并没了；
 * 也不能交给系统焦点（首页光标是应用自持的，卡片根本不拿走焦点）。
 *
 * 换分区时不会被误用——读它的时候要带上分区 key 一起比对。
 */
internal object HomeSpot {
    var key: String? = null
    var cursor: Int = 0
}

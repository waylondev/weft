package dev.waylon.weft.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.waylon.weft.core.model.ContentState
import dev.waylon.weft.core.model.FeedSection
import dev.waylon.weft.core.model.MediaId
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.model.PagedState
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftTheme
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * 界面截图：把真实的 Compose 控件放到 JVM 上画一遍，落成 PNG。
 *
 * 为什么需要它：云主机跑不了模拟器（没有 /dev/kvm，也拿不到 emulator 包），
 * 但"首页到底长什么样、六列卡在 1920 宽下会不会挤、焦点描边认不认得出"这类问题
 * 不该只能等真机。这里画的是**同一批 composable**，不是重画的示意图。
 *
 * 只在显式要求时跑（CI 里跳过）：
 *   WEFT_SCREENSHOT=1 ./gradlew :app:android-tv:testDebugUnitTest --tests "*HomeScreenshotTest*"
 * 产物在 `WEFT_SHOT_DIR`（默认 build/screenshots）。
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-xhdpi", application = android.app.Application::class)
class HomeScreenshotTest {

    @get:Rule
    val rule = createComposeRule()

    private fun shot(name: String) {
        rule.waitForIdle()
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        val dir = File(System.getenv("WEFT_SHOT_DIR") ?: "build/screenshots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use {
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun item(i: Int) = MediaItem(
        id = MediaId("demo", "BV$i"),
        title = listOf(
            "关于我转生变成史莱姆这档事",
            "孤独摇滚！",
            "赛博朋克：边缘行者",
            "葬送的芙莉莲",
            "间谍过家家",
            "冬日烟火 4K 修复版",
        )[i % 6],
        subtitle = "第 ${i + 1} 集",
        posterUrl = null,
        durationMs = 24 * 60_000L,
        badge = if (i % 3 == 0) "23 分钟" else null,
    )

    private fun section(key: String, title: String, count: Int) =
        FeedSection(key = key, title = title, items = List(count) { item(it) })

    /** 推荐页：顶部源/动作栏 + 推荐内容墙（继续观看已移到「我的」页）。 */
    @Test
    fun recommendTab() {
        assumeTrue(System.getenv("WEFT_SCREENSHOT") == "1")
        rule.setContent {
            WeftTheme {
                Column(Modifier.fillMaxSize().background(WeftColors.Void)) {
                    val sourceRequester = remember { FocusRequester() }
                    val searchRequester = remember { FocusRequester() }
                    val chipRequester = remember { FocusRequester() }
                    val firstCardRequester = remember { FocusRequester() }
                    val firstRowUpRequester = remember { FocusRequester() }
                    HomeTopBar(
                        onSearch = {}, onMine = {}, onSettings = {}, compact = false,
                        sourceRequester = sourceRequester,
                        searchRequester = searchRequester,
                        chipRequester = chipRequester,
                        onZone = {},
                    )
                    HomeContent(
                        wall = ContentState.Success(section("recommend", "推荐", 12).items),
                        onOpen = {},
                        gridState = rememberLazyGridState(),
                        firstCardRequester = firstCardRequester,
                        firstRowUpRequester = firstRowUpRequester,
                        actionFocusRequester = remember { FocusRequester() },
                        onZone = {},
                        pagedState = PagedState.End,
                        onRetryLoadMore = {},
                        onLoadMore = {},
                        onRetry = {},
                        failedSources = emptyList(),
                        compact = false,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        shot("home-recommend")
    }

    /** 热门页：源行之下多一排分区 chip + 内容墙。 */
    @Test
    fun hotTab() {
        assumeTrue(System.getenv("WEFT_SCREENSHOT") == "1")
        val chips = listOf("动画", "影视", "游戏", "知识", "音乐", "生活", "全站", "直播")
            .map { it to it }
        rule.setContent {
            WeftTheme {
                Column(Modifier.fillMaxSize().background(WeftColors.Void)) {
                    val sourceRequester = remember { FocusRequester() }
                    val searchRequester = remember { FocusRequester() }
                    val chipRequester = remember { FocusRequester() }
                    val firstCardRequester = remember { FocusRequester() }
                    val firstRowUpRequester = remember { FocusRequester() }
                    HomeTopBar(
                        onSearch = {}, onMine = {}, onSettings = {}, compact = false,
                        sourceRequester = sourceRequester,
                        searchRequester = searchRequester,
                        chipRequester = chipRequester,
                        onZone = {},
                    )
                    ChipRow(
                        sections = chips.map { FeedSection(key = it.first, title = it.second, items = emptyList()) },
                        selectedKey = "影视",
                        onSelect = {},
                        onMore = {},
                        compact = false,
                        chipRequester = chipRequester,
                        firstCardRequester = firstCardRequester,
                        wallActionRequester = remember { FocusRequester() },
                        wallHasContent = true,
                        wallAtTop = true,
                        onRequestEnterWall = {},
                        sourceRequester = sourceRequester,
                        onChipFocus = {},
                        onZone = {},
                    )
                    HomeContent(
                        wall = ContentState.Success(section("rank_film", "影视", 12).items),
                        onOpen = {},
                        gridState = rememberLazyGridState(),
                        firstCardRequester = firstCardRequester,
                        firstRowUpRequester = firstRowUpRequester,
                        actionFocusRequester = remember { FocusRequester() },
                        onZone = {},
                        pagedState = PagedState.End,
                        onRetryLoadMore = {},
                        onLoadMore = {},
                        onRetry = {},
                        failedSources = emptyList(),
                        compact = false,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        shot("home-hot")
    }
}

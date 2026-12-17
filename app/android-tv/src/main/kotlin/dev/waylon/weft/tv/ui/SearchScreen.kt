package dev.waylon.weft.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.ui.tokens.WeftColors
import dev.waylon.weft.ui.tokens.WeftDimen
import dev.waylon.weft.ui.tokens.WeftType
import dev.waylon.weft.ui.tv.EmptyPane
import dev.waylon.weft.ui.tv.ErrorPane
import dev.waylon.weft.ui.tv.LoadingPane
import dev.waylon.weft.ui.tv.PosterCard

@Composable
fun SearchScreen(
    vm: SearchViewModel,
    onOpen: (MediaItem) -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val keyboard = LocalSoftwareKeyboardController.current
    var focused by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(WeftColors.Void)
            .padding(horizontal = WeftDimen.ScreenPadding),
    ) {
        Spacer(Modifier.height(40.dp))
        Text("搜索", style = WeftType.Display.copy(fontSize = 42.sp), color = WeftColors.TextPrimary)
        Spacer(Modifier.height(6.dp))
        Text(
            "在所有已启用的内容源里同时搜索",
            style = WeftType.Body,
            color = WeftColors.TextSecondary,
        )
        Spacer(Modifier.height(26.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .border(
                    width = if (focused) 2.dp else 1.dp,
                    color = if (focused) WeftColors.Accent else WeftColors.Outline,
                    shape = RoundedCornerShape(12.dp),
                )
                .background(WeftColors.Surface, RoundedCornerShape(12.dp))
                .padding(horizontal = 18.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    tint = WeftColors.TextSecondary,
                )
                Spacer(Modifier.height(0.dp))
                Box(Modifier.padding(start = 12.dp).weight(1f)) {
                    if (state.query.isEmpty()) {
                        Text(
                            "输入片名，例如 big buck",
                            style = WeftType.Body,
                            color = WeftColors.TextDisabled,
                        )
                    }
                    BasicTextField(
                        value = state.query,
                        onValueChange = vm::onQueryChange,
                        singleLine = true,
                        textStyle = TextStyle(
                            color = WeftColors.TextPrimary,
                            fontSize = 20.sp,
                        ),
                        cursorBrush = SolidColor(WeftColors.Accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = {
                            keyboard?.hide()
                            vm.submitQuery()
                        }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { focused = it.isFocused },
                    )
                }
            }
        }

        Spacer(Modifier.height(30.dp))

        when {
            state.loading -> LoadingPane(label = "正在搜索…")

            state.error != null -> ErrorPane(message = state.error!!, onRetry = vm::submitQuery)

            state.results.isNotEmpty() -> LazyVerticalGrid(
                columns = GridCells.Adaptive(WeftDimen.PosterWidth + 12.dp),
                contentPadding = PaddingValues(vertical = 10.dp, horizontal = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(WeftDimen.CardGap),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                items(state.results, key = { it.id.toString() }) { item ->
                    PosterCard(item = item, onClick = { onOpen(item) })
                }
            }

            state.searched -> EmptyPane(
                title = "没有结果",
                hint = "换个关键词，或者去「源管理」多启用一个源——跨源搜索会一次问全部分源。",
            )

            else -> EmptyPane(
                title = "输入关键词开始搜索",
                hint = "支持按片名、频道名搜索；结果是各源结果的合并，去重后按源排序。",
            )
        }
    }
}

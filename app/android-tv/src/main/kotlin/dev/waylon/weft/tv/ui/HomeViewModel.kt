package dev.waylon.weft.tv.ui

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.waylon.weft.core.model.FeedSection
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.provider.ProviderHub
import dev.waylon.weft.core.store.WeftStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class HomeViewModel(
    private val hub: ProviderHub,
    private val store: WeftStore,
) : ViewModel() {

    data class UiState(
        val loading: Boolean = true,
        val sections: List<FeedSection> = emptyList(),
        val continueWatching: List<MediaItem> = emptyList(),
        val activeSources: Int = 0,
        val error: String? = null,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    fun refresh() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            store.load()
            Log.d("WeftHome", "enabled=" + hub.active().map { it.id })
            var best: List<FeedSection> = emptyList()
            // 渐进式：先出能出的分区，再在后台补抓（provider 内有分区级缓存，只补缺失的）。
            // 模拟器/弱网下单个分区可能要十几秒，等全部拿齐再渲染会让首页空等到超时。
            for (pass in 0 until 3) {
                val sections = runCatching { hub.home() }.getOrElse {
                    Log.d("WeftHome", "home pass$pass failed: " + it)
                    emptyList()
                }
                Log.d("WeftHome", "pass$pass sections=" + sections.map { it.key + "(" + it.items.size + ")" })
                val grew = sections.size > best.size
                if (grew) {
                    best = sections
                    val history = store.history.value.take(12).map { it.toMediaItem() }
                    _state.update {
                        it.copy(
                            loading = false,
                            sections = best,
                            continueWatching = history,
                            activeSources = hub.active().size,
                            error = null,
                        )
                    }
                }
                if (pass > 0 && !grew) break
                if (!grew) delay(900)
            }
            val history = store.history.value.take(12).map { it.toMediaItem() }
            _state.update {
                it.copy(
                    loading = false,
                    sections = best,
                    continueWatching = history,
                    activeSources = hub.active().size,
                    error = when {
                        best.isNotEmpty() || history.isNotEmpty() -> null
                        hub.active().isEmpty() -> "还没有启用任何内容源（或播单为空）。去「源管理」打开一个，或在「演示源」里先看片。"
                        else -> "内容源暂时没有响应，检查网络后重试。"
                    },
                )
            }
        }
    }
}

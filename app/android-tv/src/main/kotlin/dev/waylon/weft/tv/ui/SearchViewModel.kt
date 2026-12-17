package dev.waylon.weft.tv.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.provider.ProviderHub
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class SearchViewModel(private val hub: ProviderHub) : ViewModel() {

    data class UiState(
        val query: String = "",
        val loading: Boolean = false,
        val results: List<MediaItem> = emptyList(),
        val searched: Boolean = false,
        val error: String? = null,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var job: Job? = null

    fun onQueryChange(query: String) {
        _state.update { it.copy(query = query) }
        job?.cancel()
        if (query.isBlank()) {
            _state.update { it.copy(loading = false, results = emptyList(), searched = false, error = null) }
            return
        }
        job = viewModelScope.launch {
            // 遥控器输入很慢，输入法每敲一个字就搜一次没必要，450ms 足够合并
            delay(450)
            submit(query)
        }
    }

    fun submitQuery() {
        job?.cancel()
        val query = _state.value.query
        if (query.isBlank()) return
        job = viewModelScope.launch { submit(query) }
    }

    private suspend fun submit(query: String) {
        _state.update { it.copy(loading = true, searched = true, error = null) }
        runCatching { hub.search(query) }
            .onSuccess { results ->
                _state.update { it.copy(loading = false, results = results, error = null) }
            }
            .onFailure { error ->
                // 搜索失败不能变成「没有结果」，否则用户会以为真的没有这部片
                _state.update { it.copy(loading = false, results = emptyList(), error = error.toUserMessage()) }
            }
    }
}

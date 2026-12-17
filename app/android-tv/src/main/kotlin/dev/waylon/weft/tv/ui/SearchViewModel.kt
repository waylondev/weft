package dev.waylon.weft.tv.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.waylon.weft.core.model.MediaItem
import dev.waylon.weft.core.provider.ProviderHub
import dev.waylon.weft.core.store.WeftStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 搜索页状态机。
 *
 * 电视端的核心矛盾是「输入贵」：遥控器逐字选字，敲三个字要按十几次方向键。
 * 所以这里把两个免费的入口摆在输入框下面——最近搜过的词、各源的热搜词——
 * 命中其一就直接出结果，用户一个字都不用打。
 */
class SearchViewModel(
    private val hub: ProviderHub,
    private val store: WeftStore,
) : ViewModel() {

    data class UiState(
        val query: String = "",
        val loading: Boolean = false,
        val results: List<MediaItem> = emptyList(),
        val searched: Boolean = false,
        val error: String? = null,
        /** 各源热搜词，按源顺序合并去重；空表示当前没有可用源提供热搜。 */
        val hot: List<String> = emptyList(),
        val hotLoading: Boolean = false,
        val recent: List<String> = emptyList(),
    ) {
        /** 结果来自几个源——用来告诉用户「跨源」不是文案，是真的合并过。 */
        val sourceCount: Int get() = results.map { it.id.providerId }.distinct().size
    }

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var job: Job? = null

    init {
        refreshSuggestions()
    }

    /** 进页面先拉最近搜索（本地、瞬时）与热搜（网络、可失败），两者互不阻塞。 */
    fun refreshSuggestions() {
        viewModelScope.launch {
            store.load()
            val recent = store.settings.value.recentSearches
            _state.update { it.copy(recent = recent) }
        }
        viewModelScope.launch {
            _state.update { it.copy(hotLoading = true) }
            val hot = runCatching { hub.hotKeywords(limit = 12) }.getOrElse { emptyList() }
            _state.update { it.copy(hot = hot, hotLoading = false) }
        }
    }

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
        val query = _state.value.query
        if (query.isBlank()) return
        job?.cancel()
        job = viewModelScope.launch { submit(query) }
    }

    /** 点热搜/最近搜索：把词填进输入框并立即搜，不再等防抖。 */
    fun useKeyword(keyword: String) {
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) return
        _state.update { it.copy(query = trimmed) }
        job?.cancel()
        job = viewModelScope.launch { submit(trimmed) }
    }

    fun clearQuery() {
        job?.cancel()
        _state.update {
            it.copy(query = "", loading = false, results = emptyList(), searched = false, error = null)
        }
    }

    fun clearRecent() {
        viewModelScope.launch {
            store.clearRecentSearches()
            _state.update { it.copy(recent = emptyList()) }
        }
    }

    fun removeRecent(keyword: String) {
        viewModelScope.launch {
            store.removeRecentSearch(keyword)
            _state.update { it.copy(recent = it.recent.filterNot { k -> k == keyword }) }
        }
    }

    private suspend fun submit(query: String) {
        _state.update { it.copy(loading = true, searched = true, error = null) }
        runCatching { hub.search(query) }
            .onSuccess { results ->
                _state.update { it.copy(loading = false, results = results, error = null) }
                // 只有真搜出东西才记进最近搜索：打错字留下的垃圾词不该反复出现
                if (results.isNotEmpty()) {
                    store.pushRecentSearch(query)
                    _state.update { it.copy(recent = store.settings.value.recentSearches) }
                }
            }
            .onFailure { error ->
                // 搜索失败不能变成「没有结果」，否则用户会以为真的没有这部片
                _state.update { it.copy(loading = false, results = emptyList(), error = error.toUserMessage()) }
            }
    }
}

package dev.waylon.weft.tv.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.waylon.weft.core.provider.ProviderDescriptor
import dev.waylon.weft.core.provider.ProviderHub
import dev.waylon.weft.core.store.PlaylistConfig
import dev.waylon.weft.core.store.WeftStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class SourcesViewModel(
    private val hub: ProviderHub,
    private val store: WeftStore,
) : ViewModel() {

    data class UiState(
        val providers: List<ProviderDescriptor> = emptyList(),
        val enabled: Map<String, Boolean> = emptyMap(),
        val playlists: List<PlaylistConfig> = emptyList(),
        val input: String = "",
        val message: String? = null,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            store.load()
            _state.update {
                it.copy(
                    providers = hub.descriptors(),
                    enabled = effectiveEnabled(),
                    playlists = store.settings.value.playlists,
                )
            }
        }
    }

    private fun effectiveEnabled(): Map<String, Boolean> {
        val settings = store.settings.value
        return hub.descriptors().associate { descriptor ->
            descriptor.id to settings.isProviderEnabled(descriptor.id)
        }
    }

    fun toggleProvider(id: String, enabled: Boolean) {
        viewModelScope.launch {
            store.setProviderEnabled(id, enabled)
            _state.update { it.copy(enabled = effectiveEnabled()) }
        }
    }

    fun onInputChange(value: String) {
        _state.update { it.copy(input = value) }
    }

    /** 推荐播单：公开、可直接访问的 IPTV 列表，一键加入，省去在电视上敲 URL。 */
    fun addSuggested(url: String) {
        viewModelScope.launch {
            val config = store.addPlaylist(name = "", url = url)
            store.setProviderEnabled("playlist", true)
            _state.update {
                it.copy(
                    playlists = store.settings.value.playlists,
                    enabled = effectiveEnabled(),
                    message = "已添加「${config.name}」，去首页看看",
                )
            }
        }
    }

    fun addPlaylist() {
        val url = _state.value.input.trim()
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            _state.update { it.copy(message = "请填完整的 M3U 地址（http/https 开头）") }
            return
        }
        viewModelScope.launch {
            val config = store.addPlaylist(name = "", url = url)
            store.setProviderEnabled("playlist", true)
            _state.update {
                it.copy(
                    playlists = store.settings.value.playlists,
                    enabled = effectiveEnabled(),
                    input = "",
                    message = "已添加「${config.name}」，去首页看看",
                )
            }
        }
    }

    fun removePlaylist(id: String) {
        viewModelScope.launch {
            store.removePlaylist(id)
            _state.update { it.copy(playlists = store.settings.value.playlists) }
        }
    }

    fun clearMessage() {
        _state.update { it.copy(message = null) }
    }
}

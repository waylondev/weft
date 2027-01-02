package dev.waylon.weft.tv.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.waylon.weft.core.provider.ProviderDescriptor
import dev.waylon.weft.core.provider.ProviderHub
import dev.waylon.weft.core.store.PlaylistConfig
import dev.waylon.weft.core.store.SubscriptionConfig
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
        val subscriptions: List<SubscriptionConfig> = emptyList(),
        val subscriptionInput: String = "",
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
                    subscriptions = store.settings.value.subscriptions,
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

    fun onSubscriptionInputChange(value: String) {
        _state.update { it.copy(subscriptionInput = value) }
    }

    /**
     * 添加订阅源。
     *
     * 添加时只按地址后缀预判：`.json` 结尾按 TVBox / LibreTV 订阅配置处理，其余先当作 CMS 采集接口。
     * 刻意不在添加时发请求探测——探测一个连不上的地址要等十秒，用户会以为按钮坏了。
     * 若后缀预判与实际响应不符（典型：无 `.json` 的短链 / 网盘地址其实是 TVBox 配置），
     * 首次列表 / 搜索会复用当次响应做结构嗅探，自动升级为多站聚合并把类型校正落盘，无需手动改。
     */
    fun addSubscription() {
        val url = _state.value.subscriptionInput.trim()
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            _state.update { it.copy(message = "请填完整的订阅地址（http/https 开头）") }
            return
        }
        val kind = if (url.substringBefore('?').endsWith(".json", ignoreCase = true)) "TVBOX" else "CMS"
        viewModelScope.launch {
            val config = store.addSubscription(url = url, kind = kind)
            store.setProviderEnabled("subscription", true)
            _state.update {
                it.copy(
                    subscriptions = store.settings.value.subscriptions,
                    enabled = effectiveEnabled(),
                    subscriptionInput = "",
                    message = "已添加「${config.name}」，去首页看看",
                )
            }
        }
    }

    fun removeSubscription(id: String) {
        viewModelScope.launch {
            store.removeSubscription(id)
            _state.update { it.copy(subscriptions = store.settings.value.subscriptions) }
        }
    }

    fun clearMessage() {
        _state.update { it.copy(message = null) }
    }
}

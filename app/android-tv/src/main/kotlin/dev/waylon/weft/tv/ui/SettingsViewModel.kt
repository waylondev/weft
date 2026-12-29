package dev.waylon.weft.tv.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.waylon.weft.core.model.Quality
import dev.waylon.weft.core.provider.ProviderHub
import dev.waylon.weft.core.store.AppSettings
import dev.waylon.weft.core.store.QualityOptions
import dev.waylon.weft.core.store.WeftStore
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** 设置页「账号」区的一行：哪个源支持登录、当前是否已登录。 */
data class AccountSource(
    val id: String,
    val name: String,
    val loggedIn: Boolean,
)

class SettingsViewModel(
    private val store: WeftStore,
    private val hub: ProviderHub,
) : ViewModel() {

    val settings: StateFlow<AppSettings> = store.settings.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        AppSettings(),
    )

    /**
     * 能力驱动：只有实现了 AccountProvider 的源才出现登录行（当前仅哔哩哔哩）。
     * 登录态读本机凭证表，扫码 / 退出后返回设置页自动刷新；没有任何源支持登录时为空，UI 不给假入口。
     */
    val accountSources: StateFlow<List<AccountSource>> = store.settings
        .map { current ->
            hub.accounts().map { (id, _) ->
                AccountSource(
                    id = id,
                    name = hub.provider(id)?.displayName ?: id,
                    loggedIn = current.providerSessions.containsKey(id),
                )
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        viewModelScope.launch { store.load() }
    }

    fun cycleQuality() {
        val current = store.settings.value.maxQuality
        val next = QualityOptions[(QualityOptions.indexOf(current) + 1) % QualityOptions.size]
        viewModelScope.launch { store.updateSettings { it.copy(maxQuality = next) } }
    }

    fun setQuality(quality: Quality) {
        viewModelScope.launch { store.updateSettings { it.copy(maxQuality = quality) } }
    }

    fun toggleAutoplay() {
        viewModelScope.launch { store.updateSettings { it.copy(autoplayNext = !it.autoplayNext) } }
    }

    /** 弹幕总开关：关掉后进任何视频都不拉弹幕；播放页里仍可临时打开。 */
    fun toggleDanmaku() {
        viewModelScope.launch { store.updateSettings { it.copy(danmakuEnabled = !it.danmakuEnabled) } }
    }

    fun clearHistory() {
        viewModelScope.launch { store.clearHistory() }
    }
}

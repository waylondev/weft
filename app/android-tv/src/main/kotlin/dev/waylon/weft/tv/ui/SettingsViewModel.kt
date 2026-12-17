package dev.waylon.weft.tv.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.waylon.weft.core.model.Quality
import dev.waylon.weft.core.store.AppSettings
import dev.waylon.weft.core.store.QualityOptions
import dev.waylon.weft.core.store.WeftStore
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(private val store: WeftStore) : ViewModel() {

    val settings: StateFlow<AppSettings> = store.settings.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        AppSettings(),
    )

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

    fun clearHistory() {
        viewModelScope.launch { store.clearHistory() }
    }
}

package io.duox.filemanager.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import io.duox.filemanager.data.SettingsRepository
import io.duox.filemanager.domain.model.AppSettings
import io.duox.filemanager.domain.model.ListDensity
import io.duox.filemanager.domain.model.SortSpec
import io.duox.filemanager.domain.model.ThemeMode
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(
    private val repository: SettingsRepository,
) : ViewModel() {
    val settings: StateFlow<AppSettings> = repository.settings.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        AppSettings(),
    )

    fun setTheme(mode: ThemeMode) = update { it.copy(themeMode = mode) }
    fun setDynamicColor(enabled: Boolean) = update { it.copy(dynamicColor = enabled) }
    fun setShowHidden(enabled: Boolean) = update { it.copy(showHidden = enabled) }
    fun setDefaultSort(sort: SortSpec) = update { it.copy(defaultSort = sort) }
    fun setDensity(density: ListDensity) = update { it.copy(density = density) }
    fun setConfirmDelete(enabled: Boolean) = update { it.copy(confirmDelete = enabled) }

    private fun update(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch { repository.update(transform) }
    }

    companion object {
        fun factory(repository: SettingsRepository) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = SettingsViewModel(repository) as T
        }
    }
}

package com.zflgm.player.settings.screens.general

import androidx.lifecycle.viewModelScope
import coil3.ImageLoader
import com.zflgm.player.core.data.repository.PreferencesRepository
import com.zflgm.player.core.media.extensions.clearAllCache
import com.zflgm.player.core.media.network.datasource.VideoCache
import com.zflgm.player.core.ui.base.MviViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.koin.core.annotation.InjectedParam
import org.koin.core.annotation.KoinViewModel

@KoinViewModel
class GeneralPreferencesViewModel(
    private val preferencesRepository: PreferencesRepository,
    private val imageLoader: ImageLoader,
    private val videoCache: VideoCache,
    @InjectedParam internal var output: Output,
) : MviViewModel<GeneralPreferencesUiState, GeneralPreferencesUiEvent>() {

    data class Output(
        val navigateUp: () -> Unit,
    )

    private val stateInternal = MutableStateFlow(GeneralPreferencesUiState())
    override val state: StateFlow<GeneralPreferencesUiState> = stateInternal.asStateFlow()

    init {
        // Shown on the clear-cache row so the size is visible before anything is deleted.
        viewModelScope.launch {
            stateInternal.update {
                it.copy(
                    videoCacheBytes = videoCache.cachedBytes(),
                    videoCacheMaxBytes = videoCache.maxBytes(),
                )
            }
        }
    }

    override fun onAction(action: GeneralPreferencesUiEvent) {
        when (action) {
            is GeneralPreferencesUiEvent.NavigateUp -> output.navigateUp()

            is GeneralPreferencesUiEvent.ShowDialog -> showDialog(action.value)
            is GeneralPreferencesUiEvent.ClearThumbnailCache -> clearThumbnailCache()
            is GeneralPreferencesUiEvent.ClearVideoCache -> clearVideoCache()
            is GeneralPreferencesUiEvent.ResetSettings -> resetSettings()
        }
    }

    private fun showDialog(value: GeneralPreferencesDialog?) {
        stateInternal.update { it.copy(showDialog = value) }
    }

    private fun clearThumbnailCache() {
        viewModelScope.launch {
            imageLoader.clearAllCache()
        }
    }

    private fun clearVideoCache() {
        viewModelScope.launch {
            videoCache.clear()
            stateInternal.update { it.copy(videoCacheBytes = videoCache.cachedBytes()) }
        }
    }

    private fun resetSettings() {
        viewModelScope.launch {
            preferencesRepository.resetPreferences()
        }
    }
}

data class GeneralPreferencesUiState(
    val showDialog: GeneralPreferencesDialog? = null,
    val videoCacheBytes: Long = 0L,
    val videoCacheMaxBytes: Long = 0L,
)

sealed interface GeneralPreferencesDialog {
    data object ClearThumbnailCacheDialog : GeneralPreferencesDialog
    data object ClearVideoCacheDialog : GeneralPreferencesDialog
    data object ResetSettingsDialog : GeneralPreferencesDialog
}

sealed interface GeneralPreferencesUiEvent {
    data object NavigateUp : GeneralPreferencesUiEvent

    data class ShowDialog(val value: GeneralPreferencesDialog?) : GeneralPreferencesUiEvent
    data object ClearThumbnailCache : GeneralPreferencesUiEvent
    data object ClearVideoCache : GeneralPreferencesUiEvent
    data object ResetSettings : GeneralPreferencesUiEvent
}

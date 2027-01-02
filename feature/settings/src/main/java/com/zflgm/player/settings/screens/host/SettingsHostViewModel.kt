package com.zflgm.player.settings.screens.host

import android.content.Context
import android.os.Build
import androidx.compose.runtime.Stable
import androidx.lifecycle.viewModelScope
import coil3.ImageLoader
import com.zflgm.player.core.data.repository.PreferencesRepository
import com.zflgm.player.core.media.extensions.clearAllCache
import com.zflgm.player.core.media.network.datasource.VideoCache
import com.zflgm.player.core.model.ApplicationPreferences
import com.zflgm.player.core.model.NavButtonSize
import com.zflgm.player.core.model.PlayerPreferences
import com.zflgm.player.core.model.ThemeConfig
import com.zflgm.player.core.model.UiFontSize
import com.zflgm.player.core.ui.base.MviViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.koin.core.annotation.InjectedParam
import org.koin.core.annotation.KoinViewModel

@KoinViewModel
class SettingsHostViewModel(
    private val preferencesRepository: PreferencesRepository,
    private val imageLoader: ImageLoader,
    private val videoCache: VideoCache,
    context: Context,
    @InjectedParam internal var output: Output,
) : MviViewModel<SettingsHostUiState, SettingsHostEvent>() {

    data class Output(
        val navigateUp: () -> Unit = {},
        val openLibraries: () -> Unit = {},
    )

    private val stateInternal = MutableStateFlow(
        SettingsHostUiState(
            applicationPreferences = preferencesRepository.applicationPreferences.value,
            playerPreferences = preferencesRepository.playerPreferences.value,
            appVersion = context.appVersion(),
        ),
    )
    override val state: StateFlow<SettingsHostUiState> = stateInternal.asStateFlow()

    init {
        viewModelScope.launch {
            preferencesRepository.applicationPreferences.collect { preferences ->
                stateInternal.update { it.copy(applicationPreferences = preferences) }
            }
        }
        viewModelScope.launch {
            preferencesRepository.playerPreferences.collect { preferences ->
                stateInternal.update { it.copy(playerPreferences = preferences) }
            }
        }
        refreshVideoCacheUsage()
    }

    private fun refreshVideoCacheUsage() {
        viewModelScope.launch {
            val bytes = videoCache.cachedBytes()
            val maxBytes = videoCache.maxBytes()
            stateInternal.update {
                it.copy(videoCacheBytes = bytes, videoCacheMaxBytes = maxBytes)
            }
        }
    }

    override fun onAction(action: SettingsHostEvent) {
        when (action) {
            is SettingsHostEvent.SelectCategory -> selectCategory(action.category)
            is SettingsHostEvent.NavigateUp -> output.navigateUp()
            is SettingsHostEvent.UpdateThemeConfig -> updateThemeConfig(action.themeConfig)
            is SettingsHostEvent.ToggleHighContrastDarkTheme -> toggleHighContrastDarkTheme()
            is SettingsHostEvent.UpdateNavButtonSize -> updateNavButtonSize(action.navButtonSize)
            is SettingsHostEvent.UpdateUiFontSize -> updateUiFontSize(action.uiFontSize)
            is SettingsHostEvent.UpdatePlayerPreferences -> updatePlayerPreferences(action.transform)
            is SettingsHostEvent.UpdateApplicationPreferences -> updateApplicationPreferencesWithSideEffects(action.transform)
            is SettingsHostEvent.ShowConfirmDialog -> showConfirmDialog(action.dialog)
            is SettingsHostEvent.ConfirmResetSettings -> resetSettings()
            is SettingsHostEvent.ConfirmClearThumbnailCache -> clearThumbnailCache()
            is SettingsHostEvent.ConfirmClearVideoCache -> clearVideoCache()
            is SettingsHostEvent.RefreshVideoCacheUsage -> refreshVideoCacheUsage()
            is SettingsHostEvent.OpenLibraries -> output.openLibraries()
        }
    }

    private fun selectCategory(category: SettingsCategory) {
        stateInternal.update { it.copy(selectedCategory = category) }
    }

    private fun updateThemeConfig(themeConfig: ThemeConfig) {
        updateApplicationPreferences { it.copy(themeConfig = themeConfig) }
    }

    private fun toggleHighContrastDarkTheme() {
        updateApplicationPreferences { it.copy(useHighContrastDarkTheme = !it.useHighContrastDarkTheme) }
    }

    private fun updateNavButtonSize(navButtonSize: NavButtonSize) {
        updateApplicationPreferences { it.copy(navButtonSize = navButtonSize) }
    }

    private fun updateUiFontSize(uiFontSize: UiFontSize) {
        updateApplicationPreferences { it.copy(uiFontSize = uiFontSize) }
    }

    private fun updateApplicationPreferences(
        transform: (ApplicationPreferences) -> ApplicationPreferences,
    ) {
        viewModelScope.launch {
            preferencesRepository.updateApplicationPreferences { transform(it) }
        }
    }

    private fun updatePlayerPreferences(
        transform: (PlayerPreferences) -> PlayerPreferences,
    ) {
        viewModelScope.launch {
            preferencesRepository.updatePlayerPreferences { transform(it) }
        }
    }

    private fun updateApplicationPreferencesWithSideEffects(
        transform: (ApplicationPreferences) -> ApplicationPreferences,
    ) {
        viewModelScope.launch {
            var clearThumbnailCache = false
            preferencesRepository.updateApplicationPreferences { current ->
                val updated = transform(current)
                if (current.thumbnailGenerationStrategy != updated.thumbnailGenerationStrategy ||
                    current.thumbnailFramePosition != updated.thumbnailFramePosition
                ) {
                    clearThumbnailCache = true
                }
                updated
            }
            if (clearThumbnailCache) {
                imageLoader.clearAllCache()
            }
        }
    }

    private fun showConfirmDialog(dialog: SettingsHostDialog?) {
        stateInternal.update { it.copy(confirmDialog = dialog) }
    }

    private fun resetSettings() {
        stateInternal.update { it.copy(confirmDialog = null) }
        viewModelScope.launch {
            preferencesRepository.resetPreferences()
        }
    }

    private fun clearThumbnailCache() {
        stateInternal.update { it.copy(confirmDialog = null) }
        viewModelScope.launch {
            imageLoader.clearAllCache()
        }
    }

    private fun clearVideoCache() {
        stateInternal.update { it.copy(confirmDialog = null) }
        viewModelScope.launch {
            videoCache.clear()
            stateInternal.update {
                it.copy(
                    videoCacheBytes = videoCache.cachedBytes(),
                    videoCacheMaxBytes = videoCache.maxBytes(),
                )
            }
        }
    }
}

enum class SettingsCategory {
    APPEARANCE,
    PLAYBACK,
    GESTURES,
    AUDIO_SUBTITLES,
    MEDIA_CACHE,
    ABOUT,
}

sealed interface SettingsHostDialog {
    data object ResetSettings : SettingsHostDialog
    data object ClearThumbnailCache : SettingsHostDialog
    data object ClearVideoCache : SettingsHostDialog
}

@Stable
data class SettingsHostUiState(
    val selectedCategory: SettingsCategory = SettingsCategory.APPEARANCE,
    val applicationPreferences: ApplicationPreferences = ApplicationPreferences(),
    val playerPreferences: PlayerPreferences = PlayerPreferences(),
    val appVersion: String = "",
    val videoCacheBytes: Long = 0L,
    val videoCacheMaxBytes: Long = 0L,
    val confirmDialog: SettingsHostDialog? = null,
)

sealed interface SettingsHostEvent {
    data class SelectCategory(val category: SettingsCategory) : SettingsHostEvent
    data object NavigateUp : SettingsHostEvent
    data class UpdateThemeConfig(val themeConfig: ThemeConfig) : SettingsHostEvent
    data object ToggleHighContrastDarkTheme : SettingsHostEvent
    data class UpdateNavButtonSize(val navButtonSize: NavButtonSize) : SettingsHostEvent
    data class UpdateUiFontSize(val uiFontSize: UiFontSize) : SettingsHostEvent
    data class UpdatePlayerPreferences(
        val transform: (PlayerPreferences) -> PlayerPreferences,
    ) : SettingsHostEvent
    data class UpdateApplicationPreferences(
        val transform: (ApplicationPreferences) -> ApplicationPreferences,
    ) : SettingsHostEvent
    data class ShowConfirmDialog(val dialog: SettingsHostDialog?) : SettingsHostEvent
    data object ConfirmResetSettings : SettingsHostEvent
    data object ConfirmClearThumbnailCache : SettingsHostEvent
    data object ConfirmClearVideoCache : SettingsHostEvent
    data object RefreshVideoCacheUsage : SettingsHostEvent
    data object OpenLibraries : SettingsHostEvent
}

private fun Context.appVersion(): String {
    val packageInfo = packageManager.getPackageInfo(packageName, 0)

    @Suppress("DEPRECATION")
    val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        packageInfo.longVersionCode
    } else {
        packageInfo.versionCode
    }

    return "${packageInfo.versionName} ($versionCode)"
}

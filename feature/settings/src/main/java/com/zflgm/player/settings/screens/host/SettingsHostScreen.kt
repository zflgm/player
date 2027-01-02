package com.zflgm.player.settings.screens.host

import android.content.Context
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zflgm.player.core.common.extensions.appIcon
import com.zflgm.player.core.common.extensions.isPipFeatureSupported
import com.zflgm.player.core.model.ApplicationPreferences
import com.zflgm.player.core.model.ControlButtonsPosition
import com.zflgm.player.core.model.DoubleTapGesture
import com.zflgm.player.core.model.Font
import com.zflgm.player.core.model.LoopMode
import com.zflgm.player.core.model.NavButtonSize
import com.zflgm.player.core.model.PLAYBACK_SPEED_PRESETS
import com.zflgm.player.core.model.PlayerPreferences
import com.zflgm.player.core.model.ThemeConfig
import com.zflgm.player.core.model.ThumbnailGenerationStrategy
import com.zflgm.player.core.model.UiFontSize
import com.zflgm.player.core.ui.R
import com.zflgm.player.core.ui.components.tvFocusRing
import com.zflgm.player.core.ui.designsystem.NextIcons
import com.zflgm.player.core.ui.navigation.sidebarNavMetrics
import com.zflgm.player.core.ui.theme.PlayerTheme
import com.zflgm.player.settings.extensions.name
import com.zflgm.player.settings.ui.ControllerAutoHidePreset
import com.zflgm.player.settings.ui.LanguagePresets
import com.zflgm.player.settings.ui.LongPressSpeedPreset
import com.zflgm.player.settings.ui.NewVideoThresholdPreset
import com.zflgm.player.settings.ui.OrientationPreset
import com.zflgm.player.settings.ui.PreferencePresets
import com.zflgm.player.settings.ui.SensitivityPreset
import com.zflgm.player.settings.ui.SettingsActionRow
import com.zflgm.player.settings.ui.SettingsCard
import com.zflgm.player.settings.ui.SettingsConfirmDialog
import com.zflgm.player.settings.ui.SettingsDetailHeader
import com.zflgm.player.settings.ui.SettingsNoteRow
import com.zflgm.player.settings.ui.SettingsOption
import com.zflgm.player.settings.ui.SettingsOptionSheet
import com.zflgm.player.settings.ui.SettingsRowDivider
import com.zflgm.player.settings.ui.SettingsSectionTitle
import com.zflgm.player.settings.ui.SettingsSegmentedRow
import com.zflgm.player.settings.ui.SettingsSelectRow
import com.zflgm.player.settings.ui.SettingsSliderRow
import com.zflgm.player.settings.ui.SettingsSwitchRow
import com.zflgm.player.settings.ui.SubtitleTextSizePreset
import com.zflgm.player.settings.ui.ThumbnailFramePositionPreset
import java.util.Locale
import kotlin.math.roundToInt

private const val GITHUB_URL = "https://github.com/zflgm/player"

@Composable
fun SettingsHostScreen(
    viewModel: SettingsHostViewModel,
    canNavigateUp: () -> Boolean = { false },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        viewModel.onAction(SettingsHostEvent.RefreshVideoCacheUsage)
        onPauseOrDispose { }
    }
    SettingsHostScreenContent(
        state = state,
        onAction = viewModel::onAction,
        canNavigateUp = canNavigateUp(),
    )
}

@Composable
private fun SettingsHostScreenContent(
    state: SettingsHostUiState,
    onAction: (SettingsHostEvent) -> Unit,
    canNavigateUp: Boolean = false,
) {
    BoxWithConstraints(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding(),
    ) {
        var showCompactDetail by rememberSaveable { mutableStateOf(false) }
        if (maxWidth < 720.dp) {
            CompactSettingsLayout(
                state = state,
                onAction = onAction,
                canNavigateUp = canNavigateUp,
                showDetail = showCompactDetail,
                onShowDetailChange = { showCompactDetail = it },
            )
        } else {
            WideSettingsLayout(
                state = state,
                onAction = onAction,
                canNavigateUp = canNavigateUp,
                onCategorySelected = { showCompactDetail = true },
            )
        }
    }

    state.confirmDialog?.let { dialog ->
        when (dialog) {
            SettingsHostDialog.ResetSettings -> SettingsConfirmDialog(
                title = stringResource(R.string.reset_settings),
                message = stringResource(R.string.reset_settings_confirmation),
                confirmText = stringResource(R.string.reset),
                destructive = true,
                onConfirm = { onAction(SettingsHostEvent.ConfirmResetSettings) },
                onDismissRequest = { onAction(SettingsHostEvent.ShowConfirmDialog(null)) },
            )
            SettingsHostDialog.ClearThumbnailCache -> SettingsConfirmDialog(
                title = stringResource(R.string.delete_thumbnail_cache),
                message = stringResource(R.string.delete_thumbnail_cache_confirmation),
                confirmText = stringResource(R.string.delete),
                destructive = true,
                onConfirm = { onAction(SettingsHostEvent.ConfirmClearThumbnailCache) },
                onDismissRequest = { onAction(SettingsHostEvent.ShowConfirmDialog(null)) },
            )
            SettingsHostDialog.ClearVideoCache -> SettingsConfirmDialog(
                title = stringResource(R.string.delete_video_cache),
                message = stringResource(R.string.delete_video_cache_confirmation),
                confirmText = stringResource(R.string.delete),
                destructive = true,
                onConfirm = { onAction(SettingsHostEvent.ConfirmClearVideoCache) },
                onDismissRequest = { onAction(SettingsHostEvent.ShowConfirmDialog(null)) },
            )
        }
    }
}

@Composable
private fun WideSettingsLayout(
    state: SettingsHostUiState,
    onAction: (SettingsHostEvent) -> Unit,
    canNavigateUp: Boolean,
    onCategorySelected: () -> Unit = {},
) {
    Row(modifier = Modifier.fillMaxSize()) {
        SettingsSidebar(
            selectedCategory = state.selectedCategory,
            onSelectCategory = {
                onAction(SettingsHostEvent.SelectCategory(it))
                onCategorySelected()
            },
            canNavigateUp = canNavigateUp,
            onNavigateUp = { onAction(SettingsHostEvent.NavigateUp) },
            modifier = Modifier.width(286.dp).fillMaxHeight(),
        )
        Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
            val enterShift = with(LocalDensity.current) { 8.dp.roundToPx() }
            AnimatedContent(
                targetState = state.selectedCategory,
                transitionSpec = {
                    (fadeIn(animationSpec = tween(190)) + slideInVertically(
                        animationSpec = tween(190),
                        initialOffsetY = { enterShift },
                    )) togetherWith fadeOut(animationSpec = tween(130))
                },
                label = "settingsCategory",
                modifier = Modifier.fillMaxSize(),
            ) { category ->
                SettingsCategoryDetail(
                    category = category,
                    state = state,
                    onAction = onAction,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

@Composable
private fun CompactSettingsLayout(
    state: SettingsHostUiState,
    onAction: (SettingsHostEvent) -> Unit,
    canNavigateUp: Boolean,
    showDetail: Boolean,
    onShowDetailChange: (Boolean) -> Unit,
) {
    BackHandler(enabled = showDetail) { onShowDetailChange(false) }
    if (!showDetail) {
        SettingsSidebar(
            selectedCategory = state.selectedCategory,
            onSelectCategory = {
                onAction(SettingsHostEvent.SelectCategory(it))
                onShowDetailChange(true)
            },
            canNavigateUp = canNavigateUp,
            onNavigateUp = { onAction(SettingsHostEvent.NavigateUp) },
            modifier = Modifier.fillMaxSize(),
        )
    } else {
        Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 12.dp, top = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { onShowDetailChange(false) }) {
                    Icon(
                        imageVector = NextIcons.ArrowBack,
                        contentDescription = stringResource(R.string.navigate_up),
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            SettingsCategoryDetail(
                category = state.selectedCategory,
                state = state,
                onAction = onAction,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                compact = true,
            )
        }
    }
}

@Composable
private fun SettingsSidebar(
    selectedCategory: SettingsCategory,
    onSelectCategory: (SettingsCategory) -> Unit,
    canNavigateUp: Boolean,
    onNavigateUp: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 30.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (canNavigateUp) {
                    IconButton(
                        onClick = onNavigateUp,
                        modifier = Modifier.size(44.dp),
                    ) {
                        Icon(
                            imageVector = NextIcons.ArrowBack,
                            contentDescription = stringResource(R.string.navigate_up),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.settings),
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Text(
                text = stringResource(R.string.settings_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
            Spacer(modifier = Modifier.height(24.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SettingsCategory.entries.forEach { category ->
                    SettingsCategoryRow(
                        category = category,
                        selected = category == selectedCategory,
                        onClick = { onSelectCategory(category) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsCategoryRow(
    category: SettingsCategory,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    val containerColor = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.15f) else Color.Transparent
    val iconContainerColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh
    val iconColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 58.dp)
            .clip(shape)
            .background(containerColor)
            .selectable(
                selected = selected,
                onClick = onClick,
                role = Role.Tab,
            )
            .tvFocusRing(shape = shape)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(iconContainerColor),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = category.icon(),
                contentDescription = null,
                tint = iconColor,
                modifier = Modifier.size(19.dp),
            )
        }
        Text(
            text = category.title(),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
    }
}

@Composable
private fun SettingsCategoryDetail(
    category: SettingsCategory,
    state: SettingsHostUiState,
    onAction: (SettingsHostEvent) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()),
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .widthIn(max = 960.dp)
                .fillMaxWidth()
                .padding(
                    horizontal = if (compact) 20.dp else 36.dp,
                    vertical = if (compact) 12.dp else 28.dp,
                ),
        ) {
            SettingsDetailHeader(
                title = category.title(),
                subtitle = category.subtitle(),
            )
            when (category) {
                SettingsCategory.APPEARANCE -> AppearanceCategory(
                    preferences = state.applicationPreferences,
                    onAction = onAction,
                )
                SettingsCategory.PLAYBACK -> PlaybackCategory(
                    preferences = state.playerPreferences,
                    onAction = onAction,
                )
                SettingsCategory.GESTURES -> GesturesCategory(
                    preferences = state.playerPreferences,
                    onAction = onAction,
                )
                SettingsCategory.AUDIO_SUBTITLES -> AudioSubtitlesCategory(
                    preferences = state.playerPreferences,
                    onAction = onAction,
                )
                SettingsCategory.MEDIA_CACHE -> MediaCacheCategory(
                    state = state,
                    onAction = onAction,
                )
                SettingsCategory.ABOUT -> AboutCategory(
                    state = state,
                    onAction = onAction,
                )
            }
        }
    }
}

@Composable
private fun AppearanceCategory(
    preferences: ApplicationPreferences,
    onAction: (SettingsHostEvent) -> Unit,
) {
    val themeOptions = listOf(
        SettingsOption(
            value = ThemeConfig.SYSTEM,
            label = stringResource(R.string.settings_host_theme_system),
        ),
        SettingsOption(
            value = ThemeConfig.ON,
            label = stringResource(R.string.settings_host_theme_on),
        ),
        SettingsOption(
            value = ThemeConfig.OFF,
            label = stringResource(R.string.settings_host_theme_off),
        ),
    )
    val navOptions = NavButtonSize.entries.map { size ->
        SettingsOption(
            value = size,
            label = size.name(),
            supporting = "${size.sidebarNavMetrics().itemHeight.value.toInt()} dp",
        )
    }
    val fontOptions = UiFontSize.entries.map { size ->
        SettingsOption(
            value = size,
            label = size.name(),
            supporting = "${(size.scale * 100).roundToInt()}%",
        )
    }
    val navMetrics = preferences.navButtonSize.sidebarNavMetrics()

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SettingsSectionTitle(text = stringResource(R.string.settings_host_group_theme))
        SettingsCard {
            SettingsSegmentedRow(
                title = stringResource(R.string.dark_theme),
                description = stringResource(R.string.settings_host_theme_desc),
                options = themeOptions,
                selected = preferences.themeConfig,
                onSelect = { onAction(SettingsHostEvent.UpdateThemeConfig(it)) },
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                title = stringResource(R.string.settings_host_pure_black_title),
                description = stringResource(R.string.settings_host_pure_black_desc),
                checked = preferences.useHighContrastDarkTheme,
                onCheckedChange = { onAction(SettingsHostEvent.ToggleHighContrastDarkTheme) },
            )
        }

        SettingsSectionTitle(text = stringResource(R.string.settings_host_group_display))
        SettingsCard {
            SettingsSegmentedRow(
                title = stringResource(R.string.nav_button_size_title),
                description = stringResource(R.string.nav_button_size_desc),
                options = navOptions,
                selected = preferences.navButtonSize,
                onSelect = { onAction(SettingsHostEvent.UpdateNavButtonSize(it)) },
            )
            SettingsNoteRow(
                text = stringResource(
                    R.string.nav_button_size_spec,
                    navMetrics.itemHeight.value.toInt(),
                    navMetrics.iconSize.value.toInt(),
                    navMetrics.labelSize.value.toInt(),
                    navMetrics.cornerRadius.value.toInt(),
                    navMetrics.railWidth.value.toInt(),
                ),
            )
            SettingsRowDivider()
            SettingsSegmentedRow(
                title = stringResource(R.string.font_size_title),
                description = stringResource(R.string.font_size_desc),
                options = fontOptions,
                selected = preferences.uiFontSize,
                onSelect = { onAction(SettingsHostEvent.UpdateUiFontSize(it)) },
            )
            SettingsNoteRow(
                text = stringResource(
                    R.string.font_size_spec,
                    String.format(Locale.US, "%.1f", 14f * preferences.uiFontSize.scale),
                    preferences.uiFontSize.scale.toString(),
                ),
            )
        }
    }
}

@Composable
private fun PlaybackCategory(
    preferences: PlayerPreferences,
    onAction: (SettingsHostEvent) -> Unit,
) {
    val context = LocalContext.current
    var showSpeedSheet by remember { mutableStateOf(false) }
    val speedOptions = (PLAYBACK_SPEED_PRESETS + preferences.defaultPlaybackSpeed)
        .distinct()
        .sorted()
        .map { speed -> SettingsOption(value = speed, label = "${speed}×") }
    val loopModeOptions = listOf(
        SettingsOption(
            value = LoopMode.OFF,
            label = stringResource(R.string.settings_host_loop_off),
        ),
        SettingsOption(
            value = LoopMode.ONE,
            label = stringResource(R.string.settings_host_loop_one),
        ),
        SettingsOption(
            value = LoopMode.ALL,
            label = stringResource(R.string.settings_host_loop_all),
        ),
    )
    val hideOptions = ControllerAutoHidePreset.entries.map { preset ->
        SettingsOption(
            value = preset,
            label = if (preset == ControllerAutoHidePreset.NEVER) {
                stringResource(R.string.settings_host_never_hide)
            } else {
                stringResource(R.string.settings_host_seconds_short, preset.seconds)
            },
        )
    }
    val positionOptions = listOf(
        SettingsOption(
            value = ControlButtonsPosition.LEFT,
            label = stringResource(R.string.control_buttons_alignment_left),
        ),
        SettingsOption(
            value = ControlButtonsPosition.RIGHT,
            label = stringResource(R.string.control_buttons_alignment_right),
        ),
    )
    val orientationOptions = listOf(
        SettingsOption(
            value = OrientationPreset.AUTOMATIC,
            label = stringResource(R.string.settings_host_orientation_auto),
        ),
        SettingsOption(
            value = OrientationPreset.LANDSCAPE,
            label = stringResource(R.string.settings_host_orientation_landscape),
        ),
        SettingsOption(
            value = OrientationPreset.PORTRAIT,
            label = stringResource(R.string.settings_host_orientation_portrait),
        ),
        SettingsOption(
            value = OrientationPreset.VIDEO,
            label = stringResource(R.string.settings_host_orientation_video),
        ),
    )

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SettingsSectionTitle(text = stringResource(R.string.settings_host_group_playback))
        SettingsCard {
            SettingsSwitchRow(
                title = stringResource(R.string.resume),
                description = stringResource(R.string.resume_description),
                checked = PreferencePresets.resumeEnabled(preferences.resume),
                onCheckedChange = { enabled ->
                    onAction(
                        SettingsHostEvent.UpdatePlayerPreferences {
                            it.copy(resume = PreferencePresets.resumeFromEnabled(enabled))
                        },
                    )
                },
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                title = stringResource(R.string.autoplay_settings),
                description = stringResource(R.string.autoplay_settings_description),
                checked = preferences.autoplay,
                onCheckedChange = { checked ->
                    onAction(SettingsHostEvent.UpdatePlayerPreferences { it.copy(autoplay = checked) })
                },
            )
            SettingsRowDivider()
            SettingsSelectRow(
                title = stringResource(R.string.default_playback_speed),
                description = stringResource(R.string.settings_host_default_speed_desc),
                valueText = "${preferences.defaultPlaybackSpeed}×",
                onClick = { showSpeedSheet = true },
            )
            SettingsRowDivider()
            SettingsSegmentedRow(
                title = stringResource(R.string.settings_host_loop_mode_title),
                description = stringResource(R.string.settings_host_loop_mode_desc),
                options = loopModeOptions,
                selected = preferences.loopMode,
                onSelect = { mode ->
                    onAction(SettingsHostEvent.UpdatePlayerPreferences { it.copy(loopMode = mode) })
                },
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                title = stringResource(R.string.fast_seek),
                description = stringResource(R.string.fast_seek_description),
                checked = preferences.fastSeek,
                onCheckedChange = { checked ->
                    onAction(SettingsHostEvent.UpdatePlayerPreferences { it.copy(fastSeek = checked) })
                },
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                title = stringResource(R.string.remember_selections),
                description = stringResource(R.string.remember_selections_description),
                checked = preferences.rememberSelections,
                onCheckedChange = { checked ->
                    onAction(SettingsHostEvent.UpdatePlayerPreferences { it.copy(rememberSelections = checked) })
                },
            )
            if (context.isPipFeatureSupported) {
                SettingsRowDivider()
                SettingsSwitchRow(
                    title = stringResource(R.string.pip_settings),
                    description = stringResource(R.string.pip_settings_description),
                    checked = preferences.autoPip,
                    onCheckedChange = { checked ->
                        onAction(SettingsHostEvent.UpdatePlayerPreferences { it.copy(autoPip = checked) })
                    },
                )
            }
            SettingsRowDivider()
            SettingsSwitchRow(
                title = stringResource(R.string.background_play),
                description = stringResource(R.string.background_play_description),
                checked = preferences.autoBackgroundPlay,
                onCheckedChange = { checked ->
                    onAction(SettingsHostEvent.UpdatePlayerPreferences { it.copy(autoBackgroundPlay = checked) })
                },
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                title = stringResource(R.string.remember_brightness_level),
                description = stringResource(R.string.remember_brightness_level_description),
                checked = preferences.rememberPlayerBrightness,
                onCheckedChange = { checked ->
                    onAction(
                        SettingsHostEvent.UpdatePlayerPreferences {
                            it.copy(rememberPlayerBrightness = checked)
                        },
                    )
                },
            )
        }

        SettingsSectionTitle(text = stringResource(R.string.settings_host_group_player_interface))
        SettingsCard {
            SettingsSwitchRow(
                title = stringResource(R.string.settings_host_show_remaining_title),
                description = stringResource(R.string.settings_host_show_remaining_desc),
                checked = preferences.showRemainingTime,
                onCheckedChange = { checked ->
                    onAction(SettingsHostEvent.UpdatePlayerPreferences { it.copy(showRemainingTime = checked) })
                },
            )
            SettingsRowDivider()
            SettingsSegmentedRow(
                title = stringResource(R.string.settings_host_controller_timeout_title),
                description = stringResource(R.string.settings_host_controller_timeout_desc),
                options = hideOptions,
                selected = PreferencePresets.controllerAutoHidePreset(preferences.controllerAutoHideTimeout),
                onSelect = { preset ->
                    onAction(
                        SettingsHostEvent.UpdatePlayerPreferences {
                            it.copy(controllerAutoHideTimeout = preset.seconds)
                        },
                    )
                },
            )
            SettingsRowDivider()
            SettingsSegmentedRow(
                title = stringResource(R.string.settings_host_control_buttons_title),
                options = positionOptions,
                selected = preferences.controlButtonsPosition,
                onSelect = { position ->
                    onAction(SettingsHostEvent.UpdatePlayerPreferences { it.copy(controlButtonsPosition = position) })
                },
            )
            SettingsRowDivider()
            SettingsSegmentedRow(
                title = stringResource(R.string.player_screen_orientation),
                description = stringResource(R.string.settings_host_orientation_desc),
                options = orientationOptions,
                selected = PreferencePresets.orientationPreset(preferences.playerScreenOrientation),
                onSelect = { preset ->
                    onAction(
                        SettingsHostEvent.UpdatePlayerPreferences {
                            it.copy(playerScreenOrientation = preset.orientation)
                        },
                    )
                },
            )
        }
    }

    if (showSpeedSheet) {
        SettingsOptionSheet(
            title = stringResource(R.string.default_playback_speed),
            options = speedOptions,
            selected = preferences.defaultPlaybackSpeed,
            onSelect = { speed ->
                onAction(SettingsHostEvent.UpdatePlayerPreferences { it.copy(defaultPlaybackSpeed = speed) })
            },
            onDismissRequest = { showSpeedSheet = false },
        )
    }
}

@Composable
private fun GesturesCategory(
    preferences: PlayerPreferences,
    onAction: (SettingsHostEvent) -> Unit,
) {
    val sensitivityOptions = SensitivityPreset.entries.map { preset ->
        SettingsOption(
            value = preset,
            label = when (preset) {
                SensitivityPreset.LOW -> stringResource(R.string.settings_host_sensitivity_low)
                SensitivityPreset.STANDARD -> stringResource(R.string.settings_host_sensitivity_standard)
                SensitivityPreset.HIGH -> stringResource(R.string.settings_host_sensitivity_high)
            },
        )
    }
    val longPressSpeedOptions = LongPressSpeedPreset.entries.map { preset ->
        SettingsOption(
            value = preset,
            label = "${preset.speed.toInt()}×",
        )
    }
    val doubleTapOptions = listOf(
        SettingsOption(
            value = DoubleTapGesture.PLAY_PAUSE,
            label = stringResource(R.string.settings_host_double_tap_play_pause),
        ),
        SettingsOption(
            value = DoubleTapGesture.FAST_FORWARD_AND_REWIND,
            label = stringResource(R.string.settings_host_double_tap_seek),
        ),
        SettingsOption(
            value = DoubleTapGesture.BOTH,
            label = stringResource(R.string.settings_host_double_tap_both),
        ),
        SettingsOption(
            value = DoubleTapGesture.NONE,
            label = stringResource(R.string.settings_host_double_tap_off),
        ),
    )
    val sensitivityDescription = stringResource(R.string.settings_host_sensitivity_desc)
    var pendingSeekIncrement by remember(preferences.seekIncrement) {
        mutableStateOf(PreferencePresets.clampSeekIncrement(preferences.seekIncrement))
    }
    val seekIncrementRange = PreferencePresets.SEEK_INCREMENT_MIN_SECONDS.toFloat()..
        PreferencePresets.SEEK_INCREMENT_MAX_SECONDS.toFloat()
    val seekIncrementSteps = PreferencePresets.SEEK_INCREMENT_MAX_SECONDS -
        PreferencePresets.SEEK_INCREMENT_MIN_SECONDS - 1

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SettingsSectionTitle(text = stringResource(R.string.settings_host_group_gesture_seek))
        SettingsCard {
            SettingsSwitchRow(
                title = stringResource(R.string.seek_gesture),
                description = stringResource(R.string.seek_gesture_description),
                checked = preferences.useSeekControls,
                onCheckedChange = { checked ->
                    onAction(SettingsHostEvent.UpdatePlayerPreferences { it.copy(useSeekControls = checked) })
                },
            )
            SettingsRowDivider()
            SettingsSegmentedRow(
                title = stringResource(R.string.seek_gesture_sensitivity),
                description = sensitivityDescription,
                options = sensitivityOptions,
                selected = PreferencePresets.sensitivityPreset(preferences.seekSensitivity),
                enabled = preferences.useSeekControls,
                onSelect = { preset ->
                    onAction(SettingsHostEvent.UpdatePlayerPreferences { it.copy(seekSensitivity = preset.value) })
                },
            )
            SettingsRowDivider()
            SettingsSliderRow(
                title = stringResource(R.string.seek_increment),
                description = stringResource(R.string.settings_host_seek_increment_desc),
                valueText = stringResource(R.string.settings_host_seconds_short, pendingSeekIncrement),
                value = pendingSeekIncrement.toFloat(),
                valueRange = seekIncrementRange,
                steps = seekIncrementSteps,
                enabled = preferences.useSeekControls,
                onValueChange = { seconds ->
                    pendingSeekIncrement = PreferencePresets.clampSeekIncrement(seconds.roundToInt())
                },
                onValueChangeFinished = {
                    if (pendingSeekIncrement != preferences.seekIncrement) {
                        onAction(
                            SettingsHostEvent.UpdatePlayerPreferences {
                                it.copy(seekIncrement = pendingSeekIncrement)
                            },
                        )
                    }
                },
            )
        }

        SettingsSectionTitle(text = stringResource(R.string.settings_host_group_gesture_brightness_volume))
        SettingsCard {
            SettingsSwitchRow(
                title = stringResource(R.string.brightness_gesture),
                description = stringResource(R.string.brightness_gesture_description),
                checked = preferences.enableBrightnessSwipeGesture,
                onCheckedChange = { checked ->
                    onAction(
                        SettingsHostEvent.UpdatePlayerPreferences {
                            it.copy(enableBrightnessSwipeGesture = checked)
                        },
                    )
                },
            )
            SettingsRowDivider()
            SettingsSegmentedRow(
                title = stringResource(R.string.brightness_gesture_sensitivity),
                description = sensitivityDescription,
                options = sensitivityOptions,
                selected = PreferencePresets.sensitivityPreset(preferences.brightnessGestureSensitivity),
                enabled = preferences.enableBrightnessSwipeGesture,
                onSelect = { preset ->
                    onAction(
                        SettingsHostEvent.UpdatePlayerPreferences {
                            it.copy(brightnessGestureSensitivity = preset.value)
                        },
                    )
                },
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                title = stringResource(R.string.volume_gesture),
                description = stringResource(R.string.volume_gesture_description),
                checked = preferences.enableVolumeSwipeGesture,
                onCheckedChange = { checked ->
                    onAction(
                        SettingsHostEvent.UpdatePlayerPreferences {
                            it.copy(enableVolumeSwipeGesture = checked)
                        },
                    )
                },
            )
            SettingsRowDivider()
            SettingsSegmentedRow(
                title = stringResource(R.string.volume_gesture_sensitivity),
                description = sensitivityDescription,
                options = sensitivityOptions,
                selected = PreferencePresets.sensitivityPreset(preferences.volumeGestureSensitivity),
                enabled = preferences.enableVolumeSwipeGesture,
                onSelect = { preset ->
                    onAction(
                        SettingsHostEvent.UpdatePlayerPreferences {
                            it.copy(volumeGestureSensitivity = preset.value)
                        },
                    )
                },
            )
        }

        SettingsSectionTitle(text = stringResource(R.string.settings_host_group_gesture_zoom_tap))
        SettingsCard {
            SettingsSwitchRow(
                title = stringResource(R.string.zoom_gesture),
                description = stringResource(R.string.zoom_gesture_description),
                checked = preferences.useZoomControls,
                onCheckedChange = { checked ->
                    onAction(SettingsHostEvent.UpdatePlayerPreferences { it.copy(useZoomControls = checked) })
                },
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                title = stringResource(R.string.pan_gesture),
                description = stringResource(R.string.pan_gesture_description),
                checked = preferences.enablePanGesture,
                enabled = preferences.useZoomControls,
                onCheckedChange = { checked ->
                    onAction(SettingsHostEvent.UpdatePlayerPreferences { it.copy(enablePanGesture = checked) })
                },
            )
            SettingsRowDivider()
            SettingsSegmentedRow(
                title = stringResource(R.string.double_tap),
                description = stringResource(R.string.settings_host_gesture_double_tap_desc),
                options = doubleTapOptions,
                selected = preferences.doubleTapGesture,
                onSelect = { gesture ->
                    onAction(SettingsHostEvent.UpdatePlayerPreferences { it.copy(doubleTapGesture = gesture) })
                },
            )
        }

        SettingsSectionTitle(text = stringResource(R.string.settings_host_group_gesture_long_press))
        SettingsCard {
            SettingsSwitchRow(
                title = stringResource(R.string.long_press_gesture),
                description = stringResource(R.string.long_press_gesture_desc, preferences.longPressControlsSpeed),
                checked = preferences.useLongPressControls,
                onCheckedChange = { checked ->
                    onAction(SettingsHostEvent.UpdatePlayerPreferences { it.copy(useLongPressControls = checked) })
                },
            )
            SettingsRowDivider()
            SettingsSegmentedRow(
                title = stringResource(R.string.settings_host_long_press_speed_title),
                options = longPressSpeedOptions,
                selected = PreferencePresets.longPressSpeedPreset(preferences.longPressControlsSpeed),
                enabled = preferences.useLongPressControls,
                onSelect = { preset ->
                    onAction(
                        SettingsHostEvent.UpdatePlayerPreferences {
                            it.copy(longPressControlsSpeed = preset.speed)
                        },
                    )
                },
            )
        }
    }
}

private enum class AudioSubtitleSheet {
    AUDIO_LANGUAGE,
    SUBTITLE_LANGUAGE,
    SUBTITLE_ENCODING,
    SUBTITLE_FONT,
}

@Composable
private fun AudioSubtitlesCategory(
    preferences: PlayerPreferences,
    onAction: (SettingsHostEvent) -> Unit,
) {
    var activeSheet by remember { mutableStateOf<AudioSubtitleSheet?>(null) }
    val audioLanguageOptions = languageOptions(LanguagePresets.AUDIO_OPTIONS, preferences.preferredAudioLanguage)
    val subtitleLanguageOptions = languageOptions(
        LanguagePresets.SUBTITLE_OPTIONS,
        preferences.preferredSubtitleLanguage,
    )
    val encodingChoices = encodingOptions(preferences.subtitleTextEncoding)
    val fontOptions = Font.entries.map { font ->
        SettingsOption(value = font, label = font.name())
    }
    val subtitleSizeOptions = SubtitleTextSizePreset.entries.map { preset ->
        SettingsOption(
            value = preset,
            label = subtitleSizeLabel(preset),
            supporting = "${preset.size} sp",
        )
    }
    val subtitleStyleEnabled = !preferences.useSystemCaptionStyle

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SettingsSectionTitle(text = stringResource(R.string.settings_host_group_audio))
        SettingsCard {
            SettingsSelectRow(
                title = stringResource(R.string.preferred_audio_lang),
                description = stringResource(R.string.preferred_audio_lang_description),
                valueText = languageLabel(preferences.preferredAudioLanguage),
                onClick = { activeSheet = AudioSubtitleSheet.AUDIO_LANGUAGE },
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                title = stringResource(R.string.pause_on_headset_disconnect),
                description = stringResource(R.string.pause_on_headset_disconnect_desc),
                checked = preferences.pauseOnHeadsetDisconnect,
                onCheckedChange = { checked ->
                    onAction(
                        SettingsHostEvent.UpdatePlayerPreferences {
                            it.copy(pauseOnHeadsetDisconnect = checked)
                        },
                    )
                },
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                title = stringResource(R.string.require_audio_focus),
                description = stringResource(R.string.require_audio_focus_desc),
                checked = preferences.requireAudioFocus,
                onCheckedChange = { checked ->
                    onAction(SettingsHostEvent.UpdatePlayerPreferences { it.copy(requireAudioFocus = checked) })
                },
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                title = stringResource(R.string.volume_boost),
                description = stringResource(R.string.volume_boost_desc),
                checked = preferences.enableVolumeBoost,
                onCheckedChange = { checked ->
                    onAction(SettingsHostEvent.UpdatePlayerPreferences { it.copy(enableVolumeBoost = checked) })
                },
            )
        }

        SettingsSectionTitle(text = stringResource(R.string.settings_host_group_subtitle))
        SettingsCard {
            SettingsSelectRow(
                title = stringResource(R.string.preferred_subtitle_lang),
                description = stringResource(R.string.preferred_subtitle_lang_description),
                valueText = languageLabel(preferences.preferredSubtitleLanguage),
                onClick = { activeSheet = AudioSubtitleSheet.SUBTITLE_LANGUAGE },
            )
            SettingsRowDivider()
            SettingsSelectRow(
                title = stringResource(R.string.subtitle_text_encoding),
                valueText = encodingLabel(preferences.subtitleTextEncoding),
                onClick = { activeSheet = AudioSubtitleSheet.SUBTITLE_ENCODING },
            )
        }

        SettingsSectionTitle(text = stringResource(R.string.settings_host_group_subtitle_style))
        SettingsCard {
            SettingsSwitchRow(
                title = stringResource(R.string.system_caption_style),
                description = stringResource(R.string.system_caption_style_desc),
                checked = preferences.useSystemCaptionStyle,
                onCheckedChange = { checked ->
                    onAction(SettingsHostEvent.UpdatePlayerPreferences { it.copy(useSystemCaptionStyle = checked) })
                },
            )
            SettingsRowDivider()
            SettingsSelectRow(
                title = stringResource(R.string.subtitle_font),
                valueText = preferences.subtitleFont.name(),
                enabled = subtitleStyleEnabled,
                onClick = { activeSheet = AudioSubtitleSheet.SUBTITLE_FONT },
            )
            SettingsRowDivider()
            SettingsSegmentedRow(
                title = stringResource(R.string.subtitle_text_size),
                options = subtitleSizeOptions,
                selected = PreferencePresets.subtitleSizePreset(preferences.subtitleTextSize),
                enabled = subtitleStyleEnabled,
                onSelect = { preset ->
                    onAction(SettingsHostEvent.UpdatePlayerPreferences { it.copy(subtitleTextSize = preset.size) })
                },
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                title = stringResource(R.string.subtitle_text_bold),
                description = stringResource(R.string.subtitle_text_bold_desc),
                checked = preferences.subtitleTextBold,
                enabled = subtitleStyleEnabled,
                onCheckedChange = { checked ->
                    onAction(SettingsHostEvent.UpdatePlayerPreferences { it.copy(subtitleTextBold = checked) })
                },
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                title = stringResource(R.string.subtitle_background),
                description = stringResource(R.string.subtitle_background_desc),
                checked = preferences.subtitleBackground,
                enabled = subtitleStyleEnabled,
                onCheckedChange = { checked ->
                    onAction(SettingsHostEvent.UpdatePlayerPreferences { it.copy(subtitleBackground = checked) })
                },
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                title = stringResource(R.string.embedded_styles),
                description = stringResource(R.string.embedded_styles_desc),
                checked = preferences.applyEmbeddedStyles,
                onCheckedChange = { checked ->
                    onAction(SettingsHostEvent.UpdatePlayerPreferences { it.copy(applyEmbeddedStyles = checked) })
                },
            )
        }
    }

    activeSheet?.let { sheet ->
        when (sheet) {
            AudioSubtitleSheet.AUDIO_LANGUAGE -> SettingsOptionSheet(
                title = stringResource(R.string.preferred_audio_lang),
                options = audioLanguageOptions,
                selected = preferences.preferredAudioLanguage,
                onSelect = { code ->
                    onAction(SettingsHostEvent.UpdatePlayerPreferences { it.copy(preferredAudioLanguage = code) })
                },
                onDismissRequest = { activeSheet = null },
            )
            AudioSubtitleSheet.SUBTITLE_LANGUAGE -> SettingsOptionSheet(
                title = stringResource(R.string.preferred_subtitle_lang),
                options = subtitleLanguageOptions,
                selected = preferences.preferredSubtitleLanguage,
                onSelect = { code ->
                    onAction(SettingsHostEvent.UpdatePlayerPreferences { it.copy(preferredSubtitleLanguage = code) })
                },
                onDismissRequest = { activeSheet = null },
            )
            AudioSubtitleSheet.SUBTITLE_ENCODING -> SettingsOptionSheet(
                title = stringResource(R.string.subtitle_text_encoding),
                options = encodingChoices,
                selected = preferences.subtitleTextEncoding,
                onSelect = { code ->
                    onAction(SettingsHostEvent.UpdatePlayerPreferences { it.copy(subtitleTextEncoding = code) })
                },
                onDismissRequest = { activeSheet = null },
            )
            AudioSubtitleSheet.SUBTITLE_FONT -> SettingsOptionSheet(
                title = stringResource(R.string.subtitle_font),
                options = fontOptions,
                selected = preferences.subtitleFont,
                onSelect = { font ->
                    onAction(SettingsHostEvent.UpdatePlayerPreferences { it.copy(subtitleFont = font) })
                },
                onDismissRequest = { activeSheet = null },
            )
        }
    }
}

@Composable
private fun MediaCacheCategory(
    state: SettingsHostUiState,
    onAction: (SettingsHostEvent) -> Unit,
) {
    val context = LocalContext.current
    val preferences = state.applicationPreferences
    val videoCacheUsage = stringResource(
        R.string.delete_video_cache_usage,
        Formatter.formatShortFileSize(context, state.videoCacheBytes),
        Formatter.formatShortFileSize(context, state.videoCacheMaxBytes),
    )
    val strategyOptions = listOf(
        SettingsOption(
            value = ThumbnailGenerationStrategy.FIRST_FRAME,
            label = stringResource(R.string.first_frame),
        ),
        SettingsOption(
            value = ThumbnailGenerationStrategy.FRAME_AT_PERCENTAGE,
            label = stringResource(R.string.frame_at_position),
        ),
        SettingsOption(
            value = ThumbnailGenerationStrategy.HYBRID,
            label = stringResource(R.string.hybrid),
        ),
    )
    val framePositionOptions = ThumbnailFramePositionPreset.entries.map { preset ->
        SettingsOption(value = preset, label = "${preset.percent}%")
    }
    val newMediaThresholdOptions = NewVideoThresholdPreset.entries.map { preset ->
        val label = if (preset.days == 0) {
            stringResource(R.string.off)
        } else {
            pluralStringResource(R.plurals.days_count, preset.days, preset.days)
        }
        SettingsOption(value = preset, label = label)
    }
    val selectedThreshold = PreferencePresets.newVideoThresholdPreset(preferences.newVideoThresholdDays)
    val selectedThresholdLabel = newMediaThresholdOptions.firstOrNull { it.value == selectedThreshold }?.label.orEmpty()
    var showThresholdSheet by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SettingsSectionTitle(text = stringResource(R.string.settings_host_group_library))
        SettingsCard {
            SettingsSwitchRow(
                title = stringResource(R.string.mark_last_played_media),
                description = stringResource(R.string.mark_last_played_media_desc),
                checked = preferences.markLastPlayedMedia,
                onCheckedChange = { checked ->
                    onAction(
                        SettingsHostEvent.UpdateApplicationPreferences {
                            it.copy(markLastPlayedMedia = checked)
                        },
                    )
                },
            )
            SettingsRowDivider()
            SettingsSelectRow(
                title = stringResource(R.string.mark_new_media),
                description = stringResource(R.string.settings_host_new_media_desc),
                valueText = selectedThresholdLabel,
                onClick = { showThresholdSheet = true },
            )
        }

        SettingsSectionTitle(text = stringResource(R.string.settings_host_group_thumbnail))
        SettingsCard {
            SettingsSegmentedRow(
                title = stringResource(R.string.thumbnail_generation_strategy),
                options = strategyOptions,
                selected = preferences.thumbnailGenerationStrategy,
                onSelect = { strategy ->
                    onAction(
                        SettingsHostEvent.UpdateApplicationPreferences {
                            it.copy(thumbnailGenerationStrategy = strategy)
                        },
                    )
                },
            )
            if (preferences.thumbnailGenerationStrategy != ThumbnailGenerationStrategy.FIRST_FRAME) {
                SettingsRowDivider()
                SettingsSegmentedRow(
                    title = stringResource(R.string.frame_position),
                    description = stringResource(R.string.settings_host_frame_position_desc),
                    options = framePositionOptions,
                    selected = PreferencePresets.thumbnailFramePositionPreset(preferences.thumbnailFramePosition),
                    onSelect = { preset ->
                        onAction(
                            SettingsHostEvent.UpdateApplicationPreferences {
                                it.copy(thumbnailFramePosition = preset.fraction)
                            },
                        )
                    },
                )
            }
        }

        SettingsSectionTitle(text = stringResource(R.string.settings_host_group_storage))
        SettingsCard {
            SettingsActionRow(
                title = stringResource(R.string.delete_thumbnail_cache),
                description = stringResource(R.string.delete_thumbnail_cache_description),
                leadingIcon = NextIcons.DeleteSweep,
                destructive = true,
                onClick = {
                    onAction(SettingsHostEvent.ShowConfirmDialog(SettingsHostDialog.ClearThumbnailCache))
                },
            )
            SettingsRowDivider()
            SettingsActionRow(
                title = stringResource(R.string.delete_video_cache),
                description = stringResource(R.string.delete_video_cache_description) + " " + videoCacheUsage,
                leadingIcon = NextIcons.DeleteSweep,
                destructive = true,
                onClick = {
                    onAction(SettingsHostEvent.ShowConfirmDialog(SettingsHostDialog.ClearVideoCache))
                },
            )
        }
    }

    if (showThresholdSheet) {
        SettingsOptionSheet(
            title = stringResource(R.string.mark_new_media),
            options = newMediaThresholdOptions,
            selected = selectedThreshold,
            onSelect = { preset ->
                onAction(
                    SettingsHostEvent.UpdateApplicationPreferences {
                        it.copy(newVideoThresholdDays = preset.days)
                    },
                )
            },
            onDismissRequest = { showThresholdSheet = false },
        )
    }
}

@Composable
private fun languageLabel(code: String): String = when (code) {
    LanguagePresets.AUTO -> stringResource(R.string.settings_host_language_auto)
    LanguagePresets.CHINESE -> stringResource(R.string.settings_host_language_chinese)
    LanguagePresets.ENGLISH -> stringResource(R.string.settings_host_language_english)
    LanguagePresets.JAPANESE -> stringResource(R.string.settings_host_language_japanese)
    LanguagePresets.KOREAN -> stringResource(R.string.settings_host_language_korean)
    LanguagePresets.SUBTITLE_NONE -> stringResource(R.string.settings_host_subtitle_none)
    else -> code
}

@Composable
private fun languageOptions(codes: List<String>, current: String): List<SettingsOption<String>> {
    val visibleCodes = if (current.isNotEmpty() && current !in codes) codes + current else codes
    return visibleCodes.map { code ->
        SettingsOption(value = code, label = languageLabel(code))
    }
}

@Composable
private fun encodingLabel(code: String): String = when (code) {
    "" -> stringResource(R.string.settings_host_encoding_auto)
    "UTF-8" -> stringResource(R.string.settings_host_encoding_utf8)
    "GBK" -> stringResource(R.string.settings_host_encoding_gbk)
    "Big5" -> stringResource(R.string.settings_host_encoding_big5)
    "UTF-16" -> stringResource(R.string.settings_host_encoding_utf16)
    else -> code
}

@Composable
private fun encodingOptions(current: String): List<SettingsOption<String>> {
    val codes = PreferencePresets.SUBTITLE_ENCODING_CODES
    val visibleCodes = if (current.isNotEmpty() && current !in codes) codes + current else codes
    return visibleCodes.map { code ->
        SettingsOption(value = code, label = encodingLabel(code))
    }
}

@Composable
private fun subtitleSizeLabel(preset: SubtitleTextSizePreset): String = stringResource(
    when (preset) {
        SubtitleTextSizePreset.SMALL -> R.string.settings_host_subtitle_size_small
        SubtitleTextSizePreset.STANDARD -> R.string.settings_host_subtitle_size_standard
        SubtitleTextSizePreset.LARGE -> R.string.settings_host_subtitle_size_large
        SubtitleTextSizePreset.EXTRA_LARGE -> R.string.settings_host_subtitle_size_extra_large
    },
)

@Composable
private fun AboutCategory(
    state: SettingsHostUiState,
    onAction: (SettingsHostEvent) -> Unit,
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val appIcon = remember { context.appIcon()?.asImageBitmap() }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SettingsSectionTitle(text = stringResource(R.string.settings_host_about_section_app))
        SettingsCard {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (appIcon != null) {
                    Image(
                        bitmap = appIcon,
                        contentDescription = stringResource(R.string.app_name),
                        modifier = Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = NextIcons.Player,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.settings_host_version, state.appVersion),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                    Text(
                        text = stringResource(R.string.by, stringResource(R.string.app_developer)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }

        SettingsSectionTitle(text = stringResource(R.string.settings_host_about_section_more))
        SettingsCard {
            SettingsActionRow(
                title = stringResource(R.string.settings_host_github_title),
                description = stringResource(R.string.settings_host_github_desc),
                leadingIcon = NextIcons.Link,
                onClick = { openLink(uriHandler = uriHandler, context = context, url = GITHUB_URL) },
            )
            SettingsRowDivider()
            SettingsActionRow(
                title = stringResource(R.string.settings_host_libraries_title),
                description = stringResource(R.string.settings_host_libraries_desc),
                leadingIcon = NextIcons.ExtraSettings,
                onClick = { onAction(SettingsHostEvent.OpenLibraries) },
            )
        }

        SettingsSectionTitle(text = stringResource(R.string.settings_host_about_section_data))
        SettingsCard {
            SettingsActionRow(
                title = stringResource(R.string.reset_settings),
                description = stringResource(R.string.reset_settings_description),
                leadingIcon = NextIcons.Update,
                destructive = true,
                onClick = {
                    onAction(SettingsHostEvent.ShowConfirmDialog(SettingsHostDialog.ResetSettings))
                },
            )
        }
    }
}

private fun openLink(
    uriHandler: UriHandler,
    context: Context,
    url: String,
) {
    try {
        uriHandler.openUri(url)
    } catch (e: Exception) {
        Toast.makeText(context, context.getString(R.string.error_opening_link), Toast.LENGTH_SHORT).show()
    }
}

private fun SettingsCategory.icon(): ImageVector = when (this) {
    SettingsCategory.APPEARANCE -> NextIcons.Appearance
    SettingsCategory.PLAYBACK -> NextIcons.Player
    SettingsCategory.GESTURES -> NextIcons.SwipeHorizontal
    SettingsCategory.AUDIO_SUBTITLES -> NextIcons.Subtitle
    SettingsCategory.MEDIA_CACHE -> NextIcons.Movie
    SettingsCategory.ABOUT -> NextIcons.Info
}

@Composable
private fun SettingsCategory.title(): String = stringResource(
    when (this) {
        SettingsCategory.APPEARANCE -> R.string.appearance_name
        SettingsCategory.PLAYBACK -> R.string.settings_host_category_playback
        SettingsCategory.GESTURES -> R.string.gestures_name
        SettingsCategory.AUDIO_SUBTITLES -> R.string.settings_host_category_audio_subtitles
        SettingsCategory.MEDIA_CACHE -> R.string.settings_host_category_media_cache
        SettingsCategory.ABOUT -> R.string.about_name
    },
)

@Composable
private fun SettingsCategory.subtitle(): String = stringResource(
    when (this) {
        SettingsCategory.APPEARANCE -> R.string.settings_host_category_subtitle_appearance
        SettingsCategory.PLAYBACK -> R.string.settings_host_category_subtitle_playback
        SettingsCategory.GESTURES -> R.string.settings_host_category_subtitle_gestures
        SettingsCategory.AUDIO_SUBTITLES -> R.string.settings_host_category_subtitle_audio_subtitles
        SettingsCategory.MEDIA_CACHE -> R.string.settings_host_category_subtitle_media_cache
        SettingsCategory.ABOUT -> R.string.settings_host_category_subtitle_about
    },
)

@PreviewLightDark
@Composable
private fun SettingsHostScreenPreview() {
    PlayerTheme {
        SettingsHostScreenContent(
            state = SettingsHostUiState(
                applicationPreferences = ApplicationPreferences(
                    themeConfig = ThemeConfig.SYSTEM,
                    navButtonSize = NavButtonSize.MEDIUM,
                    uiFontSize = UiFontSize.STANDARD,
                ),
                playerPreferences = PlayerPreferences(),
                appVersion = "1.6.0 (8)",
            ),
            onAction = {},
        )
    }
}

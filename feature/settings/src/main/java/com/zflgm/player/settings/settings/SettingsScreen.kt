package com.zflgm.player.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.zflgm.player.core.media.services.MediaOperationsService
import com.zflgm.player.core.ui.R
import com.zflgm.player.core.ui.components.LocalNavigationBottomPadding
import com.zflgm.player.core.ui.components.NextPageHeader
import com.zflgm.player.core.ui.components.NextToolbarIconButton
import com.zflgm.player.core.ui.components.rememberRestorableFocusState
import com.zflgm.player.core.ui.components.restorableFocusGroup
import com.zflgm.player.core.ui.components.restorableFocusItem
import com.zflgm.player.core.ui.components.tvFocusDown
import com.zflgm.player.core.ui.components.tvFocusRing
import com.zflgm.player.core.ui.designsystem.NextIcons

data class SettingsOutput(
    val navigateUp: () -> Unit,
    val openSetting: (Setting) -> Unit,
    val canNavigateUp: () -> Boolean = { true },
)

private sealed interface SettingsAction {
    data object NavigateUp : SettingsAction
    data class OpenSetting(val setting: Setting) : SettingsAction
}

@Composable
fun SettingsScreen(output: SettingsOutput) {
    SettingsScreenContent(
        canNavigateUp = output.canNavigateUp,
    ) { action ->
        when (action) {
            is SettingsAction.NavigateUp -> output.navigateUp()
            is SettingsAction.OpenSetting -> output.openSetting(action.setting)
        }
    }
}

@Composable
private fun SettingsScreenContent(
    canNavigateUp: () -> Boolean,
    onAction: (SettingsAction) -> Unit,
) {
    val settingRows = remember {
        SettingRow.entries.filter { row ->
            row.setting != Setting.TRASH || MediaOperationsService.supportsTrash()
        }
    }
    val settingGroups = remember(settingRows) {
        val available = settingRows.toSet()
        listOf(
            SettingGroup(
                titleResId = R.string.settings_group_appearance,
                rows = listOf(SettingRow.APPEARANCE, SettingRow.MEDIA_LIBRARY),
            ),
            SettingGroup(
                titleResId = R.string.settings_group_playback,
                rows = listOf(
                    SettingRow.PLAYER,
                    SettingRow.GESTURES,
                    SettingRow.AUDIO,
                    SettingRow.SUBTITLE,
                ),
            ),
            SettingGroup(
                titleResId = R.string.settings_group_data,
                rows = listOf(
                    SettingRow.GENERAL,
                    SettingRow.VAULT,
                    SettingRow.TRASH,
                    SettingRow.HISTORY,
                ),
            ),
            SettingGroup(
                titleResId = R.string.settings_group_more,
                rows = listOf(SettingRow.ABOUT),
            ),
        ).map { group -> group.copy(rows = group.rows.filter { it in available }) }
            .filter { it.rows.isNotEmpty() }
    }
    val focusState = rememberRestorableFocusState()
    val navigationBottomPadding = LocalNavigationBottomPadding.current
    val gridState = rememberLazyGridState()

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(bottom = navigationBottomPadding),
        ) {
            NextPageHeader(
                title = stringResource(id = R.string.settings),
                subtitle = stringResource(id = R.string.settings_subtitle),
                navigationIcon = {
                    if (canNavigateUp()) {
                        NextToolbarIconButton(
                            icon = NextIcons.ArrowBack,
                            contentDescription = stringResource(id = R.string.navigate_up),
                            onClick = { onAction(SettingsAction.NavigateUp) },
                            modifier = Modifier.tvFocusDown(focusState.requester),
                        )
                    }
                },
            )
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 380.dp),
                state = gridState,
                modifier = Modifier
                    .fillMaxSize()
                    .restorableFocusGroup(focusState),
                contentPadding = PaddingValues(start = 32.dp, end = 32.dp, top = 4.dp, bottom = 40.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                settingGroups.forEach { group ->
                    item(key = group.titleResId) {
                        key(group.titleResId) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = stringResource(id = group.titleResId),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(start = 4.dp),
                                )
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    border = BorderStroke(
                                        1.dp,
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                                    ),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        group.rows.forEach { row ->
                                            key(row) {
                                                SettingCardRow(
                                                    row = row,
                                                    modifier = Modifier.restorableFocusItem(
                                                        focusState,
                                                        row.name,
                                                    ),
                                                    onClick = {
                                                        onAction(SettingsAction.OpenSetting(row.setting))
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingCardRow(
    row: SettingRow,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .tvFocusRing(shape = RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = row.icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(19.dp),
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = stringResource(id = row.titleResId),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(id = row.descriptionResId),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            imageVector = NextIcons.ArrowForward,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            modifier = Modifier.size(16.dp),
        )
    }
}

private data class SettingGroup(
    val titleResId: Int,
    val rows: List<SettingRow>,
)

enum class Setting {
    APPEARANCE,
    MEDIA_LIBRARY,
    PLAYER,
    GESTURES,
    AUDIO,
    SUBTITLE,
    GENERAL,
    VAULT,
    TRASH,
    HISTORY,
    ABOUT,
}

private enum class SettingRow(
    val titleResId: Int,
    val descriptionResId: Int,
    val icon: ImageVector,
    val setting: Setting,
) {
    APPEARANCE(
        titleResId = R.string.appearance_name,
        descriptionResId = R.string.appearance_description,
        icon = NextIcons.Appearance,
        setting = Setting.APPEARANCE,
    ),
    MEDIA_LIBRARY(
        titleResId = R.string.media_library,
        descriptionResId = R.string.media_library_description,
        icon = NextIcons.Movie,
        setting = Setting.MEDIA_LIBRARY,
    ),
    PLAYER(
        titleResId = R.string.player_name,
        descriptionResId = R.string.player_description,
        icon = NextIcons.Player,
        setting = Setting.PLAYER,
    ),
    GESTURES(
        titleResId = R.string.gestures_name,
        descriptionResId = R.string.gestures_description,
        icon = NextIcons.SwipeHorizontal,
        setting = Setting.GESTURES,
    ),
    AUDIO(
        titleResId = R.string.audio,
        descriptionResId = R.string.audio_desc,
        icon = NextIcons.Audio,
        setting = Setting.AUDIO,
    ),
    SUBTITLE(
        titleResId = R.string.subtitle,
        descriptionResId = R.string.subtitle_desc,
        icon = NextIcons.Subtitle,
        setting = Setting.SUBTITLE,
    ),
    GENERAL(
        titleResId = R.string.general_name,
        descriptionResId = R.string.general_description,
        icon = NextIcons.ExtraSettings,
        setting = Setting.GENERAL,
    ),
    VAULT(
        titleResId = R.string.vault,
        descriptionResId = R.string.vault_description,
        icon = NextIcons.Lock,
        setting = Setting.VAULT,
    ),
    TRASH(
        titleResId = R.string.trash,
        descriptionResId = R.string.trash_description,
        icon = NextIcons.Delete,
        setting = Setting.TRASH,
    ),
    HISTORY(
        titleResId = R.string.history,
        descriptionResId = R.string.history_description,
        icon = NextIcons.History,
        setting = Setting.HISTORY,
    ),
    ABOUT(
        titleResId = R.string.about_name,
        descriptionResId = R.string.about_description,
        icon = NextIcons.Info,
        setting = Setting.ABOUT,
    ),
}

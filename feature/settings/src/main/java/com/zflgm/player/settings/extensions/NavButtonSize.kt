package com.zflgm.player.settings.extensions

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.zflgm.player.core.model.NavButtonSize
import com.zflgm.player.core.ui.R

@Composable
fun NavButtonSize.name(): String {
    val stringRes = when (this) {
        NavButtonSize.SMALL -> R.string.nav_button_size_small
        NavButtonSize.MEDIUM -> R.string.nav_button_size_medium
        NavButtonSize.LARGE -> R.string.nav_button_size_large
    }

    return stringResource(id = stringRes)
}

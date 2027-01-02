package com.zflgm.player.settings.extensions

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.zflgm.player.core.model.NavButtonSize
import com.zflgm.player.core.ui.R

@Composable
fun NavButtonSize.name(): String {
    val stringRes = when (this) {
        NavButtonSize.STANDARD -> R.string.nav_button_size_standard
        NavButtonSize.LARGE -> R.string.nav_button_size_large
        NavButtonSize.EXTRA_LARGE -> R.string.nav_button_size_extra_large
    }

    return stringResource(id = stringRes)
}

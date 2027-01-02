package com.zflgm.player.settings.extensions

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.zflgm.player.core.model.UiFontSize
import com.zflgm.player.core.ui.R

@Composable
fun UiFontSize.name(): String {
    val stringRes = when (this) {
        UiFontSize.SMALL -> R.string.font_size_small
        UiFontSize.STANDARD -> R.string.font_size_standard
        UiFontSize.LARGE -> R.string.font_size_large
        UiFontSize.EXTRA_LARGE -> R.string.font_size_extra_large
    }

    return stringResource(id = stringRes)
}

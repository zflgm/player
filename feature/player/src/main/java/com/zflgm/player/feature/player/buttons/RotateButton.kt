package com.zflgm.player.feature.player.buttons

import android.content.Context
import android.os.Build
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.zflgm.player.core.ui.R
import com.zflgm.player.feature.player.state.rememberRotationState

@Composable
fun RotateButton(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    if (shouldHideOrientationButton(context)) return
    val rotationState = rememberRotationState()
    PlayerButton(
        modifier = modifier,
        enabled = rotationState != null,
        onClick = { rotationState?.rotate() },
        containerColor = PlayerButtonBlackAlpha,
        contentPadding = PaddingValues(8.dp),
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_screen_rotation),
            contentDescription = stringResource(R.string.screen_rotation),
            modifier = Modifier.size(40.dp),
        )
    }
}

/**
 * Android 16+ ignores screen orientation requests on sw600dp+ displays for apps targeting API 36+,
 * and Android 17 (API 37) removes the opt-out entirely. The system rotation button can no longer
 * change anything there, so it is hidden instead of sitting there as a dead control.
 */
internal fun orientationRequestsIgnored(
    sdkInt: Int,
    targetSdk: Int,
    smallestScreenWidthDp: Int,
): Boolean = sdkInt >= 36 && targetSdk >= 36 && smallestScreenWidthDp >= 600

private fun shouldHideOrientationButton(context: Context): Boolean = orientationRequestsIgnored(
    sdkInt = Build.VERSION.SDK_INT,
    targetSdk = context.applicationInfo.targetSdkVersion,
    smallestScreenWidthDp = context.resources.configuration.smallestScreenWidthDp,
)

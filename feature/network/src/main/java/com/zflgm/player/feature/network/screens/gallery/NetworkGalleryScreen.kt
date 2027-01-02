package com.zflgm.player.feature.network.screens.gallery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zflgm.player.core.ui.gallery.GalleryReaderView

@Composable
fun NetworkGalleryScreen(
    viewModel: NetworkGalleryViewModel,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    GalleryReaderView(
        state = state,
        onNavigateUp = { viewModel.onAction(NetworkGalleryAction.NavigateUp) },
        onRetry = { viewModel.onAction(NetworkGalleryAction.Retry) },
        thumbnailFileFor = viewModel::cachedThumbnailFile,
    )
}

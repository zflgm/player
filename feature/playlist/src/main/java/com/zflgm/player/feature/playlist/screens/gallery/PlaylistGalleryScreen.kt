package com.zflgm.player.feature.playlist.screens.gallery

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zflgm.player.core.ui.R
import com.zflgm.player.core.ui.gallery.GalleryReaderView

@Composable
fun PlaylistGalleryScreen(
    viewModel: PlaylistGalleryViewModel,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            val message = when (event) {
                is PlaylistGalleryEvent.ImageDeleted ->
                    context.getString(R.string.reader_image_deleted, event.name)

                is PlaylistGalleryEvent.DeleteFailed -> event.reason?.let { reason ->
                    context.getString(R.string.reader_delete_failed_reason, reason)
                } ?: context.getString(R.string.reader_delete_failed)
            }
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    GalleryReaderView(
        state = state,
        onNavigateUp = { viewModel.onAction(PlaylistGalleryAction.NavigateUp) },
        onRetry = { viewModel.onAction(PlaylistGalleryAction.Retry) },
        onDeleteImage = { image -> viewModel.onAction(PlaylistGalleryAction.Delete(image)) },
        thumbnailFileFor = viewModel::cachedThumbnailFile,
    )
}

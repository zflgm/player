package com.zflgm.player.feature.player

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ContentResolver
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.res.stringResource
import androidx.core.util.Consumer
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import com.zflgm.player.core.common.extensions.getInitialDirectoryUri
import com.zflgm.player.core.common.extensions.getMediaContentUri
import com.zflgm.player.core.common.service.registerForSuspendActivityResult
import com.zflgm.player.core.data.repository.MediaRepository
import com.zflgm.player.core.data.repository.PlaylistRepository
import com.zflgm.player.core.domain.ObservePlaylistUseCase
import com.zflgm.player.core.media.network.NetworkUri
import com.zflgm.player.core.media.network.datasource.NetworkSessions
import com.zflgm.player.core.model.playlistUriDisplayName
import com.zflgm.player.core.model.resumablePositionMs
import com.zflgm.player.core.ui.components.NextDialog
import com.zflgm.player.core.ui.R as coreUiR
import com.zflgm.player.core.ui.theme.PlayerTheme
import com.zflgm.player.feature.player.extensions.OpenDocumentAtInitialUri
import com.zflgm.player.feature.player.extensions.setExtras
import com.zflgm.player.feature.player.extensions.uriToSubtitleConfiguration
import com.zflgm.player.feature.player.service.addAudioTrack
import com.zflgm.player.feature.player.service.addSubtitleTrack
import com.zflgm.player.feature.player.service.decoderServiceState
import com.zflgm.player.feature.player.service.setAudioDecoderMode
import com.zflgm.player.feature.player.service.setVideoDecoderMode
import com.zflgm.player.feature.player.service.stopPlayerSession
import com.zflgm.player.feature.player.service.tryDecoderFallback
import com.zflgm.player.feature.player.state.rememberMediaController
import com.zflgm.player.feature.player.utils.PlayerApi
import com.zflgm.player.feature.player.utils.PlaylistPlaybackContract
import com.zflgm.player.feature.player.utils.toMediaQueue
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.viewModel
import org.koin.core.parameter.parametersOf

internal fun shouldResumeExistingPlayback(
    returningFromBackground: Boolean,
    isRequestedUriCurrent: Boolean,
    hasExplicitPlaylist: Boolean,
    hasNextMediaItem: Boolean,
): Boolean = returningFromBackground ||
    (isRequestedUriCurrent && !hasExplicitPlaylist && hasNextMediaItem)

/**
 * Reaching another item is progress the playlist page cannot see on its own, so the player records
 * it. Repeat of the same item is not progress, and a queue built for a single video has no playlist
 * to report to.
 */
internal fun playlistItemToMarkPlayed(
    playlistId: Long?,
    mediaItemUri: String?,
    transitionReason: Int,
): Pair<Long, String>? {
    if (playlistId == null || mediaItemUri == null) return null
    if (transitionReason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) return null
    return playlistId to mediaItemUri
}

/** The video a delete confirmation is about, carrying the name the dialog prints. */
private data class DeleteTarget(val uri: Uri, val name: String)

@SuppressLint("UnsafeOptInUsageError")
class PlayerActivity : ComponentActivity() {

    private val playlistRepository: PlaylistRepository by inject()
    private val mediaRepository: MediaRepository by inject()
    private val observePlaylist: ObservePlaylistUseCase by inject()
    private val networkSessions: NetworkSessions by inject()

    /** The video the confirmation dialog is asking about; null keeps the dialog off screen. */
    private var deleteTarget by mutableStateOf<DeleteTarget?>(null)

    /** Held between handing the system delete sheet its request and reading its answer back. */
    private var pendingLocalDelete: DeleteTarget? = null

    private val deleteRequestLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        val target = pendingLocalDelete ?: return@registerForActivityResult
        pendingLocalDelete = null
        if (result.resultCode == Activity.RESULT_OK) {
            onLocalVideoDeleted(target)
        } else {
            resumePlaybackAfterRefusedDelete()
        }
    }

    private val viewModel: PlayerViewModel by viewModel { parametersOf(playerOutput()) }
    val playerPreferences get() = viewModel.state.value.playerPreferences

    private val onWindowAttributesChangedListener = CopyOnWriteArrayList<Consumer<WindowManager.LayoutParams?>>()

    private var isPlaybackFinished = false
    private var isIntentNew: Boolean = true

    private var mediaController by mutableStateOf<MediaController?>(null)
    private lateinit var playerApi: PlayerApi
    private var playbackRequestJob: Job? = null

    private val playbackStateListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val uri = mediaItem?.localConfiguration?.uri
            intent.data = uri
            updateCanDeleteCurrentVideo(uri)
            markPlaylistItemPlayed(mediaItemUri = uri?.toString(), transitionReason = reason)
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            updateKeepScreenOnFlag()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) {
                isPlaybackFinished = mediaController?.playbackState == Player.STATE_ENDED
                finishAndStopPlayerSession()
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM &&
                mediaController?.repeatMode == Player.REPEAT_MODE_OFF
            ) {
                isPlaybackFinished = true
                finishAndStopPlayerSession()
            }
        }
    }

    private val audioFileSuspendLauncher = registerForSuspendActivityResult(OpenDocumentAtInitialUri())

    private val subtitleFileSuspendLauncher = registerForSuspendActivityResult(OpenDocumentAtInitialUri())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isIntentNew = savedInstanceState?.getBoolean("isIntentNew", true) ?: true
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )

        viewModel.output = playerOutput()
        playerApi = PlayerApi(this)
        setContent {
            val player = rememberMediaController(
                onBeforeRelease = ::onControllerStopped,
                onExtrasChanged = { extras ->
                    viewModel.onAction(PlayerAction.UpdateDecoderServiceState(extras.decoderServiceState()))
                },
            )
            LaunchedEffect(player) {
                if (player == null || !player.isConnected) return@LaunchedEffect
                mediaController = player
                viewModel.onAction(PlayerAction.UpdateDecoderServiceState(player.sessionExtras.decoderServiceState()))
                player.addListener(playbackStateListener)
                updateKeepScreenOnFlag()
                startPlayback()
            }

            PlayerTheme(darkTheme = true) {
                Box {
                    MediaPlayerScreen(
                        viewModel = viewModel,
                        player = player,
                        networkSessions = networkSessions,
                        onDeleteClick = ::requestDeleteCurrentVideo,
                    )
                    deleteTarget?.let { target ->
                        DeleteVideoDialog(
                            target = target,
                            onDismiss = { deleteTarget = null },
                            onConfirm = {
                                deleteTarget = null
                                deleteVideo(target)
                            },
                        )
                    }
                }
            }
        }
    }

    private fun playerOutput() = PlayerViewModel.Output(
        navigateUp = ::finishAndStopPlayerSession,
        selectSubtitle = ::selectSubtitle,
        selectAudio = ::selectAudio,
        setVideoDecoderMode = { mode ->
            lifecycleScope.launch { mediaController?.setVideoDecoderMode(mode) }
        },
        setAudioDecoderMode = { mode ->
            lifecycleScope.launch { mediaController?.setAudioDecoderMode(mode) }
        },
        tryDecoderFallback = {
            lifecycleScope.launch { mediaController?.tryDecoderFallback() }
        },
    )

    /**
     * A delete tap on the control bar.
     *
     * A network file is deleted from here, so a dialog has to ask first: nothing on the server can undo
     * it. A local file on Android 11+ goes straight to MediaStore's own sheet, which names the file and
     * already is a confirmation — asking twice for the same file teaches people to tap through both.
     */
    private fun requestDeleteCurrentVideo() {
        val item = mediaController?.currentMediaItem ?: return
        val uri = item.localConfiguration?.uri ?: return
        val name = item.mediaMetadata.title?.toString()?.takeIf(String::isNotBlank)
            ?: uri.lastPathSegment.orEmpty()
        val target = DeleteTarget(uri, name)

        when {
            NetworkUri.isNetworkUri(uri) -> deleteTarget = target
            // The system sheet only understands MediaStore's own URIs; a file picked through SAF has a
            // document URI and would make createDeleteRequest throw instead of asking anything.
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && uri.authority == MediaStore.AUTHORITY ->
                requestSystemDelete(target)
            else -> deleteTarget = target
        }
    }

    /**
     * Only a source a delete can actually reach gets the button: a NAS path, a media store entry or a
     * plain file. An http stream is somebody else's server and has no file to remove.
     */
    private fun updateCanDeleteCurrentVideo(uri: Uri?) {
        val scheme = uri?.scheme?.lowercase()
        val canDelete = uri != null && (
            NetworkUri.isNetworkUri(uri) ||
                scheme == ContentResolver.SCHEME_CONTENT ||
                scheme == ContentResolver.SCHEME_FILE
            )
        viewModel.onAction(PlayerAction.UpdateCanDeleteCurrentVideo(canDelete))
    }

    private fun deleteVideo(target: DeleteTarget) {
        if (NetworkUri.isNetworkUri(target.uri)) deleteNetworkVideo(target) else deleteLocalVideo(target)
    }

    private fun deleteNetworkVideo(target: DeleteTarget) {
        lifecycleScope.launch {
            releasePlaybackForDelete()
            val result = networkSessions.delete(target.uri)
            if (result.isSuccess) {
                finishDelete(target)
            } else {
                resumePlaybackAfterRefusedDelete()
                val reason = result.exceptionOrNull()?.message.orEmpty()
                showToast(
                    if (reason.isBlank()) {
                        getString(coreUiR.string.player_delete_failed_generic)
                    } else {
                        getString(coreUiR.string.player_delete_failed, reason)
                    },
                )
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun deleteLocalVideo(target: DeleteTarget) {
        lifecycleScope.launch {
            releasePlaybackForDelete()
            val removed = withContext(Dispatchers.IO) {
                runCatching { contentResolver.delete(target.uri, null, null) > 0 }.getOrDefault(false)
            }
            if (removed) {
                finishDelete(target)
            } else {
                resumePlaybackAfterRefusedDelete()
                showToast(getString(coreUiR.string.player_delete_failed_generic))
            }
        }
    }

    /**
     * Hands the deletion to the system sheet, which is the only way to remove another app's media on
     * Android 11 and later. Playback stops first so the answer cannot land on a video that already
     * played on in the background.
     */
    private fun requestSystemDelete(target: DeleteTarget) {
        mediaController?.run {
            pause()
            stop()
        }
        runCatching {
            val request = MediaStore.createDeleteRequest(contentResolver, listOf(target.uri))
            pendingLocalDelete = target
            deleteRequestLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
        }.onFailure {
            resumePlaybackAfterRefusedDelete()
            showToast(getString(coreUiR.string.player_delete_failed_generic))
        }
    }

    private fun onLocalVideoDeleted(target: DeleteTarget) {
        lifecycleScope.launch { finishDelete(target) }
    }

    /**
     * Stops playback before the file goes away. The player holds an open handle on exactly this file,
     * and SMB servers refuse to delete a file that is still open, so the handle has to be released first.
     */
    private suspend fun releasePlaybackForDelete() {
        withContext(Dispatchers.Main) {
            mediaController?.run {
                pause()
                stop()
            }
        }
        delay(RELEASE_GRACE_MS)
    }

    /** Puts playback back where it was when a delete was cancelled or the server refused it. */
    private fun resumePlaybackAfterRefusedDelete() {
        mediaController?.run {
            prepare()
            play()
        }
    }

    /** Drops every row pointing at the deleted file and lets the queue move on to the next video. */
    private suspend fun finishDelete(target: DeleteTarget) {
        runCatching { playlistRepository.removeVideoEverywhere(target.uri.toString()) }
        withContext(Dispatchers.Main) {
            val controller = mediaController
            if (controller == null || controller.mediaItemCount <= 1) {
                finishAndStopPlayerSession()
                return@withContext
            }
            controller.removeMediaItem(controller.currentMediaItemIndex)
            controller.prepare()
            controller.play()
        }
        showToast(getString(coreUiR.string.player_video_deleted, target.name))
    }

    private fun showToast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun markPlaylistItemPlayed(
        mediaItemUri: String?,
        transitionReason: Int,
    ) {        val target = playlistItemToMarkPlayed(
            playlistId = intent.playlistIdOrNull(),
            mediaItemUri = mediaItemUri,
            transitionReason = transitionReason,
        ) ?: return
        lifecycleScope.launch {
            try {
                playlistRepository.markVideoPlayed(target.first, target.second)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                // The playlist can disappear while a video is still playing.
            }
        }
    }

    private suspend fun currentMediaDirectory(): Uri? {
        val uri = mediaController?.currentMediaItem?.localConfiguration?.uri ?: return null
        return withContext(Dispatchers.IO) { getInitialDirectoryUri(uri) }
    }

    private fun selectSubtitle() {
        lifecycleScope.launch {
            val uri = subtitleFileSuspendLauncher.launch(
                OpenDocumentAtInitialUri.Input(
                    mimeTypes = arrayOf(
                        MimeTypes.APPLICATION_SUBRIP,
                        MimeTypes.APPLICATION_TTML,
                        MimeTypes.TEXT_VTT,
                        MimeTypes.TEXT_SSA,
                        MimeTypes.BASE_TYPE_APPLICATION + "/octet-stream",
                        MimeTypes.BASE_TYPE_TEXT + "/*",
                    ),
                    initialUri = currentMediaDirectory(),
                ),
            ) ?: return@launch
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            snapshotFlow { mediaController }.filterNotNull().first().addSubtitleTrack(uri)
        }
    }

    private fun selectAudio() {
        lifecycleScope.launch {
            val uri = audioFileSuspendLauncher.launch(
                OpenDocumentAtInitialUri.Input(
                    mimeTypes = arrayOf("audio/*", "application/ogg"),
                    initialUri = currentMediaDirectory(),
                ),
            ) ?: return@launch
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                val controller = snapshotFlow { mediaController }.filterNotNull().first()
                if (!controller.addAudioTrack(uri)) {
                    Toast.makeText(this@PlayerActivity, coreUiR.string.error_opening_audio, Toast.LENGTH_LONG).show()
                }
            } catch (_: SecurityException) {
                Toast.makeText(this@PlayerActivity, coreUiR.string.error_opening_audio, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun onControllerStopped() {
        playbackRequestJob?.cancel()
        mediaController?.run {
            viewModel.onAction(PlayerAction.UpdatePlayWhenReady(playWhenReady))
            removeListener(playbackStateListener)
            val autoBackgroundPlay = playerPreferences.autoBackgroundPlay
            if (subtitleFileSuspendLauncher.isAwaitingResult || audioFileSuspendLauncher.isAwaitingResult || !autoBackgroundPlay) {
                pause()
            }
            if (isInPictureInPictureMode) {
                finish()
                if (!autoBackgroundPlay) stopPlayerSession()
            }
        }
        mediaController = null
        updateKeepScreenOnFlag()
    }

    private fun startPlayback() {
        val controller = mediaController ?: return
        if (!isIntentNew && (controller.currentMediaItem == null || controller.playbackState == Player.STATE_ENDED)) {
            // Completion can happen while the activity's playback listener is detached.
            isPlaybackFinished = true
            finishAndStopPlayerSession()
            return
        }
        val uri = intent.data?.let(NetworkUri::sanitizeForTransport) ?: return
        // Persist the stripped form so later reads of this intent (and the recents snapshot)
        // never see credentials either.
        if (uri != intent.data) intent.data = uri

        val returningFromBackground = !isIntentNew
        val currentUri = controller.currentMediaItem?.localConfiguration?.uri
        val hasExplicitPlaylist = intent.hasExtra(PlayerApi.API_PLAYLIST) ||
            intent.hasExtra(PlaylistPlaybackContract.EXTRA_PLAYLIST_ID)
        isIntentNew = false

        if (shouldResumeExistingPlayback(
                returningFromBackground = returningFromBackground,
                isRequestedUriCurrent = currentUri.toString() == uri.toString(),
                hasExplicitPlaylist = hasExplicitPlaylist,
                hasNextMediaItem = controller.hasNextMediaItem(),
            )
        ) {
            controller.prepare()
            controller.playWhenReady = viewModel.state.value.playWhenReady
            return
        }

        playbackRequestJob?.cancel()
        playbackRequestJob = lifecycleScope.launch {
            playVideo(
                uri = uri,
                playlistId = intent.playlistIdOrNull(),
            )
        }
    }

    private suspend fun playVideo(
        uri: Uri,
        playlistId: Long?,
    ) = withContext(Dispatchers.Default) {
        val savedQueue = playlistId?.let { id ->
            observePlaylist(id).first()?.toMediaQueue(selectedUri = uri.toString())
                ?: playlistRepository.getPlaylist(id)?.toMediaQueue(selectedUri = uri.toString())
        }

        if (playlistId != null) {
            val mediaItems = savedQueue?.mediaItems ?: listOf(
                MediaItem.Builder()
                    .setUri(uri)
                    .setMediaId(uri.toString())
                    .build(),
            )
            val startIndex = savedQueue?.startIndex ?: 0
            // The queue carries each row's resume point; the fallback single item is looked up directly.
            val startPositionMs = savedQueue?.startPositionMs
                ?: resumablePositionMs(mediaRepository.getVideoState(uri.toString())?.position, null)
                ?: C.TIME_UNSET
            ensureActive()
            withContext(Dispatchers.Main) {
                mediaController?.run {
                    setMediaItems(mediaItems, startIndex, startPositionMs)
                    playWhenReady = viewModel.state.value.playWhenReady
                    prepare()
                }
            }
            return@withContext
        }

        val mediaContentUri = getMediaContentUri(uri)
        val restoredQueue = playerApi.getPlaylist().takeIf { it.isNotEmpty() }
        val folderVideos =
            if (restoredQueue == null) mediaContentUri?.let { viewModel.getPlaylistFromUri(it) } else null
        val playlist = restoredQueue
            ?: mediaContentUri?.let { mediaUri ->
                folderVideos.orEmpty()
                    .map { it.uriString }
                    .toMutableList()
                    .apply {
                        if (!contains(mediaUri.toString())) {
                            add(index = 0, element = mediaUri.toString())
                        }
                    }
            } ?: listOf(uri.toString())

        val mediaItemIndexToPlay = playlist.indexOfFirst {
            it == (mediaContentUri ?: uri).toString()
        }.takeIf { it >= 0 } ?: 0

        // Every item gets its name, not just the playing one: the portrait swipe shows what is coming next. A
        // restored queue has no folder scan behind it, so a network item is named from the URI it carries.
        val displayNames = folderVideos?.associate { it.uriString to it.displayName }.orEmpty()

        // Resume points travel with the queue so switching to a neighbour keeps its own saved position too.
        // The requested item may be a network URI the folder scan never saw, so fall back to its stored state.
        val currentUriString = (mediaContentUri ?: uri).toString()
        val savedPositions = folderVideos.orEmpty()
            .mapNotNull { video -> video.resumePositionMs?.let { video.uriString to it } }
            .toMap()
        val startPositionMs = playerApi.position?.toLong()
            ?: savedPositions[currentUriString]
            ?: resumablePositionMs(mediaRepository.getVideoState(currentUriString)?.position, null)

        val mediaItems = playlist.mapIndexed { index, uri ->
            MediaItem.Builder().apply {
                setUri(uri)
                setMediaId(uri)
                setMediaMetadata(
                    MediaMetadata.Builder().apply {
                        setTitle(
                            if (index == mediaItemIndexToPlay) {
                                playerApi.title
                            } else {
                                displayNames[uri] ?: playlistUriDisplayName(uri)
                            },
                        )
                        val positionMs = if (index == mediaItemIndexToPlay) {
                            startPositionMs
                        } else {
                            savedPositions[uri]
                        }
                        if (positionMs != null) {
                            setExtras(positionMs = positionMs)
                        }
                    }.build(),
                )
                if (index == mediaItemIndexToPlay) {
                    val apiSubs = playerApi.getSubs().map { subtitle ->
                        uriToSubtitleConfiguration(
                            uri = subtitle.uri,
                            subtitleEncoding = playerPreferences.subtitleTextEncoding,
                            isSelected = subtitle.isSelected,
                        )
                    }
                    setSubtitleConfigurations(apiSubs)
                }
            }.build()
        }

        withContext(Dispatchers.Main) {
            mediaController?.run {
                setMediaItems(mediaItems, mediaItemIndexToPlay, startPositionMs ?: C.TIME_UNSET)
                playWhenReady = viewModel.state.value.playWhenReady
                prepare()
            }
        }
    }

    private fun Intent.playlistIdOrNull(): Long? = getLongExtra(
        PlaylistPlaybackContract.EXTRA_PLAYLIST_ID,
        Long.MIN_VALUE,
    ).takeUnless { it == Long.MIN_VALUE }

    override fun finish() {
        if (playerApi.shouldReturnResult) {
            val result = playerApi.getResult(
                isPlaybackFinished = isPlaybackFinished,
                duration = mediaController?.duration ?: C.TIME_UNSET,
                position = mediaController?.currentPosition ?: C.TIME_UNSET,
            )
            setResult(RESULT_OK, result)
        }
        super.finish()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.data != null) {
            setIntent(intent)
            isIntentNew = true
            startPlayback()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("isIntentNew", isIntentNew)
        super.onSaveInstanceState(outState)
    }

    private fun updateKeepScreenOnFlag() {
        if (mediaController?.isPlaying == true) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun finishAndStopPlayerSession() {
        finish()
        mediaController?.stopPlayerSession()
    }

    override fun onWindowAttributesChanged(params: WindowManager.LayoutParams?) {
        super.onWindowAttributesChanged(params)
        for (listener in onWindowAttributesChangedListener) {
            listener.accept(params)
        }
    }

    fun addOnWindowAttributesChangedListener(listener: Consumer<WindowManager.LayoutParams?>) {
        onWindowAttributesChangedListener.add(listener)
    }

    fun removeOnWindowAttributesChangedListener(listener: Consumer<WindowManager.LayoutParams?>) {
        onWindowAttributesChangedListener.remove(listener)
    }

    private companion object {
        /**
         * Time given to the stopped player to let go of the file handle. Deleting an SMB file that is
         * still open fails with a sharing violation, and the release happens on the playback thread
         * after [Player.stop] returns.
         */
        const val RELEASE_GRACE_MS = 250L
    }
}

/**
 * The one question the player asks before a file leaves the server for good. It names the file,
 * because the title on screen is what the user was watching, not necessarily what the row is called.
 */
@Composable
private fun DeleteVideoDialog(
    target: DeleteTarget,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    NextDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(coreUiR.string.player_delete_video_title)) },
        content = {
            Text(
                text = stringResource(
                    if (NetworkUri.isNetworkUri(target.uri)) {
                        coreUiR.string.player_delete_video_message_network
                    } else {
                        coreUiR.string.player_delete_video_message_local
                    },
                    target.name,
                ),
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    text = stringResource(coreUiR.string.delete),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(coreUiR.string.cancel))
            }
        },
    )
}

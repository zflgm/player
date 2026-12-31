package com.zflgm.player.feature.playlist.screens.picker

import com.zflgm.player.core.data.repository.fake.FakeMediaRepository
import com.zflgm.player.core.domain.ObservePlaylistUseCase
import com.zflgm.player.core.media.network.DefaultNetworkDirectoryScanner
import com.zflgm.player.core.media.network.NetworkClientFactory
import com.zflgm.player.core.media.network.NetworkConnectionResolver
import com.zflgm.player.core.media.network.NetworkUri
import com.zflgm.player.core.media.network.datasource.NetworkSessions
import com.zflgm.player.core.model.NetworkConnection
import com.zflgm.player.core.model.NetworkFile
import com.zflgm.player.core.model.NetworkProtocol
import com.zflgm.player.core.model.PlaylistItemRecord
import com.zflgm.player.core.model.PlaylistRecord
import com.zflgm.player.core.model.PlaylistType
import com.zflgm.player.core.model.Video
import com.zflgm.player.core.ui.R
import com.zflgm.player.feature.playlist.FakeNetworkClient
import com.zflgm.player.feature.playlist.FakeNetworkConnectionRepository
import com.zflgm.player.feature.playlist.FakePlaylistRepository
import com.zflgm.player.feature.playlist.FakeSystemService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class PlaylistPickerViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private lateinit var repository: FakePlaylistRepository
    private lateinit var mediaRepository: FakeMediaRepository
    private lateinit var systemService: FakeSystemService

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        repository = FakePlaylistRepository()
        mediaRepository = FakeMediaRepository()
        systemService = FakeSystemService()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun createUsesDefaultNameWhenOnlyLocalVideosAreSelected() = runTest(dispatcher) {
        val first = "file:///video/first.mp4"
        val second = "file:///video/second.mp4"
        mediaRepository.videos += listOf(libraryVideo(first), libraryVideo(second))
        mediaRepository.notifyMediaChanged()
        var createdId: Long? = null
        val viewModel = viewModel(onCreated = { createdId = it })
        runCurrent()

        viewModel.onAction(PlaylistPickerUiAction.OnToggleLocalVideo(first))
        viewModel.onAction(PlaylistPickerUiAction.OnToggleLocalVideo(second))
        viewModel.onAction(PlaylistPickerUiAction.OnConfirm)
        advanceUntilIdle()

        val defaultName = systemService.getString(R.string.picker_default_name)
        assertEquals(listOf(defaultName to listOf(first, second)), repository.createCalls)
        assertEquals(repository.createdId, createdId)
    }

    @Test
    fun openingANetworkFolderUsesItsNameForTheNewPlaylist() = runTest(dispatcher) {
        val connection = networkConnection()
        val client = FakeNetworkClient(
            mapOf(
                "" to listOf(NetworkFile("Series", "Series", isDirectory = true)),
                "Series" to listOf(
                    NetworkFile("Episode.mp4", "Series/Episode.mp4", isDirectory = false),
                ),
            ),
        )
        var createdId: Long? = null
        val viewModel = viewModel(
            onCreated = { createdId = it },
            connection = connection,
            client = client,
        )
        runCurrent()

        viewModel.onAction(PlaylistPickerUiAction.OnOpenConnection(connection))
        advanceUntilIdle()
        viewModel.onAction(
            PlaylistPickerUiAction.OnOpenFolder(
                NetworkFile("Series", "Series", isDirectory = true),
            ),
        )
        advanceUntilIdle()

        assertEquals("Series", viewModel.state.value.playlistName)
        val episodeUri = NetworkUri.build(connection, "Series/Episode.mp4").toString()
        viewModel.onAction(PlaylistPickerUiAction.OnToggleNetworkFile(episodeUri))
        viewModel.onAction(PlaylistPickerUiAction.OnConfirm)
        advanceUntilIdle()

        assertEquals(listOf("Series" to listOf(episodeUri)), repository.createCalls)
        assertEquals(repository.createdId, createdId)
    }

    @Test
    fun addModeSkipsItemsAlreadyInThePlaylistAndAddsTheRest() = runTest(dispatcher) {
        val existing = "file:///video/existing.mp4"
        val fresh = "file:///video/fresh.mp4"
        repository.playlist.value = PlaylistRecord(
            id = 7,
            name = "17",
            type = PlaylistType.LOCAL,
            source = null,
            items = listOf(PlaylistItemRecord(position = 0, uri = existing, title = "existing")),
            lastRefreshedAt = null,
        )
        mediaRepository.videos += listOf(libraryVideo(existing), libraryVideo(fresh))
        mediaRepository.notifyMediaChanged()
        var added = false
        val viewModel = viewModel(playlistId = 7, playlistName = "17", onAdded = { added = true })
        runCurrent()

        assertEquals(setOf(existing), viewModel.state.value.existingUris)
        viewModel.onAction(PlaylistPickerUiAction.OnToggleLocalVideo(existing))
        assertTrue(viewModel.state.value.selection.isEmpty())
        viewModel.onAction(PlaylistPickerUiAction.OnToggleLocalVideo(fresh))
        assertEquals(setOf(fresh), viewModel.state.value.selection)
        viewModel.onAction(PlaylistPickerUiAction.OnConfirm)
        advanceUntilIdle()

        assertEquals(listOf(7L to listOf(fresh)), repository.videoAdds)
        assertTrue(added)
    }

    @Test
    fun clearSelectionDropsPendingFolderBatchesToo() = runTest(dispatcher) {
        val first = "file:///video/first.mp4"
        mediaRepository.videos += libraryVideo(first)
        mediaRepository.notifyMediaChanged()
        val viewModel = viewModel()
        runCurrent()

        viewModel.onAction(PlaylistPickerUiAction.OnToggleLocalVideo(first))
        viewModel.onAction(PlaylistPickerUiAction.OnClearSelection)

        assertTrue(viewModel.state.value.selection.isEmpty())
        assertTrue(viewModel.state.value.pendingFolders.isEmpty())
    }


    @Test
    fun folderWithEveryFileAlreadyInPlaylistShowsAsAlreadyAdded() = runTest(dispatcher) {
        val connection = networkConnection()
        repository.playlist.value = PlaylistRecord(
            id = 7,
            name = "Series",
            type = PlaylistType.NETWORK,
            source = null,
            items = listOf(
                PlaylistItemRecord(
                    position = 0,
                    uri = NetworkUri.build(connection, "Series/Episode.mp4").toString(),
                    title = "Episode",
                ),
                PlaylistItemRecord(
                    position = 1,
                    uri = NetworkUri.build(connection, "Series/Extra.mp4").toString(),
                    title = "Extra",
                ),
            ),
            lastRefreshedAt = null,
        )
        val client = FakeNetworkClient(
            mapOf(
                "" to listOf(NetworkFile("Series", "Series", isDirectory = true)),
                "Series" to listOf(
                    NetworkFile("Episode.mp4", "Series/Episode.mp4", isDirectory = false),
                    NetworkFile("Extra.mp4", "Series/Extra.mp4", isDirectory = false),
                ),
            ),
        )
        val viewModel = viewModel(
            playlistId = 7,
            playlistName = "Series",
            connection = connection,
            client = client,
        )
        runCurrent()

        viewModel.onAction(PlaylistPickerUiAction.OnOpenConnection(connection))
        advanceUntilIdle()

        assertEquals(setOf("Series"), viewModel.state.value.browse?.alreadyAddedFolders)
    }

    @Test
    fun broadRecursiveSourceDoesNotMarkAFolderWithMissingFiles() = runTest(dispatcher) {
        val connection = networkConnection()
        repository.playlist.value = PlaylistRecord(
            id = 7,
            name = "Series",
            type = PlaylistType.NETWORK,
            source = null,
            items = listOf(
                PlaylistItemRecord(
                    position = 0,
                    uri = NetworkUri.build(connection, "Series/Episode.mp4").toString(),
                    title = "Episode",
                ),
            ),
            lastRefreshedAt = null,
        )
        repository.networkSources[7] = mutableListOf(
            NetworkUri.snapshotSource(connection, "", recursive = true),
        )
        val client = FakeNetworkClient(
            mapOf(
                "" to listOf(NetworkFile("Series", "Series", isDirectory = true)),
                "Series" to listOf(
                    NetworkFile("Episode.mp4", "Series/Episode.mp4", isDirectory = false),
                    NetworkFile("Missing.mp4", "Series/Missing.mp4", isDirectory = false),
                ),
            ),
        )
        val viewModel = viewModel(
            playlistId = 7,
            playlistName = "Series",
            connection = connection,
            client = client,
        )
        runCurrent()

        viewModel.onAction(PlaylistPickerUiAction.OnOpenConnection(connection))
        advanceUntilIdle()

        assertTrue(viewModel.state.value.browse?.alreadyAddedFolders.orEmpty().isEmpty())
    }

    @Test
    fun folderWhoseFilesAreAllAlreadyAddedIsMarkedWhenGoingBackUp() = runTest(dispatcher) {
        val connection = networkConnection()
        repository.playlist.value = PlaylistRecord(
            id = 7,
            name = "Series",
            type = PlaylistType.NETWORK,
            source = null,
            items = listOf(
                PlaylistItemRecord(
                    position = 0,
                    uri = NetworkUri.build(connection, "Series/Episode.mp4").toString(),
                    title = "Episode",
                ),
            ),
            lastRefreshedAt = null,
        )
        val client = FakeNetworkClient(
            mapOf(
                "" to listOf(NetworkFile("Series", "Series", isDirectory = true)),
                "Series" to listOf(
                    NetworkFile("Episode.mp4", "Series/Episode.mp4", isDirectory = false),
                ),
            ),
        )
        val viewModel = viewModel(
            playlistId = 7,
            playlistName = "Series",
            connection = connection,
            client = client,
        )
        runCurrent()

        viewModel.onAction(PlaylistPickerUiAction.OnOpenConnection(connection))
        advanceUntilIdle()
        viewModel.onAction(
            PlaylistPickerUiAction.OnOpenFolder(
                NetworkFile("Series", "Series", isDirectory = true),
            ),
        )
        advanceUntilIdle()
        viewModel.onAction(PlaylistPickerUiAction.OnBrowseUp)
        advanceUntilIdle()

        assertEquals(setOf("Series"), viewModel.state.value.browse?.alreadyAddedFolders)
    }

    private fun networkConnection() = NetworkConnection(
        id = 3,
        name = "NAS",
        protocol = NetworkProtocol.SMB,
        host = "nas",
        path = "Media",
    )

    private fun viewModel(
        playlistId: Long? = null,
        playlistName: String? = null,
        onCreated: (Long) -> Unit = {},
        onAdded: () -> Unit = {},
        connection: NetworkConnection? = null,
        client: FakeNetworkClient = FakeNetworkClient(emptyMap()),
    ): PlaylistPickerViewModel {
        val clientFactory = NetworkClientFactory { client }
        return PlaylistPickerViewModel(
            observePlaylist = ObservePlaylistUseCase(repository, mediaRepository),
            playlistRepository = repository,
            mediaRepository = mediaRepository,
            networkConnectionRepository = FakeNetworkConnectionRepository(listOfNotNull(connection)),
            networkSessions = NetworkSessions(
                resolver = NetworkConnectionResolver { connection },
                clientFactory = clientFactory,
            ),
            directoryScanner = DefaultNetworkDirectoryScanner(),
            systemService = systemService,
            input = PlaylistPickerViewModel.Input(playlistId = playlistId, playlistName = playlistName),
            output = PlaylistPickerViewModel.Output(
                navigateUp = {},
                onCreated = onCreated,
                onAdded = onAdded,
            ),
        )
    }

    private fun libraryVideo(uri: String) = Video(
        id = uri.hashCode().toLong(),
        path = uri.removePrefix("file:///"),
        duration = 1_000,
        uriString = uri,
        nameWithExtension = uri.substringAfterLast('/'),
        width = 1920,
        height = 1080,
        size = 1_000,
    )
}

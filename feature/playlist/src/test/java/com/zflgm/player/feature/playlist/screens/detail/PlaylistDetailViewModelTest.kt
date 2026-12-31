package com.zflgm.player.feature.playlist.screens.detail

import android.content.Context
import android.net.Uri
import com.zflgm.player.core.data.playlist.M3UParser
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
import com.zflgm.player.core.model.PlaylistItemSortMode
import com.zflgm.player.core.model.PlaylistRecord
import com.zflgm.player.core.model.PlaylistSummary
import com.zflgm.player.core.model.PlaylistSnapshotDiff
import com.zflgm.player.core.model.PlaylistType
import com.zflgm.player.core.model.Video
import com.zflgm.player.core.ui.R
import com.zflgm.player.core.ui.base.DataState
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class PlaylistDetailViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var repository: FakePlaylistRepository
    private lateinit var systemService: FakeSystemService
    private lateinit var mediaRepository: FakeMediaRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        context = RuntimeEnvironment.getApplication()
        repository = FakePlaylistRepository()
        systemService = FakeSystemService()
        mediaRepository = FakeMediaRepository()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun fileRefreshReplacesItemsAndPreservesSavedName() = runTest(dispatcher) {
        val sourceFile = kotlin.io.path.createTempFile(suffix = ".m3u").toFile()
        sourceFile.writeText("#PLAYLIST:New source name\nhttps://media.example/new")
        repository.playlist.value = linkedRecord(Uri.fromFile(sourceFile).toString())
        val viewModel = viewModel()
        try {
            runCurrent()
            viewModel.onAction(PlaylistDetailUiAction.Refresh)
            advanceUntilIdle()

            assertEquals(
                listOf("https://media.example/new"),
                repository.replacementCalls.single().second.map { it.uri },
            )
            val playlist = (viewModel.state.value.playlistDataState as DataState.Success).value
            assertEquals("Saved name", playlist?.name)
            assertFalse(viewModel.state.value.isRefreshing)
            assertEquals(1, systemService.toasts.size)
        } finally {
            sourceFile.delete()
        }
    }

    @Test
    fun failedRefreshKeepsCachedItemsAndSkipsReplacement() = runTest(dispatcher) {
        repository.playlist.value = linkedRecord("file:///missing/list.m3u")
        val viewModel = viewModel()
        runCurrent()

        viewModel.onAction(PlaylistDetailUiAction.Refresh)
        advanceUntilIdle()

        val playlist = (viewModel.state.value.playlistDataState as DataState.Success).value
        assertEquals(listOf("https://media.example/cached"), playlist?.items?.map { it.uri })
        assertTrue(repository.replacementCalls.isEmpty())
        assertFalse(viewModel.state.value.isRefreshing)
        assertEquals(1, systemService.toasts.size)
    }

    @Test
    fun localRefreshIsIgnored() = runTest(dispatcher) {
        repository.playlist.value = linkedRecord(source = null).copy(type = PlaylistType.LOCAL)
        val viewModel = viewModel()
        runCurrent()

        viewModel.onAction(PlaylistDetailUiAction.Refresh)
        advanceUntilIdle()

        assertTrue(repository.replacementCalls.isEmpty())
        assertTrue(systemService.toasts.isEmpty())
    }

    @Test
    fun networkAddSheetListsVideoFilesAlongsideFolders() = runTest(dispatcher) {
        val connection = snapshotConnection()
        val client = FakeNetworkClient(
            filesByPath = mapOf(
                "" to listOf(
                    NetworkFile("Series", "Series", isDirectory = true),
                    NetworkFile("Clip.mp4", "Clip.mp4", isDirectory = false),
                    NetworkFile("notes.txt", "notes.txt", isDirectory = false),
                ),
            ),
        )
        val viewModel = viewModel(connection = connection, client = client)
        runCurrent()

        viewModel.onAction(PlaylistDetailUiAction.OnShowAddSheet)
        viewModel.onAction(PlaylistDetailUiAction.OnAddTabChange(AddSheetTab.NETWORK))
        viewModel.onAction(PlaylistDetailUiAction.OnOpenAddConnection(connection))
        advanceUntilIdle()

        val browse = viewModel.state.value.addBrowse ?: error("Browse state missing")
        assertEquals(listOf("Series"), browse.folders.map { it.name })
        assertEquals(listOf("Clip.mp4"), browse.files.map { it.name })
    }

    @Test
    fun addSheetOpensOnLocalTabAndAllowsSwitchingEitherWay() = runTest(dispatcher) {
        val viewModel = viewModel(connection = snapshotConnection())
        runCurrent()

        viewModel.onAction(PlaylistDetailUiAction.OnShowAddSheet)
        assertEquals(AddSheetTab.LOCAL, viewModel.state.value.addTab)

        viewModel.onAction(PlaylistDetailUiAction.OnAddTabChange(AddSheetTab.NETWORK))
        assertEquals(AddSheetTab.NETWORK, viewModel.state.value.addTab)

        viewModel.onAction(PlaylistDetailUiAction.OnAddTabChange(AddSheetTab.LOCAL))
        assertEquals(AddSheetTab.LOCAL, viewModel.state.value.addTab)

        viewModel.onAction(PlaylistDetailUiAction.OnAddTabChange(AddSheetTab.NETWORK))
        viewModel.onAction(PlaylistDetailUiAction.OnDismissAddSheet)
        viewModel.onAction(PlaylistDetailUiAction.OnShowAddSheet)
        assertEquals(AddSheetTab.LOCAL, viewModel.state.value.addTab)
    }

    @Test
    fun addSheetSkipsVideosAlreadyInThePlaylist() = runTest(dispatcher) {
        val existing = "content://media/external/video/1"
        val fresh = "content://media/external/video/2"
        repository.playlist.value = PlaylistRecord(
            id = 7,
            name = "Local list",
            type = PlaylistType.LOCAL,
            source = null,
            items = listOf(PlaylistItemRecord(position = 0, uri = existing)),
            lastRefreshedAt = null,
        )
        mediaRepository.videos += listOf(libraryVideo(existing), libraryVideo(fresh))
        val viewModel = viewModel()
        runCurrent()

        viewModel.onAction(PlaylistDetailUiAction.OnShowAddSheet)
        viewModel.onAction(PlaylistDetailUiAction.OnToggleAddVideo(existing))
        viewModel.onAction(PlaylistDetailUiAction.OnToggleAddVideo(fresh))
        viewModel.onAction(PlaylistDetailUiAction.OnConfirmAddLocal)
        advanceUntilIdle()

        assertEquals(listOf(fresh), repository.videoAdds.single().second)
    }

    @Test
    fun undoRestoresDeletedRowsAndTheirOrder() = runTest(dispatcher) {
        val connection = snapshotConnection()
        val first = "smb://nas/Media/Series/A.mp4?cid=3"
        val second = "smb://nas/Media/Series/B.mp4?cid=3"
        repository.playlist.value = PlaylistRecord(
            id = 7,
            name = "Series",
            type = PlaylistType.NETWORK,
            source = NetworkUri.snapshotSource(connection, "Series", false),
            items = listOf(
                PlaylistItemRecord(position = 0, uri = first),
                PlaylistItemRecord(position = 1, uri = second),
            ),
            lastRefreshedAt = null,
        )
        val viewModel = viewModel(connection = connection)
        runCurrent()

        viewModel.onAction(PlaylistDetailUiAction.OnToggleManageMode)
        viewModel.onAction(PlaylistDetailUiAction.OnToggleSelectedItem(first))
        viewModel.onAction(PlaylistDetailUiAction.OnDeleteSelected)
        advanceUntilIdle()
        viewModel.onAction(PlaylistDetailUiAction.OnUndo)
        advanceUntilIdle()

        assertEquals(listOf(first), repository.videoAdds.single().second)
        assertEquals(listOf(first, second), repository.orderReplacements.last())
    }

    @Test
    fun undoRestoresThePreviousOrderAfterDragSort() = runTest(dispatcher) {
        val connection = snapshotConnection()
        val first = "smb://nas/Media/Series/A.mp4?cid=3"
        val second = "smb://nas/Media/Series/B.mp4?cid=3"
        repository.playlist.value = PlaylistRecord(
            id = 7,
            name = "Series",
            type = PlaylistType.NETWORK,
            source = NetworkUri.snapshotSource(connection, "Series", false),
            items = listOf(
                PlaylistItemRecord(position = 0, uri = first),
                PlaylistItemRecord(position = 1, uri = second),
            ),
            lastRefreshedAt = null,
        )
        val viewModel = viewModel(connection = connection)
        runCurrent()

        viewModel.onAction(PlaylistDetailUiAction.ReplaceOrder(listOf(second, first)))
        advanceUntilIdle()
        viewModel.onAction(PlaylistDetailUiAction.OnUndo)
        advanceUntilIdle()

        assertEquals(listOf(listOf(second, first), listOf(first, second)), repository.orderReplacements)
    }

    @Test
    fun exportM3UIncludesHeaderMetadataAndEveryUri() = runTest(dispatcher) {
        var exported: Pair<String, String>? = null
        val connection = snapshotConnection()
        repository.playlist.value = snapshotRecord(NetworkUri.snapshotSource(connection, "Series", false))
        val viewModel = viewModel(connection = connection)
        // Output is a mutable injected var on the ViewModel.
        viewModel.output = PlaylistDetailViewModel.Output(
            navigateUp = {},
            playPlaylist = { _, _ -> },
            exportPlaylist = { name, content -> exported = name to content },
        )
        runCurrent()

        viewModel.onAction(PlaylistDetailUiAction.ExportM3U)

        assertEquals("Series snapshot", exported?.first)
        val lines = exported?.second.orEmpty().lines()
        assertEquals("#EXTM3U", lines.first())
        assertTrue(lines.contains("#PLAYLIST:Series snapshot"))
        assertTrue(lines.contains("smb://nas/Media/Series/Deleted.mp4?cid=3"))
        assertTrue(lines.contains("smb://nas/Media/Series/Second.mp4?cid=3"))
    }

    @Test
    fun manageModeDeletesTheSelectedRowsInOneBatch() = runTest(dispatcher) {
        val connection = snapshotConnection()
        repository.playlist.value = snapshotRecord(NetworkUri.snapshotSource(connection, "Series", false))
        val viewModel = viewModel(connection = connection)
        runCurrent()

        viewModel.onAction(PlaylistDetailUiAction.OnToggleManageMode)
        viewModel.onAction(PlaylistDetailUiAction.OnToggleSelectedItem("smb://nas/Media/Series/Deleted.mp4?cid=3"))
        viewModel.onAction(PlaylistDetailUiAction.OnDeleteSelected)
        advanceUntilIdle()

        assertEquals(1, repository.removedVideoBatches.size)
        assertEquals(7L, repository.removedVideoBatches.single().first)
        assertEquals(
            listOf("smb://nas/Media/Series/Deleted.mp4?cid=3"),
            repository.removedVideoBatches.single().second,
        )
        assertEquals(false, viewModel.state.value.isManaging)
    }

    @Test
    fun networkRefreshReScansTheSnapshotFolderAndReportsTheDiff() = runTest(dispatcher) {
        val connection = snapshotConnection()
        val source = NetworkUri.snapshotSource(connection, "Media/Series", recursive = false)
        repository.playlist.value = snapshotRecord(source)
        repository.snapshotDiff = PlaylistSnapshotDiff(added = 2, removed = 1)
        val client = FakeNetworkClient(
            filesByPath = mapOf(
                "Media/Series" to listOf(
                    NetworkFile("b.mkv", "Media/Series/b.mkv", isDirectory = false),
                    NetworkFile("a.mkv", "Media/Series/a.mkv", isDirectory = false),
                    NetworkFile("Sub", "Media/Series/Sub", isDirectory = true),
                    NetworkFile("notes.txt", "Media/Series/notes.txt", isDirectory = false),
                ),
            ),
        )
        val viewModel = viewModel(connection = connection, client = client)
        runCurrent()

        viewModel.onAction(PlaylistDetailUiAction.Refresh)
        advanceUntilIdle()

        assertEquals(
            listOf(
                7L to listOf(
                    NetworkUri.build(connection, "Media/Series/a.mkv").toString(),
                    NetworkUri.build(connection, "Media/Series/b.mkv").toString(),
                ),
            ),
            repository.snapshotRefreshes.map { it.first to it.second },
        )
        assertTrue(repository.replacementCalls.isEmpty())
        assertEquals(1, client.disconnects)
        assertFalse(viewModel.state.value.isRefreshing)
        assertEquals(
            listOf("string-${R.string.snapshot_refresh_result}".format(2, 1)),
            systemService.toasts,
        )
    }

    @Test
    fun networkRefreshOfAnUnchangedFolderSaysSo() = runTest(dispatcher) {
        val connection = snapshotConnection()
        repository.playlist.value = snapshotRecord(NetworkUri.snapshotSource(connection, "Series", recursive = true))
        val client = FakeNetworkClient(
            filesByPath = mapOf(
                "Series" to listOf(
                    NetworkFile("Episode.mp4", "Series/Episode.mp4", isDirectory = false),
                    NetworkFile("Season 2", "Series/Season 2", isDirectory = true),
                ),
                "Series/Season 2" to listOf(
                    NetworkFile("Finale.mp4", "Series/Season 2/Finale.mp4", isDirectory = false),
                ),
            ),
        )
        val viewModel = viewModel(connection = connection, client = client)
        runCurrent()

        viewModel.onAction(PlaylistDetailUiAction.Refresh)
        advanceUntilIdle()

        assertEquals(
            listOf(
                NetworkUri.build(connection, "Series/Episode.mp4").toString(),
                NetworkUri.build(connection, "Series/Season 2/Finale.mp4").toString(),
            ),
            repository.snapshotRefreshes.single().second,
        )
        assertEquals(
            listOf("string-${R.string.snapshot_refresh_unchanged}"),
            systemService.toasts,
        )
    }

    @Test
    fun networkRefreshReScansEveryLinkedSourceFolder() = runTest(dispatcher) {
        val connection = snapshotConnection()
        val first = NetworkUri.snapshotSource(connection, "Series", recursive = false)
        val second = NetworkUri.snapshotSource(connection, "Movies", recursive = false)
        repository.playlist.value = snapshotRecord(first)
        repository.addNetworkSource(7, second)
        val client = FakeNetworkClient(
            filesByPath = mapOf(
                "Series" to listOf(
                    NetworkFile("Episode.mp4", "Series/Episode.mp4", isDirectory = false),
                ),
                "Movies" to listOf(
                    NetworkFile("Film.mp4", "Movies/Film.mp4", isDirectory = false),
                ),
            ),
        )
        val viewModel = viewModel(connection = connection, client = client)
        runCurrent()

        viewModel.onAction(PlaylistDetailUiAction.Refresh)
        advanceUntilIdle()

        assertEquals(
            listOf(
                NetworkUri.build(connection, "Series/Episode.mp4").toString(),
                NetworkUri.build(connection, "Movies/Film.mp4").toString(),
            ),
            repository.snapshotRefreshes.single().second,
        )
        assertEquals(listOf(first, second), repository.snapshotRefreshes.single().third)
        assertEquals(1, client.disconnects)
    }

    @Test
    fun networkRefreshWithoutItsConnectionSkipsTheScan() = runTest(dispatcher) {
        repository.playlist.value = snapshotRecord("smb://nas/Media/Series?cid=3&subdirs=false")
        val client = FakeNetworkClient(emptyMap())
        val viewModel = viewModel(connection = null, client = client)
        runCurrent()

        viewModel.onAction(PlaylistDetailUiAction.Refresh)
        advanceUntilIdle()

        assertTrue(repository.snapshotRefreshes.isEmpty())
        assertEquals(0, client.disconnects)
        assertEquals(listOf("string-${R.string.snapshot_connection_gone}"), systemService.toasts)
    }

    @Test
    fun nameSortRewritesTheStoredOrderOfALocalPlaylist() = runTest(dispatcher) {
        val titlesByUri = mapOf(
            "file:///video/ep10" to "Episode 10",
            "file:///video/ep2" to "Episode 2",
            "file:///video/ep1" to "Episode 1",
        )
        mediaRepository.videos += titlesByUri.keys.map(::libraryVideo)
        repository.playlist.value = PlaylistRecord(
            id = 7,
            name = "Local list",
            type = PlaylistType.LOCAL,
            source = null,
            items = titlesByUri.entries.mapIndexed { position, entry ->
                PlaylistItemRecord(position = position, uri = entry.key, title = entry.value)
            },
            lastRefreshedAt = null,
        )
        val viewModel = viewModel()
        runCurrent()

        viewModel.onAction(PlaylistDetailUiAction.SortBy(PlaylistSort.NAME_ASCENDING))
        advanceUntilIdle()

        assertEquals(
            listOf("file:///video/ep1", "file:///video/ep2", "file:///video/ep10"),
            repository.orderReplacements.single(),
        )
    }

    @Test
    fun networkSnapshotSortsIntoTheStoredOrderToo() = runTest(dispatcher) {
        repository.playlist.value = snapshotRecord("smb://nas/Media/Series?cid=3&subdirs=false")
        val viewModel = viewModel()
        runCurrent()

        viewModel.onAction(PlaylistDetailUiAction.SortBy(PlaylistSort.NAME_DESCENDING))
        advanceUntilIdle()

        assertEquals(
            listOf(
                "smb://nas/Media/Series/Second.mp4?cid=3",
                "smb://nas/Media/Series/Deleted.mp4?cid=3",
            ),
            repository.orderReplacements.single(),
        )
    }

    @Test
    fun restoreAddedOrderAsksTheRepositoryThatStillKnowsIt() = runTest(dispatcher) {
        repository.playlist.value = snapshotRecord("smb://nas/Media/Series?cid=3&subdirs=false")
        val viewModel = viewModel()
        runCurrent()

        viewModel.onAction(PlaylistDetailUiAction.SortBy(PlaylistSort.INSERTION_ORDER))
        advanceUntilIdle()

        assertEquals(1, repository.insertionOrderRestorations)
        assertTrue(repository.orderReplacements.isEmpty())
    }

    @Test
    fun pickingASortRemembersItForTheMenu() = runTest(dispatcher) {
        repository.playlist.value = snapshotRecord("smb://nas/Media/Series?cid=3&subdirs=false")
        val viewModel = viewModel()
        runCurrent()

        viewModel.onAction(PlaylistDetailUiAction.SortBy(PlaylistSort.NAME_ASCENDING))
        advanceUntilIdle()

        assertEquals(listOf(PlaylistItemSortMode.NAME_ASCENDING), repository.itemSortWrites)
    }

    @Test
    fun draggingRemembersTheOrderAsCustom() = runTest(dispatcher) {
        repository.playlist.value = snapshotRecord("smb://nas/Media/Series?cid=3&subdirs=false")
        val viewModel = viewModel()
        runCurrent()

        viewModel.onAction(
            PlaylistDetailUiAction.ReplaceOrder(
                listOf(
                    "smb://nas/Media/Series/Deleted.mp4?cid=3",
                    "smb://nas/Media/Series/Second.mp4?cid=3",
                ),
            ),
        )
        advanceUntilIdle()

        // The menu has to show "custom" after a hand reorder, not the sort that was there before.
        assertEquals(listOf(PlaylistItemSortMode.CUSTOM), repository.itemSortWrites)
    }

    @Test
    fun linkedM3UPlaylistIgnoresEverySort() = runTest(dispatcher) {
        repository.playlist.value = linkedRecord("https://media.example/list.m3u").copy(
            items = listOf(
                PlaylistItemRecord(position = 0, uri = "https://media.example/z", title = "Z"),
                PlaylistItemRecord(position = 1, uri = "https://media.example/a", title = "A"),
            ),
        )
        val viewModel = viewModel()
        runCurrent()

        viewModel.onAction(PlaylistDetailUiAction.SortBy(PlaylistSort.NAME_ASCENDING))
        advanceUntilIdle()
        viewModel.onAction(PlaylistDetailUiAction.SortBy(PlaylistSort.INSERTION_ORDER))
        advanceUntilIdle()

        assertTrue(repository.orderReplacements.isEmpty())
        assertEquals(0, repository.insertionOrderRestorations)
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

    private fun viewModel(
        connection: NetworkConnection? = snapshotConnection(),
        client: FakeNetworkClient = FakeNetworkClient(emptyMap()),
    ) = PlaylistDetailViewModel(
        observePlaylist = ObservePlaylistUseCase(repository, mediaRepository),
        playlistRepository = repository,
        mediaRepository = mediaRepository,
        m3uParser = M3UParser(context, Dispatchers.Unconfined),
        networkConnectionRepository = FakeNetworkConnectionRepository(listOfNotNull(connection)),
        clientFactory = NetworkClientFactory { client },
        networkSessions = NetworkSessions(
            resolver = NetworkConnectionResolver { connection },
            clientFactory = NetworkClientFactory { client },
        ),
        directoryScanner = DefaultNetworkDirectoryScanner(),
        systemService = systemService,
        input = PlaylistDetailViewModel.Input(7),
        output = PlaylistDetailViewModel.Output(
            navigateUp = {},
            playPlaylist = { _, _ -> },
        ),
    )

    private fun snapshotConnection() = NetworkConnection(
        id = 3,
        name = "NAS",
        protocol = NetworkProtocol.SMB,
        host = "nas",
        path = "Media",
    )

    private fun snapshotRecord(source: String) = PlaylistRecord(
        id = 7,
        name = "Series snapshot",
        type = PlaylistType.NETWORK,
        source = source,
        items = listOf(
            PlaylistItemRecord(
                position = 0,
                uri = "smb://nas/Media/Series/Deleted.mp4?cid=3",
                title = "Deleted",
            ),
            PlaylistItemRecord(
                position = 1,
                uri = "smb://nas/Media/Series/Second.mp4?cid=3",
                title = "Second",
            ),
        ),
        lastRefreshedAt = 123,
    )

    private fun linkedRecord(source: String?) = PlaylistRecord(
        id = 7,
        name = "Saved name",
        type = PlaylistType.M3U_FILE,
        source = source,
        items = listOf(
            PlaylistItemRecord(
                position = 0,
                uri = "https://media.example/cached",
                title = "Cached",
            ),
        ),
        lastRefreshedAt = 123,
    )
}

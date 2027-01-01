package com.zflgm.player.feature.network.screens.browse

import android.content.Context
import android.net.Uri
import androidx.activity.ComponentActivity
import coil3.ImageLoader
import com.zflgm.player.core.common.service.system.SystemService
import com.zflgm.player.core.data.repository.NetworkConnectionRepository
import com.zflgm.player.core.data.repository.PlaylistRepository
import com.zflgm.player.core.data.repository.fake.FakeMediaRepository
import com.zflgm.player.core.data.repository.fake.FakePreferencesRepository
import com.zflgm.player.core.media.network.NetworkClient
import com.zflgm.player.core.media.network.NetworkClientFactory
import com.zflgm.player.core.media.network.NetworkConnectionResolver
import com.zflgm.player.core.media.network.NetworkUri
import com.zflgm.player.core.media.network.datasource.NetworkSessions
import com.zflgm.player.core.media.network.image.NetworkImageRepository
import com.zflgm.player.core.media.network.sftp.HostKeyMismatch
import com.zflgm.player.core.model.M3UPlaylist
import com.zflgm.player.core.model.M3UPlaylistItem
import com.zflgm.player.core.model.NetworkConnection
import com.zflgm.player.core.model.NetworkFile
import com.zflgm.player.core.model.NetworkProtocol
import com.zflgm.player.core.model.PlaylistItemSortMode
import com.zflgm.player.core.model.PlaylistRecord
import com.zflgm.player.core.model.PlaylistSnapshotDiff
import com.zflgm.player.core.model.PlaylistSummary
import com.zflgm.player.core.model.PlaylistType
import com.zflgm.player.core.ui.R
import com.zflgm.player.feature.network.MainDispatcherRule
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NetworkBrowseViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `wrapped host key mismatch retains trusted and presented fingerprints`() =
        runTest(mainDispatcherRule.testDispatcher) {
            val mismatch = HostKeyMismatch("SHA256:trusted", "SHA256:presented")
            val viewModel = viewModel(connectResult = Result.failure(IllegalStateException("SSH failed", mismatch)))

            advanceUntilIdle()

            assertEquals(
                NetworkBrowseError(
                    message = "SSH failed",
                    hostKeyMismatch = NetworkBrowseHostKeyMismatch("SHA256:trusted", "SHA256:presented"),
                ),
                viewModel.state.value.error,
            )
        }

    @Test
    fun `ordinary connection error keeps its message without fingerprint details`() =
        runTest(mainDispatcherRule.testDispatcher) {
            val viewModel = viewModel(connectResult = Result.failure(IllegalStateException("Server unavailable")))

            advanceUntilIdle()

            assertEquals("Server unavailable", viewModel.state.value.error?.message)
            assertNull(viewModel.state.value.error?.hostKeyMismatch)
        }

    @Test
    fun `playing a video queues only folder videos in display order and preserves the selected item`() =
        runTest(mainDispatcherRule.testDispatcher) {
            val first = NetworkFile("a #1.mp4", "/Series/a #1.mp4", false)
            val second = NetworkFile("B.mp4", "/Series/B.mp4", false)
            val folder = NetworkFile("Subfolder", "/Series/Subfolder", true)
            val requests = mutableListOf<Pair<List<Uri>, Uri>>()
            val viewModel = viewModel(
                files = listOf(
                    second,
                    folder,
                    NetworkFile("Notes.txt", "/Series/Notes.txt", false),
                    NetworkFile("Cover.JPG", "/Series/Cover.JPG", false),
                    first,
                ),
                path = "/Series",
                onPlayVideos = { uris, startUri -> requests.add(uris to startUri) },
            )
            advanceUntilIdle()

            viewModel.onAction(NetworkBrowseAction.PlayVideo(second))
            viewModel.onAction(NetworkBrowseAction.PlayVideo(folder))
            viewModel.onAction(NetworkBrowseAction.PlayVideo(NetworkFile("Missing.mp4", "/Series/Missing.mp4", false)))

            val queue = listOf(first, second).map { NetworkUri.build(connection(), it.path) }
            assertEquals(listOf(queue to queue[1]), requests)
        }

    @Test
    fun `mixed folder lists folders first then natural media names and excludes other files`() =
        runTest(mainDispatcherRule.testDispatcher) {
            val viewModel = viewModel(
                files = listOf(
                    NetworkFile("clip 10.mp4", "/Photos/clip 10.mp4", false),
                    NetworkFile("clip 2.mp4", "/Photos/clip 2.mp4", false),
                    NetworkFile("readme.txt", "/Photos/readme.txt", false),
                    NetworkFile("IMG 10.jpg", "/Photos/IMG 10.jpg", false),
                    NetworkFile("IMG 2.PNG", "/Photos/IMG 2.PNG", false),
                    NetworkFile("Subfolder", "/Photos/Subfolder", true),
                ),
                path = "/Photos",
            )
            advanceUntilIdle()

            assertEquals(
                listOf("Subfolder", "clip 2.mp4", "clip 10.mp4", "IMG 2.PNG", "IMG 10.jpg"),
                viewModel.state.value.files.map { it.name },
            )
        }

    @Test
    fun `filters keep folders and narrow media to videos or images`() =
        runTest(mainDispatcherRule.testDispatcher) {
            val viewModel = viewModel(
                files = listOf(
                    NetworkFile("Subfolder", "/Photos/Subfolder", true),
                    NetworkFile("clip.mp4", "/Photos/clip.mp4", false),
                    NetworkFile("photo.jpg", "/Photos/photo.jpg", false),
                    NetworkFile("photo2.webp", "/Photos/photo2.webp", false),
                ),
                path = "/Photos",
            )
            advanceUntilIdle()

            viewModel.onAction(NetworkBrowseAction.SetFilter(NetworkBrowseFilter.VIDEOS))
            assertEquals(
                listOf("Subfolder", "clip.mp4"),
                filterNetworkFiles(viewModel.state.value.files, viewModel.state.value.filter).map { it.name },
            )

            viewModel.onAction(NetworkBrowseAction.SetFilter(NetworkBrowseFilter.IMAGES))
            assertEquals(
                listOf("Subfolder", "photo.jpg", "photo2.webp"),
                filterNetworkFiles(viewModel.state.value.files, viewModel.state.value.filter).map { it.name },
            )
        }

    @Test
    fun `opening an image is a read-only preview and writes nothing to playlists`() =
        runTest(mainDispatcherRule.testDispatcher) {
            val opened = mutableListOf<Triple<Long, String, String>>()
            val image = NetworkFile("photo.jpg", "/Photos/2026/photo.jpg", false)
            val playlists = FakePlaylistRepository()
            val viewModel = viewModel(
                files = listOf(image, NetworkFile("clip.mp4", "/Photos/2026/clip.mp4", false)),
                path = "/Photos/2026",
                playlistRepository = playlists,
                onOpenImage = { connectionId, folderPath, filePath ->
                    opened += Triple(connectionId, folderPath, filePath)
                },
            )
            advanceUntilIdle()

            viewModel.onAction(NetworkBrowseAction.OpenImage(image))
            viewModel.onAction(NetworkBrowseAction.OpenImage(NetworkFile("clip.mp4", "/Photos/2026/clip.mp4", false)))
            advanceUntilIdle()

            assertEquals(listOf(Triple(7L, "/Photos/2026", "/Photos/2026/photo.jpg")), opened)
            assertTrue(playlists.mutations.isEmpty())
        }

    @Test
    fun `selection supports folders long press and select all limited to the visible filter`() =
        runTest(mainDispatcherRule.testDispatcher) {
            val folder = NetworkFile("Subfolder", "/Photos/Subfolder", true)
            val clip = NetworkFile("clip.mp4", "/Photos/clip.mp4", false)
            val photo = NetworkFile("photo.jpg", "/Photos/photo.jpg", false)
            val viewModel = viewModel(files = listOf(folder, clip, photo), path = "/Photos")
            advanceUntilIdle()

            viewModel.onAction(NetworkBrowseAction.LongPressFile(clip))
            assertTrue(viewModel.state.value.isSelectionMode)
            assertEquals(setOf(clip.path), viewModel.state.value.selectedPaths)

            viewModel.onAction(NetworkBrowseAction.SetFilter(NetworkBrowseFilter.IMAGES))
            assertEquals(emptySet<String>(), viewModel.state.value.selectedPaths)

            viewModel.onAction(NetworkBrowseAction.SelectAllFiles)
            assertEquals(setOf(folder.path, photo.path), viewModel.state.value.selectedPaths)

            viewModel.onAction(NetworkBrowseAction.SelectAllFiles)
            assertEquals(emptySet<String>(), viewModel.state.value.selectedPaths)

            viewModel.onAction(NetworkBrowseAction.ToggleFileSelection(folder))
            assertEquals(setOf(folder.path), viewModel.state.value.selectedPaths)

            viewModel.onAction(NetworkBrowseAction.ExitSelectionMode)
            assertFalse(viewModel.state.value.isSelectionMode)
            assertTrue(viewModel.state.value.selectedPaths.isEmpty())
        }

    @Test
    fun `deleting files and folders removes nas paths and syncs playlists then refreshes`() =
        runTest(mainDispatcherRule.testDispatcher) {
            val folder = NetworkFile("Old", "/Root/Old", true)
            val clip = NetworkFile("clip.mp4", "/Root/clip.mp4", false)
            val photo = NetworkFile("photo.jpg", "/Root/photo.jpg", false)
            val kind = NetworkFile("Subfolder", "/Root/Subfolder", true)
            val playlists = FakePlaylistRepository()
            val client = FakeNetworkClient(files = listOf(folder, clip, photo, kind))
            val viewModel = viewModel(path = "/Root", client = client, playlistRepository = playlists)
            advanceUntilIdle()

            viewModel.onAction(NetworkBrowseAction.ToggleSelectionMode)
            viewModel.onAction(NetworkBrowseAction.ToggleFileSelection(folder))
            viewModel.onAction(NetworkBrowseAction.ToggleFileSelection(clip))
            viewModel.onAction(NetworkBrowseAction.ShowDeleteConfirm)
            assertEquals(
                NetworkBrowseDialog.DeleteConfirm(listOf(folder, clip)),
                viewModel.state.value.dialog,
            )
            viewModel.onAction(NetworkBrowseAction.ConfirmDelete)
            advanceUntilIdle()

            assertEquals(
                listOf(folder.path to true, clip.path to false),
                client.deleted,
            )
            val folderBase = NetworkUri.build(connection(), folder.path).toString().substringBefore('?')
            val clipUri = NetworkUri.build(connection(), clip.path).toString()
            assertTrue(playlists.mutations.contains("removeItemsUnderUriBase:$folderBase"))
            assertTrue(playlists.mutations.contains("removeVideoEverywhere:$clipUri"))
            assertEquals(listOf("Subfolder", "photo.jpg"), viewModel.state.value.files.map { it.name })
            assertFalse(viewModel.state.value.isSelectionMode)
            assertNull(viewModel.state.value.dialog)
            assertNull(viewModel.state.value.progress)
        }

    @Test
    fun `delete reports partial failures and keeps failed entries on the list`() =
        runTest(mainDispatcherRule.testDispatcher) {
            val first = NetworkFile("a.jpg", "/Root/a.jpg", false)
            val second = NetworkFile("b.jpg", "/Root/b.jpg", false)
            val client = FakeNetworkClient(
                files = listOf(first, second),
                deleteFailures = setOf(second.path),
            )
            val playlists = FakePlaylistRepository()
            val viewModel = viewModel(path = "/Root", client = client, playlistRepository = playlists)
            advanceUntilIdle()

            viewModel.onAction(NetworkBrowseAction.LongPressFile(first))
            viewModel.onAction(NetworkBrowseAction.ToggleFileSelection(second))
            viewModel.onAction(NetworkBrowseAction.ShowDeleteConfirm)
            viewModel.onAction(NetworkBrowseAction.ConfirmDelete)
            advanceUntilIdle()

            assertEquals(listOf(second.name), viewModel.state.value.files.map { it.name })
            assertTrue(playlists.mutations.any { it.startsWith("removeVideoEverywhere:") && it.contains("a.jpg") })
            assertFalse(playlists.mutations.any { it.contains("b.jpg") })
            val report = viewModel.state.value.dialog as NetworkBrowseDialog.OperationReport
            assertEquals(FileOperationType.DELETE, report.type)
            assertEquals(1, report.succeeded)
            assertEquals(listOf(FailedOperationItem("b.jpg", NetworkFileErrorKind.UNKNOWN)), report.failedItems)
        }

    @Test
    fun `rename validates conflicts and rewrites playlist paths`() =
        runTest(mainDispatcherRule.testDispatcher) {
            val clip = NetworkFile("clip.mp4", "/Root/clip.mp4", false)
            val other = NetworkFile("other.mp4", "/Root/other.mp4", false)
            val client = FakeNetworkClient(files = listOf(clip, other))
            val playlists = FakePlaylistRepository()
            val viewModel = viewModel(path = "/Root", client = client, playlistRepository = playlists)
            advanceUntilIdle()

            viewModel.onAction(NetworkBrowseAction.LongPressFile(clip))
            viewModel.onAction(NetworkBrowseAction.ShowRename)
            assertEquals("clip.mp4", (viewModel.state.value.dialog as NetworkBrowseDialog.Rename).name)

            viewModel.onAction(NetworkBrowseAction.UpdateDialogName("other.mp4"))
            viewModel.onAction(NetworkBrowseAction.ConfirmRename)
            assertEquals(
                NameValidationError.CONFLICT,
                (viewModel.state.value.dialog as NetworkBrowseDialog.Rename).error,
            )
            assertTrue(client.renamed.isEmpty())

            viewModel.onAction(NetworkBrowseAction.UpdateDialogName("  "))
            viewModel.onAction(NetworkBrowseAction.ConfirmRename)
            assertEquals(
                NameValidationError.EMPTY,
                (viewModel.state.value.dialog as NetworkBrowseDialog.Rename).error,
            )

            viewModel.onAction(NetworkBrowseAction.UpdateDialogName("a/b.mp4"))
            viewModel.onAction(NetworkBrowseAction.ConfirmRename)
            assertEquals(
                NameValidationError.INVALID,
                (viewModel.state.value.dialog as NetworkBrowseDialog.Rename).error,
            )

            viewModel.onAction(NetworkBrowseAction.UpdateDialogName("renamed.mp4"))
            viewModel.onAction(NetworkBrowseAction.ConfirmRename)
            advanceUntilIdle()

            assertEquals(listOf(Triple("/Root/clip.mp4", "/Root/renamed.mp4", false)), client.renamed)
            val oldBase = NetworkUri.build(connection(), "/Root/clip.mp4").toString().substringBefore('?')
            val newBase = NetworkUri.build(connection(), "/Root/renamed.mp4").toString().substringBefore('?')
            assertTrue(playlists.mutations.contains("rewriteUriBase:$oldBase->$newBase"))
            assertEquals(listOf("other.mp4", "renamed.mp4"), viewModel.state.value.files.map { it.name })
        }

    @Test
    fun `new folder validates the name and creates it in the current directory`() =
        runTest(mainDispatcherRule.testDispatcher) {
            val existing = NetworkFile("photo.jpg", "/Root/photo.jpg", false)
            val client = FakeNetworkClient(files = listOf(existing))
            val viewModel = viewModel(path = "/Root", client = client)
            advanceUntilIdle()

            viewModel.onAction(NetworkBrowseAction.ShowNewFolder)
            viewModel.onAction(NetworkBrowseAction.UpdateDialogName("photo.jpg"))
            viewModel.onAction(NetworkBrowseAction.ConfirmNewFolder)
            assertEquals(
                NameValidationError.CONFLICT,
                (viewModel.state.value.dialog as NetworkBrowseDialog.NewFolder).error,
            )

            viewModel.onAction(NetworkBrowseAction.UpdateDialogName("Trips"))
            viewModel.onAction(NetworkBrowseAction.ConfirmNewFolder)
            advanceUntilIdle()

            assertEquals(listOf("/Root/Trips"), client.createdDirectories)
            assertNull(viewModel.state.value.dialog)
            assertEquals(listOf("Trips", "photo.jpg"), viewModel.state.value.files.map { it.name })
        }

    @Test
    fun `move blocks the source folder itself and moves into a chosen subfolder`() =
        runTest(mainDispatcherRule.testDispatcher) {
            val clip = NetworkFile("clip.mp4", "/Root/clip.mp4", false)
            val dest = NetworkFile("Dest", "/Root/Dest", true)
            val client = FakeNetworkClient(files = listOf(clip, dest))
            val playlists = FakePlaylistRepository()
            val viewModel = viewModel(path = "/Root", client = client, playlistRepository = playlists)
            advanceUntilIdle()

            viewModel.onAction(NetworkBrowseAction.LongPressFile(clip))
            viewModel.onAction(NetworkBrowseAction.ShowMovePicker)
            advanceUntilIdle()
            val initial = viewModel.state.value.dialog as NetworkBrowseDialog.MovePicker
            assertEquals(MoveBlockReason.SAME_FOLDER, initial.blockReason)
            assertEquals("/", viewModel.state.value.browseRoot)

            viewModel.onAction(NetworkBrowseAction.OpenMoveFolder(dest))
            advanceUntilIdle()
            val chosen = viewModel.state.value.dialog as NetworkBrowseDialog.MovePicker
            assertEquals("/Root/Dest", chosen.browsingPath)
            assertNull(chosen.blockReason)

            viewModel.onAction(NetworkBrowseAction.ConfirmMove)
            advanceUntilIdle()

            assertEquals(listOf(Triple("/Root/clip.mp4", "/Root/Dest/clip.mp4", false)), client.renamed)
            val oldBase = NetworkUri.build(connection(), "/Root/clip.mp4").toString().substringBefore('?')
            val newBase = NetworkUri.build(connection(), "/Root/Dest/clip.mp4").toString().substringBefore('?')
            assertTrue(playlists.mutations.contains("rewriteUriBase:$oldBase->$newBase"))
            assertNull(viewModel.state.value.dialog)
            assertFalse(viewModel.state.value.isSelectionMode)
        }

    @Test
    fun `natural comparison and name validation helpers follow file manager rules`() {
        assertTrue(compareNatural("clip 2.mp4", "clip 10.mp4") < 0)
        assertTrue(compareNatural("IMG 002.png", "img 10.png") < 0)
        assertEquals(0, compareNatural("Photo.JPG", "photo.jpg"))
        assertNull(validateItemName("New folder", listOf("Other")))
        assertNull(validateItemName("photo (1).jpg", emptyList()))
        assertNull(validateItemName(".env", emptyList()))
        assertEquals(NameValidationError.EMPTY, validateItemName("  ", emptyList()))
        assertEquals(NameValidationError.INVALID, validateItemName("..", emptyList()))
        assertEquals(NameValidationError.INVALID, validateItemName("a\\b", emptyList()))
        assertEquals(NameValidationError.INVALID, validateItemName("a/b", emptyList()))
        for (forbidden in listOf("a<b", "a>b", "a:b", "a\"b", "a|b", "a?b", "a*b", "a\u0001b", "trailing.")) {
            assertEquals(forbidden, NameValidationError.INVALID, validateItemName(forbidden, emptyList()))
        }
        assertEquals(NameValidationError.RESERVED, validateItemName("CON", emptyList()))
        assertEquals(NameValidationError.RESERVED, validateItemName("con.txt", emptyList()))
        assertEquals(NameValidationError.RESERVED, validateItemName("COM1", emptyList()))
        assertNull(validateItemName("COM10", emptyList()))
        assertEquals(NameValidationError.TOO_LONG, validateItemName("a".repeat(256), emptyList()))
        assertNull(validateItemName("a".repeat(255), emptyList()))
        assertEquals(NameValidationError.CONFLICT, validateItemName("OTHER", listOf("other")))
        assertNull(validateItemName("OTHER", listOf("other"), currentName = "OTHER"))
        assertNull(validateItemName("OTHER", listOf("other"), currentName = "other"))
        assertEquals(NameValidationError.CONFLICT, validateItemName("OTHER", listOf("other", "OTHER")))
        assertEquals("/Root", parentOfPath("/Root/Dest", "/Root"))
        assertNull(parentOfPath("/Root", "/Root"))
        assertNull(parentOfPath("/root", "/Root"))
        assertNull(parentOfPath("/Other", "/Root"))
        assertTrue(isSameOrDescendant("/Root/Dest", "/Root/Dest"))
        assertTrue(isSameOrDescendant("/root/dest", "/Root/Dest"))
        assertTrue(isSameOrDescendant("/Root/Dest/Sub", "/Root/Dest"))
        assertFalse(isSameOrDescendant("/Root/Dest2", "/Root/Dest"))
    }

    @Test
    fun `conflict name generation keeps both safely for files folders and long names`() {
        assertEquals("photo.jpg", uniqueConflictName("photo.jpg", listOf("other.jpg"), false))
        assertEquals(
            "photo (2).jpg",
            uniqueConflictName("photo.jpg", listOf("photo.jpg", "Photo (1).jpg"), false),
        )
        assertEquals("Album (1)", uniqueConflictName("Album", listOf("album"), true))
        assertEquals("My.Folder (1)", uniqueConflictName("My.Folder", listOf("my.folder"), true))
        assertEquals(".env (1)", uniqueConflictName(".env", listOf(".env"), false))
        val longName = "a".repeat(250) + ".jpg"
        val generated = uniqueConflictName(longName, listOf(longName), false)
        assertTrue(generated.length <= MAX_ITEM_NAME_LENGTH)
        assertTrue(generated.endsWith(".jpg"))
        assertTrue(generated.contains(" (1)"))
    }

    @Test
    fun `move block reason rejects moving a folder into itself and reports conflicts separately`() {
        val folder = NetworkFile("A", "/Root/A", true)
        val child = NetworkFile("Sub", "/Root/A/Sub", true)
        assertEquals(
            MoveBlockReason.INTO_SELF,
            moveBlockReason("/Root", listOf(folder), "/Root/A"),
        )
        assertEquals(
            MoveBlockReason.INTO_SELF,
            moveBlockReason("/Root", listOf(folder), "/root/a/sub"),
        )
        assertEquals(
            MoveBlockReason.SAME_FOLDER,
            moveBlockReason("/Root", listOf(folder), "/root"),
        )
        assertNull(moveBlockReason("/Root", listOf(child), "/Root/A"))
        assertNull(moveBlockReason("/Root", listOf(folder), "/Root/Dest"))
        assertEquals(
            listOf("A", "Photo.JPG"),
            conflictingMoveNames(
                listOf(folder, NetworkFile("Photo.JPG", "/Root/Photo.JPG", false), NetworkFile("B", "/Root/B", false)),
                listOf("a", "photo.jpg"),
            ),
        )
    }

    @Test
    fun `drag selection applies range snapshot and ignores stale paths`() =
        runTest(mainDispatcherRule.testDispatcher) {
            val first = NetworkFile("a.jpg", "/Root/a.jpg", false)
            val second = NetworkFile("b.jpg", "/Root/b.jpg", false)
            val third = NetworkFile("c.jpg", "/Root/c.jpg", false)
            val viewModel = viewModel(files = listOf(first, second, third), path = "/Root")
            advanceUntilIdle()

            viewModel.onAction(NetworkBrowseAction.LongPressFile(first))
            viewModel.onAction(
                NetworkBrowseAction.DragSelect(
                    baseSelection = setOf(first.path),
                    rangePaths = listOf(second.path, third.path),
                    select = true,
                ),
            )
            assertEquals(setOf(first.path, second.path, third.path), viewModel.state.value.selectedPaths)

            viewModel.onAction(
                NetworkBrowseAction.DragSelect(
                    baseSelection = setOf(first.path, second.path, third.path),
                    rangePaths = listOf(second.path, third.path, "/Root/ghost.jpg"),
                    select = false,
                ),
            )
            assertEquals(setOf(first.path), viewModel.state.value.selectedPaths)

            viewModel.onAction(NetworkBrowseAction.ExitSelectionMode)
            viewModel.onAction(
                NetworkBrowseAction.DragSelect(
                    baseSelection = emptySet(),
                    rangePaths = listOf(first.path),
                    select = true,
                ),
            )
            assertFalse(viewModel.state.value.isSelectionMode)
            assertTrue(viewModel.state.value.selectedPaths.isEmpty())
        }

    @Test
    fun `moving conflicting files with keep both renames the incoming file`() =
        runTest(mainDispatcherRule.testDispatcher) {
            val clip = NetworkFile("clip.mp4", "/Root/clip.mp4", false)
            val dest = NetworkFile("Dest", "/Root/Dest", true)
            val existingClip = NetworkFile("clip.mp4", "/Root/Dest/clip.mp4", false)
            val existingPhoto = NetworkFile("photo.jpg", "/Root/Dest/photo.jpg", false)
            val client = FakeNetworkClient(files = listOf(clip, dest, existingClip, existingPhoto))
            val playlists = FakePlaylistRepository()
            val systemService = FakeSystemService()
            val viewModel = viewModel(
                path = "/Root",
                client = client,
                playlistRepository = playlists,
                systemService = systemService,
            )
            advanceUntilIdle()

            viewModel.onAction(NetworkBrowseAction.LongPressFile(clip))
            viewModel.onAction(NetworkBrowseAction.ShowMovePicker)
            advanceUntilIdle()
            viewModel.onAction(NetworkBrowseAction.OpenMoveFolder(dest))
            advanceUntilIdle()

            val dialog = viewModel.state.value.dialog as NetworkBrowseDialog.MovePicker
            assertNull(dialog.blockReason)
            assertEquals(listOf("clip.mp4"), dialog.conflictNames)
            assertEquals(MoveConflictStrategy.KEEP_BOTH, dialog.conflictStrategy)

            viewModel.onAction(NetworkBrowseAction.ConfirmMove)
            advanceUntilIdle()

            assertEquals(
                listOf(Triple(clip.path, "/Root/Dest/clip (1).mp4", false)),
                client.renamed,
            )
            val oldBase = NetworkUri.build(connection(), clip.path).toString().substringBefore('?')
            val newBase = NetworkUri.build(connection(), "/Root/Dest/clip (1).mp4").toString().substringBefore('?')
            assertTrue(playlists.mutations.contains("rewriteUriBase:$oldBase->$newBase"))
            assertEquals(
                listOf("clip (1).mp4", "clip.mp4", "photo.jpg"),
                client.listFiles("/Root/Dest").getOrThrow().map { it.name }.sorted(),
            )
            assertNull(viewModel.state.value.dialog)
            assertTrue(systemService.toasts.contains("string-${R.string.browse_move_success}"))
        }

    @Test
    fun `moving conflicting files with skip leaves both source and target untouched`() =
        runTest(mainDispatcherRule.testDispatcher) {
            val clip = NetworkFile("clip.mp4", "/Root/clip.mp4", false)
            val dest = NetworkFile("Dest", "/Root/Dest", true)
            val existingClip = NetworkFile("clip.mp4", "/Root/Dest/clip.mp4", false)
            val client = FakeNetworkClient(files = listOf(clip, dest, existingClip))
            val systemService = FakeSystemService()
            val viewModel = viewModel(path = "/Root", client = client, systemService = systemService)
            advanceUntilIdle()

            viewModel.onAction(NetworkBrowseAction.LongPressFile(clip))
            viewModel.onAction(NetworkBrowseAction.ShowMovePicker)
            advanceUntilIdle()
            viewModel.onAction(NetworkBrowseAction.OpenMoveFolder(dest))
            advanceUntilIdle()
            viewModel.onAction(NetworkBrowseAction.SetMoveConflictStrategy(MoveConflictStrategy.SKIP))
            assertEquals(
                MoveConflictStrategy.SKIP,
                (viewModel.state.value.dialog as NetworkBrowseDialog.MovePicker).conflictStrategy,
            )

            viewModel.onAction(NetworkBrowseAction.ConfirmMove)
            advanceUntilIdle()

            assertTrue(client.renamed.isEmpty())
            assertEquals(listOf("clip.mp4"), client.listFiles("/Root/Dest").getOrThrow().map { it.name })
            assertEquals(listOf("Dest", "clip.mp4"), viewModel.state.value.files.map { it.name })
            assertNull(viewModel.state.value.dialog)
            assertTrue(systemService.toasts.contains("string-${R.string.browse_move_success_skipped}"))
        }

    @Test
    fun `server rename failure is mapped to a localized reason in the dialog`() =
        runTest(mainDispatcherRule.testDispatcher) {
            val clip = NetworkFile("clip.mp4", "/Root/clip.mp4", false)
            val client = FakeNetworkClient(
                files = listOf(clip),
                renameFailures = setOf(clip.path),
                failure = IllegalStateException("STATUS_ACCESS_DENIED while renaming"),
            )
            val viewModel = viewModel(path = "/Root", client = client)
            advanceUntilIdle()

            viewModel.onAction(NetworkBrowseAction.LongPressFile(clip))
            viewModel.onAction(NetworkBrowseAction.ShowRename)
            viewModel.onAction(NetworkBrowseAction.UpdateDialogName("renamed.mp4"))
            viewModel.onAction(NetworkBrowseAction.ConfirmRename)
            advanceUntilIdle()

            val dialog = viewModel.state.value.dialog as NetworkBrowseDialog.Rename
            assertFalse(dialog.isSaving)
            assertNull(dialog.error)
            assertEquals("string-${R.string.browse_error_permission_denied}", dialog.serverError)
        }

    @Test
    fun `server conflict while creating a folder is shown as a name conflict`() =
        runTest(mainDispatcherRule.testDispatcher) {
            val existing = NetworkFile("photo.jpg", "/Root/photo.jpg", false)
            val client = FakeNetworkClient(
                files = listOf(existing),
                createFailures = setOf("/Root/Trips"),
                failure = IllegalStateException("STATUS_OBJECT_NAME_COLLISION"),
            )
            val viewModel = viewModel(path = "/Root", client = client)
            advanceUntilIdle()

            viewModel.onAction(NetworkBrowseAction.ShowNewFolder)
            viewModel.onAction(NetworkBrowseAction.UpdateDialogName("Trips"))
            viewModel.onAction(NetworkBrowseAction.ConfirmNewFolder)
            advanceUntilIdle()

            val dialog = viewModel.state.value.dialog as NetworkBrowseDialog.NewFolder
            assertFalse(dialog.isSaving)
            assertEquals(NameValidationError.CONFLICT, dialog.error)
            assertNull(dialog.serverError)
        }

    @Test
    fun `move failure reports the failed item and friendly reason`() =
        runTest(mainDispatcherRule.testDispatcher) {
            val clip = NetworkFile("clip.mp4", "/Root/clip.mp4", false)
            val dest = NetworkFile("Dest", "/Root/Dest", true)
            val client = FakeNetworkClient(
                files = listOf(clip, dest),
                renameFailures = setOf(clip.path),
                failure = IllegalStateException("550 Permission denied"),
            )
            val viewModel = viewModel(path = "/Root", client = client)
            advanceUntilIdle()

            viewModel.onAction(NetworkBrowseAction.LongPressFile(clip))
            viewModel.onAction(NetworkBrowseAction.ShowMovePicker)
            advanceUntilIdle()
            viewModel.onAction(NetworkBrowseAction.OpenMoveFolder(dest))
            advanceUntilIdle()
            viewModel.onAction(NetworkBrowseAction.ConfirmMove)
            advanceUntilIdle()

            val report = viewModel.state.value.dialog as NetworkBrowseDialog.OperationReport
            assertEquals(FileOperationType.MOVE, report.type)
            assertEquals(0, report.succeeded)
            assertEquals(listOf(FailedOperationItem("clip.mp4", NetworkFileErrorKind.PERMISSION_DENIED)), report.failedItems)
        }

    private fun viewModel(
        conn: NetworkConnection = connection(),
        path: String? = "/",
        files: List<NetworkFile> = emptyList(),
        connectResult: Result<Unit> = Result.success(Unit),
        client: FakeNetworkClient = FakeNetworkClient(files, connectResult),
        playlistRepository: FakePlaylistRepository = FakePlaylistRepository(),
        mediaRepository: FakeMediaRepository = FakeMediaRepository(),
        preferencesRepository: FakePreferencesRepository = FakePreferencesRepository(),
        systemService: SystemService = FakeSystemService(),
        onPlayVideos: (List<Uri>, Uri) -> Unit = { _, _ -> },
        onOpenImage: (Long, String, String) -> Unit = { _, _, _ -> },
        connectionDelayMillis: Long = 0,
    ): NetworkBrowseViewModel {
        val factory = NetworkClientFactory { client }
        val sessions = NetworkSessions(
            resolver = NetworkConnectionResolver { id -> if (id == conn.id) conn else null },
            clientFactory = factory,
        )
        val app = RuntimeEnvironment.getApplication() as Context
        return NetworkBrowseViewModel(
            input = NetworkBrowseViewModel.Input(connectionId = conn.id, path = path),
            output = NetworkBrowseViewModel.Output(
                navigateUp = {},
                playVideos = onPlayVideos,
                openFolder = { _, _ -> },
                openImage = onOpenImage,
            ),
            repository = FakeRepository(conn, connectionDelayMillis),
            networkSessions = sessions,
            playlistRepository = playlistRepository,
            systemService = systemService,
            mediaRepository = mediaRepository,
            preferencesRepository = preferencesRepository,
            context = app,
            imageRepository = NetworkImageRepository(
                directory = File(app.cacheDir, "network-images-test"),
                sessions = sessions,
            ),
            imageLoader = ImageLoader.Builder(app).build(),
        )
    }

    private fun connection() = NetworkConnection(
        id = 7,
        name = "Media server",
        protocol = NetworkProtocol.SFTP,
        host = "sftp.example",
        username = "media",
        hostKeyFingerprint = "SHA256:trusted",
    )
}

private class FakeRepository(
    private val connection: NetworkConnection,
    private val connectionDelayMillis: Long,
) : NetworkConnectionRepository {
    override fun getConnections(): Flow<List<NetworkConnection>> = flowOf(listOf(connection))

    override suspend fun getConnection(id: Long): NetworkConnection {
        delay(connectionDelayMillis)
        return connection
    }

    override suspend fun upsert(connection: NetworkConnection): Long = error("Not used")

    override suspend fun delete(id: Long) = error("Not used")
}

private class FakeNetworkClient(
    private val files: List<NetworkFile> = emptyList(),
    private val connectResult: Result<Unit> = Result.success(Unit),
    private val deleteFailures: Set<String> = emptySet(),
    private val renameFailures: Set<String> = emptySet(),
    private val createFailures: Set<String> = emptySet(),
    private val failure: Throwable = IllegalStateException("Operation denied"),
) : NetworkClient {
    override val rootPath: String = "/"
    private val listings = mutableMapOf<String, MutableList<NetworkFile>>()
    val deleted = mutableListOf<Pair<String, Boolean>>()
    val renamed = mutableListOf<Triple<String, String, Boolean>>()
    val createdDirectories = mutableListOf<String>()

    init {
        files.forEach { put(it) }
    }

    override suspend fun connect(): Result<Unit> = connectResult

    override suspend fun disconnect() = Unit

    override fun isConnected(): Boolean = true

    override suspend fun listFiles(path: String): Result<List<NetworkFile>> =
        Result.success(listings[normalize(path)].orEmpty().toList())

    override suspend fun fileSize(path: String): Long = error("Not used")

    override suspend fun deleteFile(path: String): Result<Unit> = error("Not used")

    override suspend fun deletePath(path: String, isDirectory: Boolean): Result<Unit> {
        if (path in deleteFailures) return Result.failure(failure)
        deleted += path to isDirectory
        listings.values.forEach { list ->
            list.removeAll { it.path == path || (isDirectory && it.path.startsWith("$path/")) }
        }
        return Result.success(Unit)
    }

    override suspend fun createDirectory(path: String): Result<Unit> {
        if (path in createFailures) return Result.failure(failure)
        createdDirectories += path
        put(NetworkFile(path.substringAfterLast('/'), path, true))
        return Result.success(Unit)
    }

    override suspend fun renamePath(sourcePath: String, destinationPath: String, isDirectory: Boolean): Result<Unit> {
        if (sourcePath in renameFailures) return Result.failure(failure)
        renamed += Triple(sourcePath, destinationPath, isDirectory)
        val item = listings.values.flatten().firstOrNull { it.path == sourcePath }
        if (item != null) {
            listings.values.forEach { list -> list.removeAll { it.path == sourcePath } }
            val moved = item.copy(name = destinationPath.substringAfterLast('/'), path = destinationPath)
            listings.getOrPut(normalize(parentOf(destinationPath))) { mutableListOf() } += moved
        }
        return Result.success(Unit)
    }

    override suspend fun openStream(path: String, offset: Long): InputStream = error("Not used")

    private fun put(file: NetworkFile) {
        listings.getOrPut(parentOf(file.path)) { mutableListOf() } += file
    }

    private fun parentOf(path: String): String {
        val index = path.lastIndexOf('/')
        return when {
            index <= 0 -> "/"
            else -> path.substring(0, index)
        }
    }

    private fun normalize(path: String): String = path.trimEnd('/').ifEmpty { "/" }
}

private class FakePlaylistRepository : PlaylistRepository {
    val mutations = mutableListOf<String>()

    override fun observePlaylists(): Flow<List<PlaylistSummary>> = flowOf(emptyList())

    override fun observePlaylist(playlistId: Long): Flow<PlaylistRecord?> = flowOf(null)

    override suspend fun getPlaylist(playlistId: Long): PlaylistRecord? = null

    override suspend fun create(name: String, videoUris: List<String>): Long = error("Not used")

    override suspend fun createM3U(type: PlaylistType, source: String, playlist: M3UPlaylist): Long = error("Not used")

    override suspend fun replaceM3UItems(playlistId: Long, items: List<M3UPlaylistItem>) = error("Not used")

    override suspend fun createNetworkSnapshot(name: String, source: String): Long {
        mutations += "createNetworkSnapshot:$name:$source"
        return 1L
    }

    override suspend fun appendNetworkSnapshotItems(playlistId: Long, videoUris: List<String>): Int {
        mutations += "appendNetworkSnapshotItems:$playlistId:$videoUris"
        return videoUris.size
    }

    override suspend fun refreshNetworkSnapshot(
        playlistId: Long,
        discoveredUris: List<String>,
        sources: List<String>,
    ): PlaylistSnapshotDiff = error("Not used")

    override suspend fun rename(playlistId: Long, name: String) = error("Not used")

    override suspend fun delete(playlistId: Long) = error("Not used")

    override suspend fun addVideos(playlistId: Long, videoUris: List<String>): Int = error("Not used")

    override suspend fun removeVideo(playlistId: Long, videoUri: String) = error("Not used")

    override suspend fun removeVideos(playlistId: Long, videoUris: List<String>) = error("Not used")

    override suspend fun removeVideoEverywhere(videoUri: String) {
        mutations += "removeVideoEverywhere:$videoUri"
    }

    override suspend fun removeItemsUnderUriBase(uriBase: String) {
        mutations += "removeItemsUnderUriBase:$uriBase"
    }

    override suspend fun rewriteUriBase(oldBase: String, newBase: String) {
        mutations += "rewriteUriBase:$oldBase->$newBase"
    }

    override suspend fun replaceOrder(playlistId: Long, orderedUris: List<String>) = error("Not used")

    override suspend fun restoreInsertionOrder(playlistId: Long) = error("Not used")

    override suspend fun replacePlaylistOrder(orderedIds: List<Long>) = error("Not used")

    override suspend fun setItemSort(playlistId: Long, sort: PlaylistItemSortMode) = error("Not used")

    override suspend fun addNetworkSource(playlistId: Long, source: String) = error("Not used")

    override suspend fun getNetworkSources(playlistId: Long): List<String> = emptyList()

    override suspend fun markNetworkSourcesRefreshed(playlistId: Long, refreshedAt: Long) = error("Not used")

    override suspend fun markVideoPlayed(playlistId: Long, videoUri: String) = error("Not used")

    override suspend fun countFilePlaylistsBySource(source: String): Int = 0
}

private class FakeSystemService : SystemService {
    val toasts = mutableListOf<String>()

    override fun initialize(activity: ComponentActivity) = Unit

    override suspend fun pickFolder(): Uri? = null

    override fun getString(stringResId: Int): String = "string-$stringResId"

    override fun getQuantityString(
        pluralsResId: Int,
        quantity: Int,
        vararg formatArgs: Any,
    ): String = "quantity-$pluralsResId"

    override fun showToast(text: String, duration: Int) {
        toasts += text
    }
}

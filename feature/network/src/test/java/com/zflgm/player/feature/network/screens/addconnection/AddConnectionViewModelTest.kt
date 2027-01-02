package com.zflgm.player.feature.network.screens.addconnection

import android.net.Uri
import androidx.activity.ComponentActivity
import com.zflgm.player.core.common.service.system.SystemService
import com.zflgm.player.core.data.repository.NetworkConnectionRepository
import com.zflgm.player.core.media.network.NetworkClient
import com.zflgm.player.core.media.network.NetworkClientFactory
import com.zflgm.player.core.model.NetworkConnection
import com.zflgm.player.core.model.NetworkFile
import com.zflgm.player.core.model.NetworkProtocol
import com.zflgm.player.core.ui.R as CoreUiR
import com.zflgm.player.feature.network.MainDispatcherRule
import java.io.InputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AddConnectionViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `successful save persists the SMB connection and navigates up`() =
        runTest(mainDispatcherRule.testDispatcher) {
            var navigatedUp = 0
            val repository = FakeRepository()
            val client = FakeNetworkClient(connectResult = Result.success(Unit))
            val viewModel = viewModel(repository = repository, client = client, onNavigateUp = { navigatedUp++ })

            viewModel.onAction(AddConnectionAction.TestAndSave(connection()))
            advanceUntilIdle()

            assertEquals(1, navigatedUp)
            assertEquals(SaveState.Idle, viewModel.state.value.saveState)
            assertEquals(listOf(connection()), repository.upserted)
            assertEquals(1, client.disconnectCount)
        }

    @Test
    fun `failed connection test reports an error and does not save`() =
        runTest(mainDispatcherRule.testDispatcher) {
            var navigatedUp = 0
            val repository = FakeRepository()
            val client = FakeNetworkClient(connectResult = Result.failure(IllegalStateException("Server unavailable")))
            val viewModel = viewModel(repository = repository, client = client, onNavigateUp = { navigatedUp++ })

            viewModel.onAction(AddConnectionAction.TestAndSave(connection()))
            advanceUntilIdle()

            assertEquals(0, navigatedUp)
            assertEquals(SaveState.Error("Server unavailable"), viewModel.state.value.saveState)
            assertTrue(repository.upserted.isEmpty())
            assertEquals(1, client.disconnectCount)
        }

    @Test
    fun `authentication failure maps to a friendly message`() =
        runTest(mainDispatcherRule.testDispatcher) {
            val client = FakeNetworkClient(
                connectResult = Result.failure(IllegalStateException("Authentication failed for user")),
            )
            val viewModel = viewModel(client = client)

            viewModel.onAction(AddConnectionAction.TestAndSave(connection()))
            advanceUntilIdle()

            assertEquals(
                SaveState.Error("Authentication was rejected. Check your credentials and try again."),
                viewModel.state.value.saveState,
            )
        }

    @Test
    fun `clear error resets failed state`() = runTest(mainDispatcherRule.testDispatcher) {
        val client = FakeNetworkClient(connectResult = Result.failure(IllegalStateException("nope")))
        val viewModel = viewModel(client = client)

        viewModel.onAction(AddConnectionAction.TestAndSave(connection()))
        advanceUntilIdle()
        viewModel.onAction(AddConnectionAction.ClearError)

        assertEquals(SaveState.Idle, viewModel.state.value.saveState)
    }

    @Test
    fun `cancel navigates up without saving`() = runTest(mainDispatcherRule.testDispatcher) {
        var navigatedUp = 0
        val repository = FakeRepository()
        val viewModel = viewModel(repository = repository, onNavigateUp = { navigatedUp++ })

        viewModel.onAction(AddConnectionAction.Cancel)

        assertEquals(1, navigatedUp)
        assertTrue(repository.upserted.isEmpty())
    }

    @Test
    fun `edit mode loads the existing connection and keeps its id when saving`() =
        runTest(mainDispatcherRule.testDispatcher) {
            val existing = connection().copy(id = 12)
            val repository = FakeRepository(existing = existing)
            val viewModel = viewModel(repository = repository, connectionId = 12L)
            advanceUntilIdle()

            assertEquals(existing, viewModel.state.value.existingConnection)
            viewModel.onAction(AddConnectionAction.TestAndSave(existing.copy(name = "Renamed")))
            advanceUntilIdle()

            assertEquals(listOf(existing.copy(name = "Renamed")), repository.upserted)
        }

    @Test
    fun `new connection ignores a pending test`() = runTest(mainDispatcherRule.testDispatcher) {
        val gate = CompletableDeferred<Unit>()
        val client = FakeNetworkClient(connectResult = Result.success(Unit), beforeConnect = { gate.await() })
        val repository = FakeRepository()
        val viewModel = viewModel(repository = repository, client = client)

        viewModel.onAction(AddConnectionAction.TestAndSave(connection()))
        assertEquals(SaveState.Testing, viewModel.state.value.saveState)
        viewModel.onAction(AddConnectionAction.TestAndSave(connection(name = "Second")))
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf(connection()), repository.upserted)
    }

    private fun connection(name: String = "NAS") = NetworkConnection(
        name = name,
        protocol = NetworkProtocol.SMB,
        host = "192.168.1.24",
        path = "Media",
        username = "guest",
        password = "secret",
    )

    private fun viewModel(
        repository: FakeRepository = FakeRepository(),
        client: FakeNetworkClient = FakeNetworkClient(Result.success(Unit)),
        connectionId: Long? = null,
        onNavigateUp: () -> Unit = {},
    ) = AddConnectionViewModel(
        AddConnectionViewModel.Input(connectionId),
        AddConnectionViewModel.Output(navigateUp = onNavigateUp),
        repository,
        NetworkClientFactory { client },
        FakeSystemService(),
    )
}

private class FakeRepository(
    private val existing: NetworkConnection? = null,
) : NetworkConnectionRepository {
    val upserted = mutableListOf<NetworkConnection>()

    override fun getConnections(): Flow<List<NetworkConnection>> = flowOf(emptyList())

    override suspend fun getConnection(id: Long): NetworkConnection? = existing

    override suspend fun upsert(connection: NetworkConnection): Long {
        upserted += connection
        return connection.id
    }

    override suspend fun delete(id: Long) = Unit
}

private class FakeNetworkClient(
    private val connectResult: Result<Unit>,
    private val beforeConnect: suspend () -> Unit = {},
) : NetworkClient {
    var disconnectCount = 0

    override val rootPath: String = "/"

    override suspend fun connect(): Result<Unit> {
        beforeConnect()
        return connectResult
    }

    override suspend fun disconnect() {
        disconnectCount++
    }

    override fun isConnected(): Boolean = false

    override suspend fun listFiles(path: String): Result<List<NetworkFile>> = error("Not used")

    override suspend fun fileSize(path: String): Long = error("Not used")

    override suspend fun deleteFile(path: String): Result<Unit> = error("Not used")

    override suspend fun openStream(path: String, offset: Long): InputStream = error("Not used")
}

private class FakeSystemService : SystemService {
    override fun initialize(activity: ComponentActivity) = Unit

    override suspend fun pickFolder(): Uri? = null

    override fun getString(stringResId: Int): String = when (stringResId) {
        CoreUiR.string.authentication_rejected -> "Authentication was rejected. Check your credentials and try again."
        CoreUiR.string.connection_failed -> "Couldn't connect. Check the details and try again."
        else -> "string-$stringResId"
    }

    override fun getQuantityString(pluralsResId: Int, quantity: Int, vararg formatArgs: Any): String =
        "quantity-$pluralsResId"

    override fun showToast(text: String, duration: Int) = Unit
}

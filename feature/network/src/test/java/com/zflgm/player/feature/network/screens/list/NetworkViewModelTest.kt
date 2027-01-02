package com.zflgm.player.feature.network.screens.list

import com.zflgm.player.core.data.repository.NetworkConnectionRepository
import com.zflgm.player.core.media.network.discovery.DiscoveredSmbHost
import com.zflgm.player.core.media.network.discovery.SmbHostScanner
import com.zflgm.player.core.media.network.discovery.SmbShareEnumerator
import com.zflgm.player.core.media.network.discovery.SmbShareEntry
import com.zflgm.player.core.model.NetworkConnection
import com.zflgm.player.core.model.NetworkProtocol
import com.zflgm.player.feature.network.MainDispatcherRule
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NetworkViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `stored connections are exposed after loading`() = runTest(mainDispatcherRule.testDispatcher) {
        val saved = NetworkConnection(id = 1, name = "NAS", host = "192.168.1.24", path = "Media")
        val repository = FakeNetworkConnectionRepository(connections = listOf(saved))
        val viewModel = viewModel(repository = repository)
        advanceUntilIdle()

        assertEquals(listOf(saved), viewModel.state.value.connections)
        assertEquals(false, viewModel.state.value.isLoading)
    }

    @Test
    fun `deleting a connection removes it from the repository`() = runTest(mainDispatcherRule.testDispatcher) {
        val repository = FakeNetworkConnectionRepository(
            connections = listOf(NetworkConnection(id = 7, name = "NAS", host = "192.168.1.24")),
        )
        val viewModel = viewModel(repository = repository)
        advanceUntilIdle()

        viewModel.onAction(NetworkAction.DeleteConnection(7))
        advanceUntilIdle()

        assertEquals(listOf(7L), repository.deleted)
    }

    @Test
    fun `deletion failure is swallowed without crashing`() = runTest(mainDispatcherRule.testDispatcher) {
        val repository = FakeNetworkConnectionRepository(
            connections = listOf(NetworkConnection(id = 7, name = "NAS", host = "192.168.1.24")),
            deleteFailure = IOException("db locked"),
        )
        val viewModel = viewModel(repository = repository)
        advanceUntilIdle()

        viewModel.onAction(NetworkAction.DeleteConnection(7))
        advanceUntilIdle()

        assertEquals(listOf(7L), repository.deleted)
        assertEquals(1, viewModel.state.value.connections.size)
    }

    @Test
    fun `scan collects discovered hosts then marks finished`() = runTest(mainDispatcherRule.testDispatcher) {
        val hosts = listOf(
            DiscoveredSmbHost("192.168.1.10", "NAS"),
            DiscoveredSmbHost("192.168.1.24"),
        )
        val viewModel = viewModelWith(scanner = FakeSmbHostScanner(hosts))

        viewModel.onAction(NetworkAction.StartScan)
        advanceUntilIdle()

        assertEquals(ScanPhase.Finished, viewModel.state.value.scanPhase)
        assertEquals(hosts, viewModel.state.value.discoveredHosts)
    }

    @Test
    fun `stop scan cancels running scan and clears results`() = runTest(mainDispatcherRule.testDispatcher) {
        val scanner = FakeSmbHostScanner(
            hosts = listOf(DiscoveredSmbHost("192.168.1.10")),
            hangAfterEmit = true,
        )
        val viewModel = viewModelWith(scanner = scanner)

        viewModel.onAction(NetworkAction.StartScan)
        advanceUntilIdle()
        assertEquals(ScanPhase.Running, viewModel.state.value.scanPhase)
        assertEquals(1, viewModel.state.value.discoveredHosts.size)

        viewModel.onAction(NetworkAction.StopScan)
        advanceUntilIdle()

        assertEquals(ScanPhase.Idle, viewModel.state.value.scanPhase)
        assertEquals(emptyList<DiscoveredSmbHost>(), viewModel.state.value.discoveredHosts)
        assertTrue(scanner.cancelled)
    }

    @Test
    fun `picking discovered host stops scan and asks for credentials`() =
        runTest(mainDispatcherRule.testDispatcher) {
            val viewModel = viewModelWith(scanner = FakeSmbHostScanner(listOf(DiscoveredSmbHost("192.168.1.24"))))

            viewModel.onAction(NetworkAction.StartScan)
            advanceUntilIdle()
            viewModel.onAction(NetworkAction.PickDiscoveredHost("192.168.1.24"))

            assertEquals(ScanPhase.Idle, viewModel.state.value.scanPhase)
            assertEquals(HostConnectFlow.Credentials("192.168.1.24"), viewModel.state.value.connectFlow)
        }

    @Test
    fun `submitting credentials adds all discovered shares and closes the dialog`() =
        runTest(mainDispatcherRule.testDispatcher) {
            val repository = FakeNetworkConnectionRepository(connections = emptyList())
            val viewModel = viewModelWith(
                enumerator = FakeSmbShareEnumerator(
                    listOf(SmbShareEntry("Data", 0, "data disk"), SmbShareEntry("SSDData", 0, "")),
                ),
                repository = repository,
            )

            viewModel.onAction(NetworkAction.PickDiscoveredHost("192.168.1.24"))
            viewModel.onAction(NetworkAction.SubmitCredentials("192.168.1.24", "smbuser", "secret"))
            advanceUntilIdle()

            assertEquals(
                listOf(
                    NetworkConnection(
                        name = "Data",
                        protocol = NetworkProtocol.SMB,
                        host = "192.168.1.24",
                        path = "Data",
                        username = "smbuser",
                        password = "secret",
                    ),
                    NetworkConnection(
                        name = "SSDData",
                        protocol = NetworkProtocol.SMB,
                        host = "192.168.1.24",
                        path = "SSDData",
                        username = "smbuser",
                        password = "secret",
                    ),
                ),
                repository.upsertedConnections,
            )
            assertEquals(HostConnectFlow.None, viewModel.state.value.connectFlow)
        }

    @Test
    fun `empty share list reports no shares instead of closing`() =
        runTest(mainDispatcherRule.testDispatcher) {
            val repository = FakeNetworkConnectionRepository(connections = emptyList())
            val viewModel = viewModelWith(
                enumerator = FakeSmbShareEnumerator(shares = emptyList()),
                repository = repository,
            )

            viewModel.onAction(NetworkAction.PickDiscoveredHost("192.168.1.24"))
            viewModel.onAction(NetworkAction.SubmitCredentials("192.168.1.24", "smbuser", "secret"))
            advanceUntilIdle()

            assertEquals(
                HostConnectFlow.Credentials("192.168.1.24", noShares = true),
                viewModel.state.value.connectFlow,
            )
            assertTrue(repository.upsertedConnections.isEmpty())
        }

    @Test
    fun `share save failure reports failure instead of leaving the dialog enumerating`() =
        runTest(mainDispatcherRule.testDispatcher) {
            val repository = FakeNetworkConnectionRepository(
                connections = emptyList(),
                upsertFailure = IOException("database full"),
            )
            val viewModel = viewModelWith(
                enumerator = FakeSmbShareEnumerator(listOf(SmbShareEntry("Data", 0, ""))),
                repository = repository,
            )

            viewModel.onAction(NetworkAction.PickDiscoveredHost("192.168.1.24"))
            viewModel.onAction(NetworkAction.SubmitCredentials("192.168.1.24", "smbuser", "secret"))
            advanceUntilIdle()

            assertEquals(
                HostConnectFlow.Credentials("192.168.1.24", failed = true),
                viewModel.state.value.connectFlow,
            )
        }

    @Test
    fun `failed enumeration offers manual entry through the prefilled form`() =
        runTest(mainDispatcherRule.testDispatcher) {
            val connected = mutableListOf<String>()
            val viewModel = viewModelWith(
                enumerator = FakeSmbShareEnumerator(failure = IOException("auth rejected")),
                onConnect = { connected += it },
            )

            viewModel.onAction(NetworkAction.PickDiscoveredHost("192.168.1.24"))
            viewModel.onAction(NetworkAction.SubmitCredentials("192.168.1.24", "bad", "creds"))
            advanceUntilIdle()
            assertEquals(HostConnectFlow.Credentials("192.168.1.24", failed = true), viewModel.state.value.connectFlow)

            viewModel.onAction(NetworkAction.EnterDetailsManually)

            assertEquals(listOf("192.168.1.24"), connected)
            assertEquals(HostConnectFlow.None, viewModel.state.value.connectFlow)
        }

    private fun viewModelWith(
        scanner: SmbHostScanner = FakeSmbHostScanner(),
        enumerator: SmbShareEnumerator = FakeSmbShareEnumerator(),
        repository: FakeNetworkConnectionRepository = FakeNetworkConnectionRepository(connections = emptyList()),
        onConnect: (String) -> Unit = {},
    ) = viewModel(repository = repository, scanner = scanner, enumerator = enumerator, onConnect = onConnect)

    private fun viewModel(
        repository: FakeNetworkConnectionRepository = FakeNetworkConnectionRepository(connections = emptyList()),
        scanner: SmbHostScanner = FakeSmbHostScanner(),
        enumerator: SmbShareEnumerator = FakeSmbShareEnumerator(),
        onConnect: (String) -> Unit = {},
    ) = NetworkViewModel(
        output = NetworkViewModel.Output({}, {}, {}, {}, {}, onConnect),
        repository = repository,
        hostScanner = scanner,
        shareEnumerator = enumerator,
    )
}

private class FakeSmbHostScanner(
    private val hosts: List<DiscoveredSmbHost> = emptyList(),
    private val hangAfterEmit: Boolean = false,
) : SmbHostScanner {
    var cancelled = false
        private set

    override fun scan(): Flow<DiscoveredSmbHost> = flow {
        try {
            hosts.forEach { emit(it) }
            if (hangAfterEmit) awaitCancellation()
        } finally {
            if (hangAfterEmit) cancelled = true
        }
    }
}

private class FakeSmbShareEnumerator(
    private val shares: List<SmbShareEntry> = listOf(SmbShareEntry("Data", 0, "data disk")),
    private val failure: Throwable? = null,
) : SmbShareEnumerator {
    override suspend fun enumerate(
        host: String,
        port: Int,
        username: String,
        password: String,
    ): List<SmbShareEntry> {
        failure?.let { throw it }
        return shares
    }
}

private class FakeNetworkConnectionRepository(
    private val connections: List<NetworkConnection>,
    private val upsertFailure: Throwable? = null,
    private val deleteFailure: Throwable? = null,
) : NetworkConnectionRepository {
    val upsertedConnections = mutableListOf<NetworkConnection>()
    val deleted = mutableListOf<Long>()
    private val state = MutableStateFlow(connections)

    override fun getConnections(): Flow<List<NetworkConnection>> = state

    override suspend fun getConnection(id: Long): NetworkConnection? = state.value.firstOrNull { it.id == id }

    override suspend fun upsert(connection: NetworkConnection): Long {
        upsertedConnections += connection
        upsertFailure?.let { throw it }
        return connection.id
    }

    override suspend fun delete(id: Long) {
        deleted += id
        deleteFailure?.let { throw it }
        state.value = state.value.filterNot { it.id == id }
    }
}

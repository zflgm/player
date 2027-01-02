package com.zflgm.player.feature.network.screens.addconnection

import androidx.lifecycle.viewModelScope
import com.zflgm.player.core.common.service.system.SystemService
import com.zflgm.player.core.data.repository.NetworkConnectionRepository
import com.zflgm.player.core.media.network.NetworkClientFactory
import com.zflgm.player.core.model.NetworkConnection
import com.zflgm.player.core.model.NetworkProtocol
import com.zflgm.player.core.ui.R
import com.zflgm.player.core.ui.base.MviViewModel
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.annotation.InjectedParam
import org.koin.core.annotation.KoinViewModel

sealed interface SaveState {
    data object Idle : SaveState
    data object Testing : SaveState
    data class Error(val message: String?) : SaveState
}

data class AddConnectionUiState(
    val isEdit: Boolean = false,
    val existingConnection: NetworkConnection? = null,
    val saveState: SaveState = SaveState.Idle,
    val prefillHost: String? = null,
)

sealed interface AddConnectionAction {
    data class TestAndSave(val connection: NetworkConnection) : AddConnectionAction
    data object ClearError : AddConnectionAction
    data object Cancel : AddConnectionAction
}

@KoinViewModel
class AddConnectionViewModel(
    @InjectedParam private val input: Input,
    @InjectedParam internal var output: Output,
    private val repository: NetworkConnectionRepository,
    private val clientFactory: NetworkClientFactory,
    private val systemService: SystemService,
) : MviViewModel<AddConnectionUiState, AddConnectionAction>() {

    data class Input(val connectionId: Long?, val prefillHost: String? = null)
    data class Output(val navigateUp: () -> Unit)
    private val connectionId = input.connectionId

    private val stateInternal = MutableStateFlow(
        AddConnectionUiState(
            isEdit = connectionId != null,
            prefillHost = input.prefillHost?.takeIf { connectionId == null },
        ),
    )
    override val state: StateFlow<AddConnectionUiState> = stateInternal.asStateFlow()

    init {
        if (connectionId != null) {
            viewModelScope.launch {
                val connection = repository.getConnection(connectionId)
                stateInternal.update { it.copy(existingConnection = connection) }
            }
        }
    }

    override fun onAction(action: AddConnectionAction) {
        when (action) {
            is AddConnectionAction.TestAndSave -> testAndSave(action.connection)
            is AddConnectionAction.ClearError -> clearError()
            is AddConnectionAction.Cancel -> output.navigateUp()
        }
    }

    /** Tests [connection] by connecting, and persists it (with the existing id when editing) on success. */
    private fun testAndSave(connection: NetworkConnection) {
        if (state.value.saveState is SaveState.Testing) return
        val draft = connection.copy(id = connectionId ?: 0, protocol = NetworkProtocol.SMB)
        stateInternal.update { it.copy(saveState = SaveState.Testing) }
        viewModelScope.launch {
            val result = runCatching {
                val client = clientFactory.create(draft)
                try {
                    client.connect().getOrThrow()
                } finally {
                    withContext(NonCancellable) { runCatching { client.disconnect() } }
                }
                repository.upsert(draft)
            }
            val error = result.exceptionOrNull()
            if (error == null) {
                stateInternal.update { it.copy(saveState = SaveState.Idle) }
                output.navigateUp()
            } else {
                stateInternal.update { it.copy(saveState = SaveState.Error(error.actionableMessage())) }
            }
        }
    }

    private fun clearError() {
        stateInternal.update {
            if (it.saveState is SaveState.Error) it.copy(saveState = SaveState.Idle) else it
        }
    }

    private fun Throwable.actionableMessage(): String {
        val messages = generateSequence(this) { it.cause }.mapNotNull(Throwable::message).toList()
        val looksLikeAuth = messages.any { message ->
            message.contains("auth", ignoreCase = true) ||
                message.contains("exhausted available", ignoreCase = true)
        }
        return if (looksLikeAuth) {
            systemService.getString(R.string.authentication_rejected)
        } else {
            message ?: systemService.getString(R.string.connection_failed)
        }
    }
}

package com.zflgm.player.feature.network.screens.addconnection

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zflgm.player.core.model.NetworkConnection
import com.zflgm.player.core.model.NetworkProtocol
import com.zflgm.player.core.ui.R
import com.zflgm.player.core.ui.components.NextOutlinedTextField
import com.zflgm.player.core.ui.components.NextTopAppBar
import com.zflgm.player.core.ui.components.tvFocusRing
import com.zflgm.player.core.ui.designsystem.NextIcons

@Composable
fun AddConnectionScreen(
    viewModel: AddConnectionViewModel,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    AddConnectionScreenContent(
        state = state,
        onAction = viewModel::onAction,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddConnectionScreenContent(
    state: AddConnectionUiState,
    onAction: (AddConnectionAction) -> Unit,
) {
    val isEdit = state.isEdit
    val existing = state.existingConnection
    val saveState = state.saveState
    val isTesting = saveState is SaveState.Testing

    var name by rememberSaveable { mutableStateOf("") }
    var host by rememberSaveable { mutableStateOf(state.prefillHost.orEmpty()) }
    var port by rememberSaveable { mutableStateOf("") }
    var path by rememberSaveable { mutableStateOf("") }
    var username by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

    val focusManager = LocalFocusManager.current

    // Prefill when editing an existing connection (fires once it loads).
    LaunchedEffect(existing) {
        existing?.let {
            name = it.name
            host = it.host
            port = it.port?.toString() ?: ""
            path = it.path.trim().trim('/')
            username = it.username
            password = it.password
        }
    }

    val canSave = canSaveConnection(name = name, host = host, isTesting = isTesting)

    fun submit() {
        onAction(
            AddConnectionAction.TestAndSave(
                NetworkConnection(
                    name = name.trim(),
                    protocol = NetworkProtocol.SMB,
                    host = host.trim(),
                    port = port.toIntOrNull(),
                    path = path.trim().trim('/'),
                    username = username.trim(),
                    password = password,
                ),
            ),
        )
    }

    val onChange: (() -> Unit) -> Unit = { setter ->
        setter()
        onAction(AddConnectionAction.ClearError)
    }

    Scaffold(
        topBar = {
            NextTopAppBar(
                title = stringResource(if (isEdit) R.string.edit_connection else R.string.add_connection),
                navigationIcon = {
                    FilledTonalIconButton(onClick = { onAction(AddConnectionAction.Cancel) }, modifier = Modifier.tvFocusRing()) {
                        Icon(
                            imageVector = NextIcons.Close,
                            contentDescription = stringResource(R.string.navigate_up),
                        )
                    }
                },
            )
        },
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val moveToNext = KeyboardActions(onNext = { focusManager.moveFocus(FocusDirection.Down) })

            NextOutlinedTextField(
                value = name,
                enabled = !isTesting,
                onValueChange = { onChange { name = it } },
                label = { Text(stringResource(R.string.connection_name)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                keyboardActions = moveToNext,
                modifier = Modifier.fillMaxWidth(),
            )
            NextOutlinedTextField(
                value = host,
                enabled = !isTesting,
                onValueChange = { onChange { host = it } },
                label = { Text(stringResource(R.string.host)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                keyboardActions = moveToNext,
                modifier = Modifier.fillMaxWidth(),
            )
            NextOutlinedTextField(
                value = port,
                enabled = !isTesting,
                onValueChange = { input -> onChange { port = input.filter { it.isDigit() } } },
                label = { Text(stringResource(R.string.port_hint, NetworkProtocol.SMB.defaultPort)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                keyboardActions = moveToNext,
                modifier = Modifier.fillMaxWidth(),
            )
            NextOutlinedTextField(
                value = path,
                enabled = !isTesting,
                onValueChange = { onChange { path = it } },
                label = { Text(stringResource(R.string.path_share)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                keyboardActions = moveToNext,
                modifier = Modifier.fillMaxWidth(),
            )
            NextOutlinedTextField(
                value = username,
                enabled = !isTesting,
                onValueChange = { onChange { username = it } },
                label = { Text(stringResource(R.string.username)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                keyboardActions = moveToNext,
                modifier = Modifier.fillMaxWidth(),
            )
            NextOutlinedTextField(
                value = password,
                enabled = !isTesting,
                onValueChange = { onChange { password = it } },
                label = { Text(stringResource(R.string.password)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(
                    onDone = {
                        focusManager.clearFocus()
                        if (canSave) submit()
                    },
                ),
                modifier = Modifier.fillMaxWidth(),
            )

            (saveState as? SaveState.Error)?.let {
                Text(
                    text = it.message ?: stringResource(R.string.connection_failed),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            Spacer(Modifier.size(4.dp))
            Button(
                onClick = { submit() },
                enabled = canSave,
                modifier = Modifier
                    .fillMaxWidth()
                    .tvFocusRing(shape = MaterialTheme.shapes.large),
            ) {
                if (isTesting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(Modifier.size(8.dp))
                    Text(stringResource(R.string.connecting))
                } else {
                    Text(stringResource(R.string.test_and_save))
                }
            }
        }
    }
}

package com.ririv.infinity.ui.remotedesktop

import android.net.nsd.NsdServiceInfo
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.ririv.infinity.R
import com.ririv.infinity.agentviewport.AgentVncAuthentication
import com.ririv.infinity.agentviewport.AgentVncTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

private sealed interface Browse {
    data object Searching : Browse
    data class Found(val services: List<NsdServiceInfo>) : Browse
    data object Failed : Browse
}

private sealed interface Selection {
    data object Editing : Selection
    data class Resolving(val name: String) : Selection
    data object Failed : Selection
}

@Composable
internal fun LanVncDialog(onDismiss: () -> Unit, onConnect: (AgentVncTarget) -> Unit) {
    val context = LocalContext.current
    val discovery = remember(context) { LanVncDiscovery(context) }
    val scope = rememberCoroutineScope()
    var browse by remember { mutableStateOf<Browse>(Browse.Searching) }
    var selection by remember { mutableStateOf<Selection>(Selection.Editing) }
    var host by rememberSaveable { mutableStateOf("") }
    var port by rememberSaveable { mutableStateOf("5900") }
    val resolving = selection is Selection.Resolving
    val address = host.trim()
    val portNumber = port.toIntOrNull()
    val validAddress = address.length in 1..253 && address.all { it.isLetterOrDigit() || it in ".-_:%" }

    LifecycleStartEffect(discovery) {
        browse = Browse.Searching
        val browsing = scope.launch {
            discovery.browse().catch { browse = Browse.Failed }.collect { browse = Browse.Found(it) }
        }
        onStopOrDispose { browsing.cancel() }
    }

    fun resolve(service: NsdServiceInfo) {
        selection = Selection.Resolving(service.serviceName)
        scope.launch {
            try {
                val endpoint = withTimeout(5000) { discovery.resolve(service) }
                host = endpoint.host
                port = endpoint.port.toString()
                selection = Selection.Editing
            } catch (_: TimeoutCancellationException) {
                selection = Selection.Failed
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                selection = Selection.Failed
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.lan_vnc_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (val current = browse) {
                    Browse.Searching -> Text(stringResource(R.string.lan_vnc_searching))
                    Browse.Failed -> Text(stringResource(R.string.lan_vnc_browse_failed), color = MaterialTheme.colorScheme.error)
                    is Browse.Found -> {
                        if (current.services.isEmpty()) Text(stringResource(R.string.lan_vnc_empty))
                        current.services.forEach { service ->
                            ListItem(
                                headlineContent = { Text(service.serviceName) },
                                modifier = Modifier.clickable(enabled = !resolving) { resolve(service) },
                            )
                        }
                    }
                }
                when (val current = selection) {
                    Selection.Editing -> Unit
                    is Selection.Resolving -> Text(stringResource(R.string.lan_vnc_resolving, current.name))
                    Selection.Failed -> Text(stringResource(R.string.lan_vnc_resolve_failed), color = MaterialTheme.colorScheme.error)
                }
                OutlinedTextField(
                    value = host, onValueChange = { host = it; selection = Selection.Editing },
                    modifier = Modifier.fillMaxWidth(), enabled = !resolving, singleLine = true,
                    label = { Text(stringResource(R.string.lan_vnc_address)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                OutlinedTextField(
                    value = port, onValueChange = { port = it },
                    modifier = Modifier.fillMaxWidth(), enabled = !resolving, singleLine = true,
                    label = { Text(stringResource(R.string.lan_vnc_port)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            }
        },
        confirmButton = {
            TextButton(enabled = !resolving && validAddress && portNumber != null && portNumber in 1..65535,
                onClick = { if (portNumber != null) onConnect(AgentVncTarget(address, portNumber, AgentVncAuthentication.AUTO)) }) {
                Text(stringResource(R.string.lan_vnc_next))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

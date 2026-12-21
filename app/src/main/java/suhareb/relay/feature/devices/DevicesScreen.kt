package suhareb.relay.feature.devices

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import suhareb.relay.AppContainer
import suhareb.relay.LocalContainer
import suhareb.relay.core.designsystem.animatedItem
import suhareb.relay.core.designsystem.InfoBanner
import suhareb.relay.core.designsystem.ScreenScaffold
import suhareb.relay.core.util.formatBytes
import suhareb.relay.core.util.formatDuration
import suhareb.relay.domain.ClientInfo
import suhareb.relay.domain.SharingState
import suhareb.relay.domain.SharingStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class DeviceRow(val info: ClientInfo, val customName: String?)
data class DevicesUi(val sharing: SharingState = SharingState(), val rows: List<DeviceRow> = emptyList())

class DevicesViewModel(private val c: AppContainer) : ViewModel() {
    val ui: StateFlow<DevicesUi> = combine(c.sharing.state, c.sharing.clients, c.settings.deviceNames) { s, clients, names ->
        DevicesUi(s, clients.map { DeviceRow(it, names[it.ip]) })
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DevicesUi())

    fun rename(ip: String, name: String) { viewModelScope.launch { c.settings.renameDevice(ip, name) } }
    fun setBlocked(ip: String, blocked: Boolean) = c.sharing.setClientBlocked(ip, blocked)
}

@Composable
fun DevicesScreen() {
    val container = LocalContainer.current
    val vm: DevicesViewModel = viewModel(factory = viewModelFactory { initializer { DevicesViewModel(container) } })
    val ui by vm.ui.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var renaming by remember { mutableStateOf<DeviceRow?>(null) }
    var details by remember { mutableStateOf<DeviceRow?>(null) }
    val active = ui.sharing.status == SharingStatus.ACTIVE

    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1000) } }

    ScreenScaffold("Devices") {
        animatedItem(0) {
            val connected = ui.rows.count { it.info.isActive(now) && !it.info.blocked }
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer, contentColor = MaterialTheme.colorScheme.onTertiaryContainer)) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Icon(Icons.Rounded.Devices, null)
                    Column(Modifier.weight(1f)) {
                        Text(if (active) "$connected connected" else "Not sharing", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text(if (active) "Devices currently using the proxy" else "Start sharing to see devices", style = MaterialTheme.typography.bodyMedium)
                    }
                    IconButton(onClick = { now = System.currentTimeMillis() }) { Icon(Icons.Rounded.Refresh, "Refresh") }
                }
            }
        }
        animatedItem(1) {
            InfoBanner("Android does not let apps read the list of devices on a hotspot. Relay lists devices that are using its proxy, identified by IP address, and only shows names you set yourself.")
        }
        if (ui.rows.isEmpty()) {
            animatedItem(2) { Text(if (active) "No device has used the proxy yet." else "No active session.", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(8.dp)) }
        }
        items(ui.rows, key = { it.info.ip }) { row ->
            val info = row.info
            var menu by remember { mutableStateOf(false) }
            Card(
                modifier = Modifier.animateItem(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(row.customName ?: "Unknown device", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(info.ip, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            "${stateLabel(info, now)} \u00B7 ${formatDuration((now - info.firstSeenMillis) / 1000)}",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text("\u2191 ${formatBytes(info.upBytes)}   \u2193 ${formatBytes(info.downBytes)}", style = MaterialTheme.typography.bodyMedium)
                    }
                    Column {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "Device options") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("Details") }, onClick = { menu = false; details = row })
                            DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; renaming = row })
                            DropdownMenuItem(
                                text = { Text(if (info.blocked) "Unblock" else "Block from proxy") },
                                leadingIcon = { Icon(Icons.Rounded.Block, null) },
                                onClick = { menu = false; vm.setBlocked(info.ip, !info.blocked) }
                            )
                        }
                    }
                }
            }
        }
    }

    renaming?.let { row ->
        var text by remember(row.info.ip) { mutableStateOf(row.customName.orEmpty()) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Rename device") },
            text = {
                OutlinedTextField(text, { text = it.take(40) }, singleLine = true, label = { Text("Name (stored only on this phone)") }, modifier = Modifier.fillMaxWidth())
            },
            confirmButton = { TextButton(onClick = { vm.rename(row.info.ip, text); renaming = null }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancel") } }
        )
    }
    details?.let { row ->
        val i = row.info
        AlertDialog(
            onDismissRequest = { details = null },
            title = { Text(row.customName ?: "Unknown device") },
            text = {
                Text(
                    "IP address: ${i.ip}\nState: ${stateLabel(i, now)}\nOpen connections: ${i.activeConnections}\n" +
                        "Connected for: ${formatDuration((now - i.firstSeenMillis) / 1000)}\n" +
                        "Downloaded: ${formatBytes(i.downBytes)}\nUploaded: ${formatBytes(i.upBytes)}\n\n" +
                        "Android does not expose this device\u2019s hostname or MAC address to apps."
                )
            },
            confirmButton = { TextButton(onClick = { details = null }) { Text("Close") } }
        )
    }
}

private fun stateLabel(i: ClientInfo, now: Long) = when {
    i.blocked -> "Blocked"
    i.isActive(now) -> "Active"
    else -> "Idle"
}

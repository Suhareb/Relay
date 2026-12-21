package suhareb.relay.feature.client

import android.app.Activity
import android.net.VpnService
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import suhareb.relay.LocalContainer
import suhareb.relay.core.designsystem.LocalHaptics
import suhareb.relay.core.designsystem.SwitchRow
import suhareb.relay.core.permissions.PermissionHelper
import suhareb.relay.core.util.JoinInfo
import suhareb.relay.core.util.RelayLink
import suhareb.relay.core.util.formatBytes
import suhareb.relay.core.util.formatDuration
import suhareb.relay.data.Keys
import suhareb.relay.domain.AppSettings
import suhareb.relay.domain.DownstreamType
import suhareb.relay.vpn.ClientVpn
import suhareb.relay.vpn.ClientVpnState

private val ipv4 = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")

/**
 * Receiver controls shown directly on Home: status, QR scan, manual address, auto-connect.
 * The connection itself starts automatically when a Relay Wi-Fi is found (see ReceiverController).
 */
@Composable
fun ReceiverCard() {
    val container = LocalContainer.current
    val receiver = container.receiver
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val status by ClientVpn.status.collectAsStateWithLifecycle()
    val phase by receiver.phase.collectAsStateWithLifecycle()
    val consentPending by receiver.consentPending.collectAsStateWithLifecycle()
    val settings by container.settings.settings.collectAsStateWithLifecycle(AppSettings())

    val saved by container.settings.savedNetworks.collectAsStateWithLifecycle(emptyList())
    val haptics = LocalHaptics.current
    var previousState by remember { mutableStateOf(status.state) }
    LaunchedEffect(status.state) {
        if (status.state != previousState) {
            if (status.state == ClientVpnState.CONNECTED) haptics.confirm()
            if (status.state == ClientVpnState.ERROR) haptics.reject()
            previousState = status.state
        }
    }
    var manualOpen by rememberSaveable { mutableStateOf(false) }
    var host by rememberSaveable { mutableStateOf("") }
    var port by rememberSaveable { mutableStateOf("8282") }
    var pendingJoin by remember { mutableStateOf<JoinInfo?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val connected = status.state == ClientVpnState.CONNECTED
    LaunchedEffect(connected) { while (connected) { now = System.currentTimeMillis(); delay(1000) } }

    val busy = status.state == ClientVpnState.CONNECTING || connected
    val error = status.state == ClientVpnState.ERROR
    val hostValid = ipv4.matchEntire(host.trim())?.groupValues?.drop(1)?.all { it.toInt() in 0..255 } == true
    val portValue = port.toIntOrNull()
    val portValid = portValue != null && portValue in 1..65535

    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) receiver.confirmConsent()
        else receiver.phase.value = "The VPN request was declined."
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val info = pendingJoin
        pendingJoin = null
        if (info != null) {
            if (PermissionHelper.missingRequired(context, DownstreamType.WIFI_DIRECT).isEmpty()) receiver.join(info)
            else receiver.phase.value = "Relay needs the nearby-devices / location permission to join Wi-Fi networks."
        }
    }
    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        val text = result.contents
        if (text != null) {
            val info = RelayLink.parse(text)
            if (info == null) {
                receiver.phase.value = "That QR code isn\u2019t from Relay or a Wi-Fi network."
            } else if (PermissionHelper.missingRequired(context, DownstreamType.WIFI_DIRECT).isEmpty()) {
                receiver.join(info)
            } else {
                pendingJoin = info
                permissions.launch(PermissionHelper.required())
            }
        }
    }

    val cs = MaterialTheme.colorScheme
    val containerColor by animateColorAsState(
        when { connected -> cs.primaryContainer; error -> cs.errorContainer; else -> cs.surfaceContainerLow }, label = "receiverContainer"
    )
    val contentColor by animateColorAsState(
        when { connected -> cs.onPrimaryContainer; error -> cs.onErrorContainer; else -> cs.onSurface }, label = "receiverContent"
    )
    Card(
        modifier = Modifier.animateContentSize(),
        colors = CardDefaults.cardColors(containerColor = containerColor, contentColor = contentColor),
        shape = MaterialTheme.shapes.large
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(if (error) Icons.Rounded.Error else Icons.Rounded.VpnKey, null, Modifier.size(28.dp))
                Column(Modifier.weight(1f)) {
                    Text("Receive from another Relay", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        when (status.state) {
                            ClientVpnState.IDLE ->
                                if (settings.autoConnect) "Looking for a Relay Wi-Fi\u2026 connects automatically" else "Not connected"
                            ClientVpnState.CONNECTING -> "Connecting\u2026"
                            ClientVpnState.CONNECTED -> "Tunnelling all apps through ${status.host}"
                            ClientVpnState.ERROR -> "Disconnected"
                        },
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            if (connected) {
                Text(
                    "${formatDuration((now - status.startedAtMillis) / 1000)} \u00B7 \u2193 ${formatBytes(status.downBytes)}  \u2191 ${formatBytes(status.upBytes)} \u00B7 ${status.activeFlows} connections" + if (status.blocked > 0) " \u00B7 ${status.blocked} blocked" else "",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            val message = if (error) status.error else phase
            if (message != null) Text(message, style = MaterialTheme.typography.bodyMedium)

            if (busy) {
                OutlinedButton(onClick = { receiver.disconnect() }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.Stop, null, Modifier.size(18.dp))
                    Text("Disconnect", Modifier.padding(start = 8.dp))
                }
            } else {
                Button(
                    onClick = {
                        haptics.click()
                        scanner.launch(
                            ScanOptions().setPrompt("Scan the QR code on the sharing phone").setBeepEnabled(false)
                                .setOrientationLocked(false).setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.QrCodeScanner, null, Modifier.size(18.dp))
                    Text("Scan QR code to connect", Modifier.padding(start = 8.dp))
                }
            }
            if (consentPending != null) {
                FilledTonalButton(
                    onClick = {
                        val intent = VpnService.prepare(context)
                        if (intent != null) consent.launch(intent) else receiver.confirmConsent()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Allow VPN and connect") }
            }

            SwitchRow(
                "Auto-connect", settings.autoConnect,
                { v -> scope.launch { container.settings.update { this[Keys.AUTO_CONNECT] = v } } },
                subtitle = "Connect whenever this phone is on a Relay Wi-Fi, including when you open the app."
            )
            if (saved.isNotEmpty()) {
                Text("Saved networks (no QR code or password needed)", style = MaterialTheme.typography.titleSmall)
                saved.forEach { network ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(network.ssid, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        TextButton(enabled = !busy, onClick = { haptics.click(); receiver.joinSaved(network) }) { Text("Connect") }
                        IconButton(onClick = { haptics.tick(); receiver.forget(network.ssid) }) {
                            Icon(Icons.Rounded.Delete, "Forget ${network.ssid}")
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Enter address manually", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                IconButton(onClick = { manualOpen = !manualOpen }) {
                    Icon(if (manualOpen) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, "Expand")
                }
            }
            if (manualOpen) {
                OutlinedTextField(
                    value = host, onValueChange = { host = it.trim().take(15) },
                    label = { Text("Relay address, e.g. 192.168.49.1") },
                    isError = host.isNotBlank() && !hostValid, enabled = !busy, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = port, onValueChange = { port = it.filter { c -> c.isDigit() }.take(5) },
                    label = { Text("Proxy port") }, isError = !portValid, enabled = !busy, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                FilledTonalButton(
                    enabled = !busy && hostValid && portValid,
                    onClick = { receiver.connectManually(host.trim(), portValue!!) },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Connect") }
            }
            Text(
                "Carries TCP, DNS and UDP (voice chat, games). IPv6 is not tunnelled. The VPN drops by itself if the sharing phone stops answering.",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

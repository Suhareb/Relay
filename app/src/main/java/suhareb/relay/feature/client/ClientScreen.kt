package suhareb.relay.feature.client

import android.app.Activity
import android.net.VpnService
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import suhareb.relay.core.designsystem.InfoBanner
import suhareb.relay.core.designsystem.ScreenScaffold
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

@Composable
fun ClientScreen(onBack: () -> Unit) {
    val container = LocalContainer.current
    val receiver = container.receiver
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val status by ClientVpn.status.collectAsStateWithLifecycle()
    val phase by receiver.phase.collectAsStateWithLifecycle()
    val consentPending by receiver.consentPending.collectAsStateWithLifecycle()
    val settings by container.settings.settings.collectAsStateWithLifecycle(AppSettings())

    var advancedOpen by rememberSaveable { mutableStateOf(false) }
    var host by rememberSaveable { mutableStateOf("") }
    var port by rememberSaveable { mutableStateOf("8282") }
    var pendingJoin by remember { mutableStateOf<JoinInfo?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1000) } }

    val busy = status.state == ClientVpnState.CONNECTING || status.state == ClientVpnState.CONNECTED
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

    ScreenScaffold("Receive through a Relay", onBack = onBack) {
        item {
            InfoBanner(
                "Use this on the phone that receives the connection. Scan the QR code shown on the sharing phone (Connect devices \u2192 Relay app). " +
                    "Relay joins the Wi-Fi, connects the VPN and tunnels every app, even ones that ignore proxy settings."
            )
        }
        item {
            val cs = MaterialTheme.colorScheme
            val error = status.state == ClientVpnState.ERROR
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = when {
                        status.state == ClientVpnState.CONNECTED -> cs.primary
                        error -> cs.errorContainer
                        else -> cs.surfaceContainerHigh
                    },
                    contentColor = when {
                        status.state == ClientVpnState.CONNECTED -> cs.onPrimary
                        error -> cs.onErrorContainer
                        else -> cs.onSurface
                    }
                ),
                shape = MaterialTheme.shapes.large
            ) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(if (error) Icons.Rounded.Error else Icons.Rounded.VpnKey, null, Modifier.size(28.dp))
                        Text(
                            when (status.state) {
                                ClientVpnState.IDLE -> "Not connected"
                                ClientVpnState.CONNECTING -> "Connecting\u2026"
                                ClientVpnState.CONNECTED -> "Tunnelling all apps"
                                ClientVpnState.ERROR -> "Disconnected"
                            },
                            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold
                        )
                    }
                    if (status.state == ClientVpnState.CONNECTED) {
                        Text("Via ${status.host}:${status.port} \u00B7 ${formatDuration((now - status.startedAtMillis) / 1000)}")
                        Text("\u2193 ${formatBytes(status.downBytes)}   \u2191 ${formatBytes(status.upBytes)}   \u00B7 ${status.activeFlows} connections")
                    }
                    val message = if (error) status.error else phase
                    if (message != null) Text(message, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (busy) {
                    OutlinedButton(onClick = { receiver.disconnect() }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Rounded.Stop, null, Modifier.size(18.dp))
                        Text("Disconnect", Modifier.padding(start = 8.dp))
                    }
                } else {
                    Button(
                        onClick = { scanner.launch(ScanOptions().setPrompt("Scan the QR code on the sharing phone").setBeepEnabled(false).setOrientationLocked(false).setDesiredBarcodeFormats(ScanOptions.QR_CODE)) },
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
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SwitchRow(
                        "Auto-connect", settings.autoConnect,
                        { v -> scope.launch { container.settings.update { this[Keys.AUTO_CONNECT] = v } } },
                        subtitle = "If this phone joins a Relay network from Android\u2019s Wi-Fi settings (a saved network), connect the VPN automatically while Relay is running."
                    )
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Enter address manually", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        IconButton(onClick = { advancedOpen = !advancedOpen }) {
                            Icon(if (advancedOpen) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, "Expand")
                        }
                    }
                    if (advancedOpen) {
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
                }
            }
        }
        item {
            InfoBanner(
                "Carried: all TCP traffic (web, apps, HTTPS streaming) and DNS. Not carried: UDP such as QUIC/HTTP3, games, calls, and IPv6. " +
                    "The VPN drops by itself if the sharing phone stops answering or its Wi-Fi goes away.",
                icon = Icons.Rounded.Warning,
                container = MaterialTheme.colorScheme.tertiaryContainer,
                content = MaterialTheme.colorScheme.onTertiaryContainer
            )
        }
    }
}

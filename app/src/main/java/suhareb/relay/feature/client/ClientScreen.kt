package suhareb.relay.feature.client

import android.app.Activity
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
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
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import suhareb.relay.core.designsystem.InfoBanner
import suhareb.relay.core.designsystem.ScreenScaffold
import suhareb.relay.core.util.formatBytes
import suhareb.relay.core.util.formatDuration
import suhareb.relay.vpn.ClientVpn
import suhareb.relay.vpn.ClientVpnState
import suhareb.relay.vpn.RelayVpnService
import kotlinx.coroutines.delay
import java.net.Inet4Address

@Suppress("DEPRECATION")
private fun detectGateway(context: Context): String? {
    val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
    for (n in cm.allNetworks) {
        val caps = cm.getNetworkCapabilities(n) ?: continue
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
        val lp = cm.getLinkProperties(n) ?: continue
        lp.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress?.let { return it }
        lp.routes.firstOrNull { it.gateway is Inet4Address && it.gateway?.isAnyLocalAddress == false }
            ?.gateway?.hostAddress?.let { return it }
    }
    return null
}

private val ipv4 = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")

@Composable
fun ClientScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val status by ClientVpn.status.collectAsStateWithLifecycle()
    var host by rememberSaveable { mutableStateOf("") }
    var port by rememberSaveable { mutableStateOf("8282") }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(Unit) {
        if (host.isBlank()) host = detectGateway(context).orEmpty()
        while (true) { now = System.currentTimeMillis(); delay(1000) }
    }

    val hostValid = ipv4.matchEntire(host.trim())?.groupValues?.drop(1)?.all { it.toInt() in 0..255 } == true
    val portValue = port.toIntOrNull()
    val portValid = portValue != null && portValue in 1..65535
    val busy = status.state == ClientVpnState.CONNECTING || status.state == ClientVpnState.CONNECTED

    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK && hostValid && portValid) {
            RelayVpnService.start(context, host.trim(), portValue!!)
        }
    }

    ScreenScaffold("Receive through a Relay", onBack = onBack) {
        item {
            InfoBanner(
                "Use this on the phone that receives the connection. First join the sharing Wi-Fi of the other phone (scan its QR code), then connect here. " +
                    "Relay will tunnel every app on this phone through the other phone\u2019s proxy, even apps that ignore proxy settings."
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
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(if (error) Icons.Rounded.Error else Icons.Rounded.VpnKey, null, Modifier.size(28.dp))
                        Text(
                            when (status.state) {
                                ClientVpnState.IDLE -> "Not connected"
                                ClientVpnState.CONNECTING -> "Connecting\u2026"
                                ClientVpnState.CONNECTED -> "Tunnelling all apps"
                                ClientVpnState.ERROR -> "Couldn\u2019t connect"
                            },
                            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold
                        )
                    }
                    if (status.state == ClientVpnState.CONNECTED) {
                        Text("Via ${status.host}:${status.port} \u00B7 ${formatDuration((now - status.startedAtMillis) / 1000)}")
                        Text("\u2193 ${formatBytes(status.downBytes)}   \u2191 ${formatBytes(status.upBytes)}   \u00B7 ${status.activeFlows} connections")
                    }
                    if (error && status.error != null) Text(status.error!!)
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = host, onValueChange = { host = it.trim().take(15) },
                    label = { Text("Relay address (the other phone)") },
                    supportingText = { Text("Usually detected automatically, e.g. 192.168.49.1") },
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
                if (busy) {
                    OutlinedButton(onClick = { RelayVpnService.stop(context) }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Rounded.Stop, null, Modifier.size(18.dp))
                        Text("Disconnect", Modifier.padding(start = 8.dp))
                    }
                } else {
                    Button(
                        enabled = hostValid && portValid,
                        onClick = {
                            val intent = VpnService.prepare(context)
                            if (intent != null) consent.launch(intent) else RelayVpnService.start(context, host.trim(), portValue!!)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Connect") }
                }
            }
        }
        item {
            InfoBanner(
                "Carried: all TCP traffic (web, apps, streaming over HTTPS) and DNS. Not carried: UDP such as QUIC/HTTP3, games, voice and video calls, and IPv6. Apps fall back to TCP where they can. " +
                    "Android will show a VPN key icon. While connected, only the other phone\u2019s internet is used.",
                icon = Icons.Rounded.Warning,
                container = MaterialTheme.colorScheme.tertiaryContainer,
                content = MaterialTheme.colorScheme.onTertiaryContainer
            )
        }
    }
}

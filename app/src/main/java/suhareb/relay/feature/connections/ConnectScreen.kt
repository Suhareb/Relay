package suhareb.relay.feature.connections

import android.content.Intent
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import suhareb.relay.LocalContainer
import suhareb.relay.core.designsystem.animatedItem
import suhareb.relay.core.designsystem.InfoBanner
import suhareb.relay.core.designsystem.ScreenScaffold
import suhareb.relay.core.designsystem.SectionHeader
import suhareb.relay.core.designsystem.rememberCopier
import suhareb.relay.core.util.RelayLink
import suhareb.relay.core.util.WifiQr
import suhareb.relay.core.util.qrBitmap
import suhareb.relay.domain.AppSettings
import suhareb.relay.domain.SharingStatus

private val platformSteps = listOf(
    "Android" to "Open Settings \u2192 Network & internet \u2192 Wi-Fi and join the network. Open the network\u2019s details, choose Proxy \u2192 Manual, and enter the host and port below.",
    "iOS" to "Open Settings \u2192 Wi-Fi and join the network. Tap the (i) next to it, choose Configure Proxy \u2192 Manual, enter Server and Port, then Save.",
    "Windows" to "Open Settings \u2192 Network & internet \u2192 Proxy. Under Manual proxy setup choose Set up, switch on Use a proxy server, enter the address and port, then Save.",
    "macOS" to "Open System Settings \u2192 Network \u2192 Wi-Fi \u2192 Details \u2192 Proxies. Turn on Web Proxy (HTTP) and Secure Web Proxy (HTTPS), enter the server and port, then click OK.",
    "Linux" to "GNOME: Settings \u2192 Network \u2192 Network Proxy \u2192 Manual, and fill in HTTP and HTTPS. In a terminal: export http_proxy=http://HOST:PORT https_proxy=http://HOST:PORT"
)

@Composable
fun ConnectScreen(onBack: () -> Unit) {
    val container = LocalContainer.current
    val state by container.sharing.state.collectAsStateWithLifecycle()
    val settings by container.settings.settings.collectAsStateWithLifecycle(AppSettings())
    val copy = rememberCopier()
    val context = LocalContext.current
    val net = state.downstream
    val host = net?.hostAddress
    val port = state.proxyPort
    var showPassword by remember(settings.showPassword) { mutableStateOf(settings.showPassword) }
    var manualOpen by remember { mutableStateOf(false) }
    var expandedOs by remember { mutableStateOf<String?>(null) }
    var qrMode by remember { mutableIntStateOf(0) }

    ScreenScaffold("Connect devices", onBack = onBack) {
        if (state.status != SharingStatus.ACTIVE || net == null || host == null) {
            animatedItem(0) { InfoBanner("Start sharing first. Connection details appear here once the network is up.") }
            return@ScreenScaffold
        }
        val proxyText = "$host:$port"
        val wifiPayload = net.ssid?.let { WifiQr.payload(it, net.password) }

        animatedItem(1) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest)) {
                Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val mode = if (qrMode == 1 && wifiPayload == null) 0 else qrMode
                    val payload = when (mode) {
                        0 -> RelayLink.payload(net.ssid, net.password, host, port)
                        1 -> wifiPayload ?: "http://$proxyText"
                        else -> "http://$proxyText"
                    }
                    val bitmap = remember(payload) { qrBitmap(payload) }
                    Image(bitmap.asImageBitmap(), contentDescription = "QR code", modifier = Modifier.size(220.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        androidx.compose.material3.FilterChip(selected = mode == 0, onClick = { qrMode = 0 }, label = { Text("Relay app") })
                        if (wifiPayload != null) {
                            androidx.compose.material3.FilterChip(selected = mode == 1, onClick = { qrMode = 1 }, label = { Text("Wi-Fi") })
                        }
                        androidx.compose.material3.FilterChip(selected = mode == 2, onClick = { qrMode = 2 }, label = { Text("Proxy") })
                    }
                    Text(
                        when (mode) {
                            0 -> "Scan with Relay on another Android phone (Home \u2192 Receive through another Relay). It joins the network and tunnels every app automatically."
                            1 -> "Any camera app can scan this to join the Wi-Fi. The proxy still has to be set afterwards."
                            else -> "Contains the proxy address only."
                        },
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        animatedItem(2) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (net.ssid != null) {
                        DetailRow(Icons.Rounded.Wifi, "SSID", net.ssid, onCopy = { copy(net.ssid) })
                        net.password?.let { pw ->
                            DetailRow(
                                Icons.Rounded.Lock, "Password", pw,
                                transformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                onCopy = { copy(pw) },
                                extra = {
                                    IconButton(onClick = { showPassword = !showPassword }) {
                                        Icon(if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, "Toggle password")
                                    }
                                }
                            )
                        }
                        Text("Security: ${net.security}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        Text(
                            "Join the hotspot you turned on in Android settings. Its name and password are shown there.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    DetailRow(Icons.Rounded.Wifi, "Proxy host", host, onCopy = { copy(host) })
                    DetailRow(Icons.Rounded.Wifi, "Proxy port", port.toString(), onCopy = { copy(port.toString()) })
                }
            }
        }

        animatedItem(3) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FilledTonalButton(onClick = { copy("Proxy host: $host\nProxy port: $port") }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Rounded.ContentCopy, null, Modifier.size(18.dp))
                    Text("Copy proxy", Modifier.padding(start = 8.dp))
                }
                FilledTonalButton(
                    onClick = {
                        val text = buildString {
                            append("Join Wi-Fi network").append(net.ssid?.let { " \"$it\"" } ?: " (hotspot)").append('\n')
                            net.password?.let { append("Password: ").append(it).append('\n') }
                            append("Then set a manual HTTP proxy: $host port $port")
                        }
                        context.startActivity(
                            Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Share instructions")
                        )
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.Share, null, Modifier.size(18.dp))
                    Text("Share", Modifier.padding(start = 8.dp))
                }
            }
        }

        animatedItem(4) {
            InfoBanner(
                "Only apps that follow the system proxy settings will use your connection. Apps that ignore the proxy won\u2019t work, unless the other device is an Android phone running Relay: it can use \u201CReceive through another Relay\u201D to tunnel every app.",
                icon = Icons.Rounded.Warning,
                container = MaterialTheme.colorScheme.tertiaryContainer,
                content = MaterialTheme.colorScheme.onTertiaryContainer
            )
        }

        animatedItem(5) { SectionHeader("How to connect") }
        items(platformSteps) { (os, steps) ->
            Card(modifier = Modifier.animateContentSize(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.padding(16.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(os, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        IconButton(onClick = { expandedOs = if (expandedOs == os) null else os }) {
                            Icon(if (expandedOs == os) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, "Expand $os")
                        }
                    }
                    if (expandedOs == os) {
                        Text(steps.replace("HOST", host).replace("PORT", port.toString()), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }

        animatedItem(6) {
            Card(modifier = Modifier.animateContentSize(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Manual proxy setup", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        IconButton(onClick = { manualOpen = !manualOpen }) {
                            Icon(if (manualOpen) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, "Expand manual setup")
                        }
                    }
                    if (manualOpen) {
                        Text("Type: HTTP (supports HTTPS via CONNECT)\nHost: $host\nPort: $port\nAuthentication: none", style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
                        Text(
                            "Only devices on the sharing network can connect. Relay refuses clients outside private address ranges and destinations on private networks.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    value: String,
    transformation: VisualTransformation = VisualTransformation.None,
    onCopy: () -> Unit,
    extra: @Composable () -> Unit = {}
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val shown = transformation.filter(androidx.compose.ui.text.AnnotatedString(value)).text.text
            Text(shown, style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Monospace)
        }
        extra()
        IconButton(onClick = onCopy) { Icon(Icons.Rounded.ContentCopy, "Copy $label") }
    }
}

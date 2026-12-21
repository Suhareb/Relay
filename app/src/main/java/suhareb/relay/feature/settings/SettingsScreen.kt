package suhareb.relay.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.datastore.preferences.core.MutablePreferences
import android.os.Build
import suhareb.relay.AppContainer
import suhareb.relay.LocalContainer
import suhareb.relay.core.designsystem.animatedItem
import suhareb.relay.core.designsystem.AccentPresets
import suhareb.relay.core.designsystem.ChoiceChips
import suhareb.relay.core.designsystem.InfoBanner
import suhareb.relay.core.designsystem.ScreenScaffold
import suhareb.relay.core.designsystem.SectionHeader
import suhareb.relay.core.designsystem.SwitchRow
import suhareb.relay.data.Keys
import suhareb.relay.domain.AdBlockMode
import suhareb.relay.domain.AppSettings
import java.text.DateFormat
import java.util.Date
import suhareb.relay.domain.ConnectionMode
import suhareb.relay.domain.DownstreamType
import suhareb.relay.domain.SpeedUnit
import suhareb.relay.domain.ThemeMode
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

const val GITHUB_URL = "https://github.com/your-username/relay" // Replace with your repository URL before publishing

data class SettingsUi(
    val settings: AppSettings = AppSettings(),
    val sharingActive: Boolean = false,
    val vpnActive: Boolean = false,
    val historyCount: Int = 0,
    val savedPassword: String? = null
)

class SettingsViewModel(private val c: AppContainer) : ViewModel() {
    val ui: StateFlow<SettingsUi> = combine(
        c.settings.settings, c.sharing.state, c.upstreamMonitor.vpnActive(), c.history.entries, c.settings.savedPassword
    ) { s, sharing, vpn, h, pw -> SettingsUi(s, sharing.isRunning, vpn, h.size, pw) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUi())

    fun update(block: MutablePreferences.() -> Unit) { viewModelScope.launch { c.settings.update(block) } }
    val adStatus = c.adBlocker.status
    val adAllow = c.settings.adAllow
    val adCustom = c.settings.adCustom
    fun updateBlocklist(url: String) {
        viewModelScope.launch {
            c.settings.update { this[Keys.AD_URL] = url }
            c.adBlocker.update(url)
        }
    }
    fun saveAllow(text: String) { viewModelScope.launch { c.settings.setAdAllow(text) } }
    fun saveCustom(text: String) { viewModelScope.launch { c.settings.setAdCustom(text) } }
    fun savePassword(password: String?) { viewModelScope.launch { c.settings.setPassword(password) } }
    fun clearHistory() { viewModelScope.launch { c.history.clear() } }
}

@Composable
fun SettingsScreen() {
    val container = LocalContainer.current
    val vm: SettingsViewModel = viewModel(factory = viewModelFactory { initializer { SettingsViewModel(container) } })
    val ui by vm.ui.collectAsStateWithLifecycle()
    val s = ui.settings
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    val versionName = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()
    }
    var portText by remember(s.proxyPort) { mutableStateOf(s.proxyPort.toString()) }
    val portValue = portText.toIntOrNull()
    val portValid = portValue != null && portValue in 1024..65535
    val dynamicAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    ScreenScaffold("Settings") {
        animatedItem(0) { SectionHeader("Appearance") }
        animatedItem(1) {
            SettingsCard {
                ChoiceChips(
                    listOf(ThemeMode.SYSTEM to "System", ThemeMode.LIGHT to "Light", ThemeMode.DARK to "Dark"), s.theme
                ) { v -> vm.update { this[Keys.THEME] = v.name } }
                SwitchRow(
                    "Material You dynamic colors", s.dynamicColor && dynamicAvailable,
                    { v -> vm.update { this[Keys.DYNAMIC] = v } },
                    subtitle = if (dynamicAvailable) "Use colors from your wallpaper" else "Requires Android 12 or newer",
                    enabled = dynamicAvailable
                )
                SwitchRow(
                    "Haptic feedback", s.hapticsEnabled, { v -> vm.update { this[Keys.HAPTICS] = v } },
                    subtitle = "Subtle vibration on taps and connection changes"
                )
                val accentActive = !(s.dynamicColor && dynamicAvailable)
                Text(
                    "Accent color" + if (accentActive) "" else " (turn off dynamic colors to use)",
                    style = MaterialTheme.typography.bodyMedium
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    AccentPresets.forEachIndexed { i, color ->
                        val selected = s.accentIndex == i
                        androidx.compose.foundation.layout.Box(
                            Modifier.size(36.dp).clip(CircleShape).background(color)
                                .then(if (selected) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier)
                                .clickable(enabled = accentActive) { vm.update { this[Keys.ACCENT] = if (selected) -1 else i } }
                        )
                    }
                }
            }
        }

        animatedItem(2) { SectionHeader("Network") }
        animatedItem(3) {
            SettingsCard {
                Text("Default connection mode", style = MaterialTheme.typography.bodyLarge)
                ChoiceChips(ConnectionMode.entries.map { it to it.label }, s.mode, enabled = !ui.sharingActive) { v ->
                    vm.update { this[Keys.MODE] = v.name }
                }
                Text("Sharing network type", style = MaterialTheme.typography.bodyLarge)
                ChoiceChips(DownstreamType.entries.map { it to it.label }, s.downstream, enabled = !ui.sharingActive) { v ->
                    vm.update { this[Keys.DOWNSTREAM] = v.name }
                }
                Text(s.downstream.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    value = portText,
                    onValueChange = { t ->
                        portText = t.filter { it.isDigit() }.take(5)
                        val v = portText.toIntOrNull()
                        if (v != null && v in 1024..65535) vm.update { this[Keys.PORT] = v }
                    },
                    label = { Text("Proxy port (1024\u201365535)") },
                    isError = !portValid,
                    enabled = !ui.sharingActive,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                SwitchRow(
                    "Connection checks", s.autoChecks, { v -> vm.update { this[Keys.AUTO_CHECKS] = v } },
                    subtitle = "Measure latency every 15 s by opening a connection to 1.1.1.1. This is the only traffic Relay creates itself."
                )
                SwitchRow(
                    "Auto-connect to Relay networks", s.autoConnect, { v -> vm.update { this[Keys.AUTO_CONNECT] = v } },
                    subtitle = "When this phone joins a Wi-Fi network shared by another Relay, start the VPN automatically. Relay briefly checks the network\u2019s gateway."
                )
                Text("Session timeout", style = MaterialTheme.typography.bodyLarge)
                ChoiceChips(listOf(0 to "Off", 30 to "30 min", 60 to "1 h", 120 to "2 h"), s.sessionTimeoutMin) { v ->
                    vm.update { this[Keys.TIMEOUT] = v }
                }
                SwitchRow(
                    "Connection notifications", s.notifications, { v -> vm.update { this[Keys.NOTIFY] = v } },
                    subtitle = "Alert me when the upstream connection drops"
                )
                SwitchRow(
                    "Route through VPN", s.routeThroughVpn, { v -> vm.update { this[Keys.ROUTE_VPN] = v } },
                    subtitle = "Send shared traffic through the phone\u2019s active VPN instead of the Wi-Fi / mobile network. Only affects apps that use the proxy.",
                    enabled = !ui.sharingActive
                )
                Text("Speed unit", style = MaterialTheme.typography.bodyLarge)
                ChoiceChips(SpeedUnit.entries.map { it to it.label }, s.speedUnit) { v -> vm.update { this[Keys.SPEED_UNIT] = v.name } }
            }
        }

        animatedItem(8) { SectionHeader("Ad blocking") }

        animatedItem(8) { AdBlockCard(vm, s) }

        animatedItem(4) { SectionHeader("Security") }
        animatedItem(5) {
            SettingsCard {
                SwitchRow("Show password by default", s.showPassword, { v -> vm.update { this[Keys.SHOW_PASSWORD] = v } })
                SwitchRow("Confirm before stopping", s.confirmStop, { v -> vm.update { this[Keys.CONFIRM_STOP] = v } })
                PasswordSetting(ui.savedPassword, ui.sharingActive) { vm.savePassword(it) }
                Text("VPN status", style = MaterialTheme.typography.bodyLarge)
                Text(
                    if (ui.vpnActive) {
                        if (s.routeThroughVpn) "A VPN is active. Proxy traffic from client devices uses it."
                        else "A VPN is active, but shared traffic bypasses it. Turn on \u201CRoute through VPN\u201D to change that."
                    } else "No VPN detected.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        animatedItem(6) { SectionHeader("Privacy") }
        animatedItem(7) {
            SettingsCard {
                SwitchRow("Keep session history", s.saveHistory, { v -> vm.update { this[Keys.SAVE_HISTORY] = v } }, subtitle = "Stored only on this phone")
                OutlinedButton(onClick = vm::clearHistory, enabled = ui.historyCount > 0) { Text("Clear history (${ui.historyCount})") }
                Text(
                    "Relay has no ads, accounts, analytics or telemetry. It makes no network connections of its own except the optional latency check above. Proxy traffic passes straight through your phone and is not logged.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "Open-source licenses: Relay is Apache-2.0. It uses AndroidX, Jetpack Compose, Kotlin and Coroutines (Apache-2.0) and ZXing core (Apache-2.0).",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        animatedItem(8) { SectionHeader("About") }
        animatedItem(9) {
            SettingsCard {
                Text("Relay $versionName", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("License: Apache-2.0", style = MaterialTheme.typography.bodyMedium)
                Text("Developed by the Relay contributors. Pull requests, bug reports and hardware test results are welcome.", style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(onClick = { uriHandler.openUri(GITHUB_URL) }) { Text("GitHub repository") }
            }
        }
        animatedItem(10) { InfoBanner("Relay shares through an HTTP proxy. It cannot turn Android\u2019s own hotspot on or off, and apps that ignore proxy settings won\u2019t use the shared connection.") }
    }
}


@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
    }
}

@Composable
private fun PasswordSetting(saved: String?, locked: Boolean, onSave: (String?) -> Unit) {
    var text by remember(saved) { mutableStateOf(saved.orEmpty()) }
    var visible by remember { mutableStateOf(false) }
    val valid = text.length in 8..63 && text.all { it.code in 32..126 }
    Text("Sharing password", style = MaterialTheme.typography.bodyLarge)
    Text(
        "Set it once and Relay reuses it every time (Wi-Fi Direct, Android 10+). Leave it unset for a new random password each session. Stored encrypted with the Android Keystore and never logged. Local-only and system hotspots always use Android\u2019s own password.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    OutlinedTextField(
        value = text, onValueChange = { text = it.take(63) },
        label = { Text("Password (8\u201363 characters)") },
        singleLine = true, enabled = !locked, isError = text.isNotEmpty() && !valid,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            IconButton(onClick = { visible = !visible }) {
                Icon(if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, "Show or hide password")
            }
        },
        modifier = Modifier.fillMaxWidth()
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { onSave(text) }, enabled = valid && !locked && text != saved) { Text("Save") }
        OutlinedButton(onClick = { text = ""; onSave(null) }, enabled = saved != null && !locked) { Text("Use random") }
    }
}

private val adListPresets = listOf(
    "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts" to "StevenBlack",
    "https://adguardteam.github.io/AdGuardSDNSFilter/Filters/filter.txt" to "AdGuard DNS",
    "https://cdn.jsdelivr.net/gh/hagezi/dns-blocklists@latest/domains/light.txt" to "HaGeZi Light"
)

@Composable
private fun AdBlockCard(vm: SettingsViewModel, s: AppSettings) {
    val status by vm.adStatus.collectAsStateWithLifecycle()
    val allow by vm.adAllow.collectAsStateWithLifecycle(initialValue = "")
    val custom by vm.adCustom.collectAsStateWithLifecycle(initialValue = "")
    var url by remember(s.adListUrl) { mutableStateOf(s.adListUrl) }
    var allowText by remember(allow) { mutableStateOf(allow) }
    var customText by remember(custom) { mutableStateOf(custom) }

    SettingsCard {
        SwitchRow(
            "Block ads for devices using this phone", s.serverAdBlock, { v -> vm.update { this[Keys.AD_SERVER] = v } },
            subtitle = "Applies to computers using the proxy (by website name) and to Relay phones that use this phone\u2019s DNS. Android doesn\u2019t let apps filter this phone\u2019s own traffic."
        )
        Text("On this phone\u2019s VPN (when receiving)", style = MaterialTheme.typography.bodyLarge)
        ChoiceChips(
            listOf(AdBlockMode.OFF to "Off", AdBlockMode.AUTO to "Auto", AdBlockMode.LOCAL to "This phone"), s.receiverAdBlock
        ) { v -> vm.update { this[Keys.AD_MODE] = v.name } }
        Text(
            when (s.receiverAdBlock) {
                AdBlockMode.OFF -> "No filtering on this phone."
                AdBlockMode.AUTO -> "Uses the sharing phone\u2019s blocking when it has it switched on, otherwise blocks on this phone."
                AdBlockMode.LOCAL -> "Always blocks on this phone, whatever the sharing phone does."
            },
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text("Blocklist", style = MaterialTheme.typography.bodyLarge)
        Text(
            buildString {
                append("${status.domainCount} domains \u00B7 ${status.source}")
                if (status.updatedAt > 0) append(" \u00B7 ").append(DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(status.updatedAt)))
            },
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        ChoiceChips(adListPresets.map { it.first to it.second }, url) { url = it }
        OutlinedTextField(
            value = url, onValueChange = { url = it.trim() },
            label = { Text("List address (https)") }, singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        Button(onClick = { vm.updateBlocklist(url) }, enabled = !status.busy && url.startsWith("https://")) {
            Text(if (status.busy) "Updating\u2026" else "Update blocklist")
        }
        status.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        Text(
            "Relay only downloads a list when you tap Update. While a Relay VPN is connected this phone may have no direct internet, so update before connecting.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        OutlinedTextField(
            value = allowText, onValueChange = { allowText = it },
            label = { Text("Never block (one domain per line)") }, minLines = 2, maxLines = 6, modifier = Modifier.fillMaxWidth()
        )
        OutlinedButton(onClick = { vm.saveAllow(allowText) }, enabled = allowText != allow) { Text("Save allow list") }
        OutlinedTextField(
            value = customText, onValueChange = { customText = it },
            label = { Text("Always block (one domain per line)") }, minLines = 2, maxLines = 6, modifier = Modifier.fillMaxWidth()
        )
        OutlinedButton(onClick = { vm.saveCustom(customText) }, enabled = customText != custom) { Text("Save custom list") }
        Text(
            "Blocking works by website name. Apps with their own built-in ad servers, and browsers using their own secure DNS, can bypass it; turn off \u201CSecure DNS\u201D in the browser if ads still appear. Strict Private DNS on Android also bypasses it.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

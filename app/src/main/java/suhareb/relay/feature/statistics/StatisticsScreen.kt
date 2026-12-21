package suhareb.relay.feature.statistics

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import suhareb.relay.core.designsystem.ChoiceChips
import suhareb.relay.core.designsystem.ScreenScaffold
import suhareb.relay.core.designsystem.SectionHeader
import suhareb.relay.core.designsystem.TrafficChart
import suhareb.relay.core.util.formatBytes
import suhareb.relay.core.util.formatDuration
import suhareb.relay.core.util.formatSpeed
import suhareb.relay.domain.AppSettings
import suhareb.relay.domain.SessionRecord
import suhareb.relay.domain.SharingState
import suhareb.relay.domain.SharingStatus
import suhareb.relay.domain.TrafficSample
import suhareb.relay.domain.TrafficTotals
import suhareb.relay.vpn.ClientVpn
import suhareb.relay.vpn.ClientVpnState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import java.text.DateFormat
import java.util.Date

data class StatsUi(
    val sharing: SharingState = SharingState(),
    val samples: List<TrafficSample> = emptyList(),
    val totals: TrafficTotals = TrafficTotals(),
    val latencyMs: Int? = null,
    val interruptions: Int = 0,
    val errors: List<String> = emptyList(),
    val settings: AppSettings = AppSettings(),
    val history: List<SessionRecord> = emptyList(),
    val receiving: Boolean = false,
    val receiverStartedAt: Long = 0
)

class StatisticsViewModel(c: AppContainer) : ViewModel() {
    private val a = combine(c.sharing.state, c.sharing.samples, c.sharing.totals, c.sharing.latencyMs) { s, sm, t, l ->
        StatsUi(sharing = s, samples = sm, totals = t, latencyMs = l)
    }
    private val b = combine(c.sharing.interruptions, c.sharing.proxyErrors, c.settings.settings, c.history.entries) { i, e, st, h ->
        arrayOf<Any>(i, e, st, h)
    }
    @Suppress("UNCHECKED_CAST")
    val ui: StateFlow<StatsUi> = combine(a, b, ClientVpn.status, ClientVpn.samples) { base0, x, cs, clientSamples ->
        val receiving = cs.state == ClientVpnState.CONNECTED
        val base = if (receiving) {
            base0.copy(
                samples = clientSamples, totals = TrafficTotals(cs.downBytes, cs.upBytes),
                receiving = true, receiverStartedAt = cs.startedAtMillis
            )
        } else base0
        base.copy(
            interruptions = x[0] as Int, errors = x[1] as List<String>,
            settings = x[2] as AppSettings, history = x[3] as List<SessionRecord>
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StatsUi())
}

@Composable
fun StatisticsScreen() {
    val container = LocalContainer.current
    val vm: StatisticsViewModel = viewModel(factory = viewModelFactory { initializer { StatisticsViewModel(container) } })
    val ui by vm.ui.collectAsStateWithLifecycle()
    var window by remember { mutableIntStateOf(60) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1000) } }

    val unit = ui.settings.speedUnit
    val last = ui.samples.lastOrNull()
    val active = ui.sharing.status == SharingStatus.ACTIVE || ui.receiving
    val shown = ui.samples.takeLast(window)

    ScreenScaffold("Statistics") {
        animatedItem(0) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(Modifier.fillMaxWidth()) {
                        Readout("Download", formatSpeed(last?.downBps ?: 0, unit), Modifier.weight(1f))
                        Readout("Upload", formatSpeed(last?.upBps ?: 0, unit), Modifier.weight(1f))
                    }
                    ChoiceChips(listOf(60 to "1 min", 300 to "5 min", 600 to "10 min"), window) { window = it }
                    TrafficChart(ui.samples, window, unit)
                    Row(Modifier.fillMaxWidth()) {
                        Readout("Peak down", formatSpeed(shown.maxOfOrNull { it.downBps } ?: 0, unit), Modifier.weight(1f))
                        Readout("Peak up", formatSpeed(shown.maxOfOrNull { it.upBps } ?: 0, unit), Modifier.weight(1f))
                    }
                }
            }
        }
        animatedItem(1) { SectionHeader(if (ui.receiving) "This session (receiving)" else "This session") }
        animatedItem(2) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Stat("Downloaded", formatBytes(ui.totals.down))
                    Stat("Uploaded", formatBytes(ui.totals.up))
                    Stat("Total", formatBytes(ui.totals.down + ui.totals.up))
                    Stat("Uptime", if (active) formatDuration((now - (if (ui.receiving) ui.receiverStartedAt else ui.sharing.startedAtMillis)) / 1000) else "Not sharing")
                    Stat(
                        "Latency",
                        ui.latencyMs?.let { "$it ms" }
                            ?: if (ui.settings.autoChecks) "Measuring\u2026" else "Off (enable connection checks in Settings)"
                    )
                    Stat("Interruptions", ui.interruptions.toString())
                }
            }
        }
        if (ui.errors.isNotEmpty()) {
            animatedItem(3) { SectionHeader("Recent proxy problems") }
            animatedItem(4) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        ui.errors.asReversed().forEach {
                            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer)
                        }
                    }
                }
            }
        }
        animatedItem(5) { SectionHeader("History (stored only on this phone)") }
        if (ui.history.isEmpty()) {
            animatedItem(6) { Text("No saved sessions.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(4.dp)) }
        }
        items(ui.history) { r ->
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(r.startMillis)),
                        style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        "${r.mode.label} \u00B7 ${formatDuration(r.durationSec)} \u00B7 \u2193 ${formatBytes(r.down)} \u2191 ${formatBytes(r.up)}",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }
    }
}

@Composable
private fun Readout(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Stat(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}

package suhareb.relay.feature.home

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import suhareb.relay.LocalContainer
import suhareb.relay.feature.client.ReceiverCard
import suhareb.relay.core.designsystem.animatedItem
import suhareb.relay.core.designsystem.InfoBanner
import suhareb.relay.core.designsystem.LocalHaptics
import suhareb.relay.core.designsystem.TrafficChart
import suhareb.relay.core.permissions.PermissionHelper
import suhareb.relay.core.util.formatDuration
import suhareb.relay.core.util.formatSpeed
import suhareb.relay.domain.AdBlockMode
import suhareb.relay.domain.ConnectionMode
import suhareb.relay.domain.SharingStatus
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class, ExperimentalAnimationApi::class)
@Composable
fun HomeScreen(onOpenConnect: () -> Unit) {
    val container = LocalContainer.current
    val vm: HomeViewModel = viewModel(factory = viewModelFactory { initializer { HomeViewModel(container) } })
    val ui by vm.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val state = ui.sharing
    val cs = MaterialTheme.colorScheme
    var confirmStop by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LifecycleResumeEffect(Unit) {
        vm.refresh()
        onPauseOrDispose { }
    }
    // Opening Home (and every 10 s while it is visible) looks for a Relay Wi-Fi and connects automatically.
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                container.receiver.scanNow()
                delay(10_000)
            }
        }
    }
    val haptics = LocalHaptics.current
    var previousStatus by remember { mutableStateOf(state.status) }
    LaunchedEffect(state.status) {
        if (state.status != previousStatus) {
            when (state.status) {
                SharingStatus.ACTIVE -> haptics.confirm()
                SharingStatus.ERROR -> haptics.reject()
                SharingStatus.OFF -> if (previousStatus == SharingStatus.ACTIVE) haptics.tick()
                SharingStatus.STARTING -> Unit
            }
            previousStatus = state.status
        }
    }
    LaunchedEffect(state.status) {
        while (state.status == SharingStatus.ACTIVE) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        vm.refresh()
        if (PermissionHelper.missingRequired(context, ui.settings.downstream).isEmpty()) vm.start()
    }
    fun startOrRequest() {
        if (PermissionHelper.missingRequired(context, ui.settings.downstream).isEmpty()) vm.start()
        else permissionLauncher.launch(PermissionHelper.required())
    }

    val active = state.status == SharingStatus.ACTIVE
    val busy = state.isRunning
    val cardColor by animateColorAsState(if (active) cs.primary else cs.surfaceContainerHigh, label = "card")
    val onCard = if (active) cs.onPrimary else cs.onSurface

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        animatedItem(0) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.WifiTethering, null, tint = cs.primary, modifier = Modifier.size(32.dp))
                Text(
                    "Relay", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 8.dp).weight(1f)
                )
            }
        }
        animatedItem(1) {
            Text("Your connection, shared.", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        }
        animatedItem(2) {
            Card(colors = CardDefaults.cardColors(containerColor = cardColor, contentColor = onCard), shape = MaterialTheme.shapes.large) {
                Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    PulsingIcon(busy, if (active) cs.onPrimary else cs.primary)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        AnimatedContent(
                            targetState = state.status,
                            transitionSpec = {
                                (fadeIn(tween(260)) + slideInVertically(tween(260)) { it / 3 }) togetherWith
                                    (fadeOut(tween(140)) + slideOutVertically(tween(140)) { -it / 3 })
                            },
                            label = "status"
                        ) { status ->
                            Text(
                                when (status) {
                                    SharingStatus.OFF -> "Sharing is off"
                                    SharingStatus.STARTING -> "Starting\u2026"
                                    SharingStatus.ACTIVE -> "Sharing is on"
                                    SharingStatus.ERROR -> "Couldn\u2019t start"
                                },
                                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold
                            )
                        }
                        Text(
                            if (active) formatDuration((now - state.startedAtMillis) / 1000) else ui.settings.mode.label,
                            style = MaterialTheme.typography.titleMedium
                        )
                        if (active) {
                            FilledTonalButton(
                                onClick = { haptics.click(); if (ui.settings.confirmStop) confirmStop = true else vm.stop() },
                                colors = ButtonDefaults.filledTonalButtonColors(containerColor = cs.primaryContainer, contentColor = cs.onPrimaryContainer)
                            ) {
                                Icon(Icons.Rounded.Stop, null, Modifier.size(18.dp))
                                Text("Stop sharing", Modifier.padding(start = 8.dp))
                            }
                        } else {
                            Button(onClick = { haptics.click(); if (busy) vm.stop() else startOrRequest() }) {
                                Icon(if (busy) Icons.Rounded.Stop else Icons.Rounded.PlayArrow, null, Modifier.size(18.dp))
                                Text(if (busy) "Cancel" else "Start sharing", Modifier.padding(start = 8.dp))
                            }
                        }
                    }
                }
            }
        }
        if (active) {
            animatedItem(3) {
                FilledTonalButton(onClick = onOpenConnect, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.QrCode2, null, Modifier.size(18.dp))
                    Text("Connect devices", Modifier.padding(start = 8.dp))
                }
            }
        }
        if (state.status == SharingStatus.ERROR && state.error != null) {
            animatedItem(4) {
                InfoBanner(state.error, icon = Icons.Rounded.Error, container = cs.errorContainer, content = cs.onErrorContainer)
            }
        }
        if (!busy) {
            items(ui.issues) { issue ->
                InfoBanner(
                    issue.message, icon = Icons.Rounded.Warning,
                    container = if (issue.blocking) cs.errorContainer else cs.tertiaryContainer,
                    content = if (issue.blocking) cs.onErrorContainer else cs.onTertiaryContainer
                )
            }
        }
        items(state.warnings) { w ->
            InfoBanner(w, icon = Icons.Rounded.Warning, container = cs.tertiaryContainer, content = cs.onTertiaryContainer)
        }
        animatedItem(5) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                ConnectionMode.entries.forEachIndexed { i, m ->
                    SegmentedButton(
                        selected = ui.settings.mode == m,
                        onClick = { haptics.tick(); vm.setMode(m) },
                        enabled = !busy,
                        shape = SegmentedButtonDefaults.itemShape(i, ConnectionMode.entries.size)
                    ) { Text(m.label) }
                }
            }
        }
        animatedItem(6) { ReceiverCard() }
        animatedItem(7) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OverviewTile("Upstream", if (ui.upstream.available) ui.upstream.label else "None", Modifier.weight(1f))
                OverviewTile(
                    "Downstream",
                    state.downstream?.ssid ?: if (active) state.downstream?.type?.label.orEmpty() else "Off",
                    Modifier.weight(1f)
                )
                OverviewTile(
                    "Clients",
                    if (active) "${ui.clients.count { it.isActive(now) && !it.blocked }} devices" else "\u2014",
                    Modifier.weight(1f)
                )
            }
        }
        animatedItem(8) {
            val last = ui.samples.lastOrNull()
            Card(colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow), shape = MaterialTheme.shapes.large) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(if (ui.receiving) "Traffic (receiving)" else "Traffic (live)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Row(Modifier.fillMaxWidth()) {
                        SpeedReadout("Download", formatSpeed(last?.downBps ?: 0, ui.settings.speedUnit), Icons.Rounded.ArrowDownward, cs.primary, Modifier.weight(1f))
                        SpeedReadout("Upload", formatSpeed(last?.upBps ?: 0, ui.settings.speedUnit), Icons.Rounded.ArrowUpward, cs.tertiary, Modifier.weight(1f))
                    }
                    TrafficChart(ui.samples, windowSeconds = 60, unit = ui.settings.speedUnit)
                    if (ui.adsBlocked > 0 || ui.settings.serverAdBlock || (ui.receiving && ui.settings.receiverAdBlock != AdBlockMode.OFF)) {
                        Text(
                            "Ads & trackers blocked: ${ui.adsBlocked}",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
        animatedItem(9) {
            Text(
                "Relay shares through a proxy. Devices must set Relay as their Wi-Fi proxy, and only apps that respect the proxy settings will use your connection. Android phones running Relay can instead use \u201CReceive through another Relay\u201D to tunnel every app.",
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant
            )
        }
    }

    if (confirmStop) {
        AlertDialog(
            onDismissRequest = { confirmStop = false },
            title = { Text("Stop sharing?") },
            text = { Text("Connected devices will lose access to your connection.") },
            confirmButton = { TextButton(onClick = { confirmStop = false; vm.stop() }) { Text("Stop") } },
            dismissButton = { TextButton(onClick = { confirmStop = false }) { Text("Keep sharing") } }
        )
    }
}

@Composable
private fun PulsingIcon(pulsing: Boolean, tint: Color) {
    val transition = rememberInfiniteTransition(label = "pulse")
    val scale by transition.animateFloat(
        1f, 1.22f, infiniteRepeatable(tween(1400, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "scale"
    )
    val alpha by transition.animateFloat(
        0.35f, 0.08f, infiniteRepeatable(tween(1400, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "alpha"
    )
    Box(Modifier.size(96.dp), contentAlignment = Alignment.Center) {
        if (pulsing) {
            Box(Modifier.size(76.dp).scale(scale).clip(CircleShape).background(tint.copy(alpha = alpha)))
        }
        Box(Modifier.size(72.dp).clip(CircleShape).background(tint.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.WifiTethering, null, tint = tint, modifier = Modifier.size(40.dp))
        }
    }
}

@Composable
private fun OverviewTile(label: String, value: String, modifier: Modifier) {
    Card(modifier, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f))) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun SpeedReadout(label: String, value: String, icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color, modifier: Modifier) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 4.dp))
        }
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

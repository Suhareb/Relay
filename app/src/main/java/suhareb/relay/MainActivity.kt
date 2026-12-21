package suhareb.relay

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import suhareb.relay.core.designsystem.LocalHaptics
import suhareb.relay.core.designsystem.RelayTheme
import suhareb.relay.core.designsystem.rememberHaptics
import suhareb.relay.domain.AppSettings

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val container = (application as RelayApp).container
        if (savedInstanceState == null && !container.sharing.state.value.isRunning) {
            suhareb.relay.core.network.WifiDirectProvider.cleanupStaleGroup(this)
        }
        setContent {
            val settings by container.settings.settings.collectAsStateWithLifecycle(AppSettings())
            val haptics = rememberHaptics(settings.hapticsEnabled)
            CompositionLocalProvider(LocalContainer provides container, LocalHaptics provides haptics) {
                RelayTheme(settings) { RelayRoot() }
            }
        }
    }
}

package suhareb.relay

import android.content.Context
import suhareb.relay.core.adblock.AdBlocker
import suhareb.relay.core.network.CapabilityChecker
import suhareb.relay.core.network.UpstreamMonitor
import suhareb.relay.data.HistoryRepository
import suhareb.relay.data.SettingsRepository
import suhareb.relay.service.SharingController
import suhareb.relay.vpn.ReceiverController
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Hand-written dependency container (keeps the build free of annotation processors). */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = SettingsRepository(appContext)
    val history = HistoryRepository(appContext)
    val upstreamMonitor = UpstreamMonitor(appContext)
    val capabilities = CapabilityChecker(appContext)
    val adBlocker = AdBlocker(appContext, scope, settings)
    val sharing = SharingController(appContext, scope, settings, history, upstreamMonitor, capabilities, adBlocker)
    val receiver = ReceiverController(appContext, scope, settings, sharing)

    init {
        scope.launch {
            settings.settings.map { it.autoConnect }.distinctUntilChanged().collect { on ->
                if (on) receiver.startWatching() else receiver.stopWatching()
            }
        }
    }
}

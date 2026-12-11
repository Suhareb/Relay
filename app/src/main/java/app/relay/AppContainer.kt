package app.relay

import android.content.Context
import app.relay.core.network.CapabilityChecker
import app.relay.core.network.UpstreamMonitor
import app.relay.data.HistoryRepository
import app.relay.data.SettingsRepository
import app.relay.service.SharingController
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
    val sharing = SharingController(appContext, scope, settings, history, upstreamMonitor, capabilities)
}

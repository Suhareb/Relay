package suhareb.relay

import android.app.Application
import suhareb.relay.service.Notifications

class RelayApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        Notifications.ensureChannels(this)
    }
}

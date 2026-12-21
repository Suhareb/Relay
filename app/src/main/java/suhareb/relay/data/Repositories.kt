package suhareb.relay.data

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import suhareb.relay.core.util.SecretStore
import suhareb.relay.domain.AdBlockMode
import suhareb.relay.domain.AppSettings
import suhareb.relay.domain.SavedNetwork
import suhareb.relay.domain.ConnectionMode
import suhareb.relay.domain.DownstreamType
import suhareb.relay.domain.SessionRecord
import suhareb.relay.domain.SpeedUnit
import suhareb.relay.domain.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.relayStore by preferencesDataStore(name = "relay_settings")

object Keys {
    val THEME = stringPreferencesKey("theme")
    val DYNAMIC = booleanPreferencesKey("dynamic_color")
    val ACCENT = intPreferencesKey("accent")
    val MODE = stringPreferencesKey("mode")
    val DOWNSTREAM = stringPreferencesKey("downstream")
    val PORT = intPreferencesKey("proxy_port")
    val AUTO_CHECKS = booleanPreferencesKey("auto_checks")
    val TIMEOUT = intPreferencesKey("session_timeout_min")
    val NOTIFY = booleanPreferencesKey("notifications")
    val SHOW_PASSWORD = booleanPreferencesKey("show_password")
    val CONFIRM_STOP = booleanPreferencesKey("confirm_stop")
    val ROUTE_VPN = booleanPreferencesKey("route_vpn")
    val SPEED_UNIT = stringPreferencesKey("speed_unit")
    val SAVE_HISTORY = booleanPreferencesKey("save_history")
    val HISTORY = stringPreferencesKey("history")
    val AUTO_CONNECT = booleanPreferencesKey("auto_connect")
    val PASSWORD_ENC = stringPreferencesKey("password_enc")
    val NETWORKS_ENC = stringPreferencesKey("networks_enc")
    val HAPTICS = booleanPreferencesKey("haptics")
    val AD_SERVER = booleanPreferencesKey("ad_server")
    val AD_MODE = stringPreferencesKey("ad_mode")
    val AD_URL = stringPreferencesKey("ad_url")
    val AD_ALLOW = stringPreferencesKey("ad_allow")
    val AD_CUSTOM = stringPreferencesKey("ad_custom")
    const val DEVICE_NAME_PREFIX = "dev_"
}

private inline fun <reified T : Enum<T>> String?.toEnum(default: T): T =
    enumValues<T>().firstOrNull { it.name == this } ?: default

class SettingsRepository(context: Context) {
    private val store = context.applicationContext.relayStore
    private val defaults = AppSettings()

    val settings: Flow<AppSettings> = store.data.map { p ->
        AppSettings(
            theme = p[Keys.THEME].toEnum(ThemeMode.SYSTEM),
            dynamicColor = p[Keys.DYNAMIC] ?: defaults.dynamicColor,
            accentIndex = p[Keys.ACCENT] ?: defaults.accentIndex,
            mode = p[Keys.MODE].toEnum(ConnectionMode.WIFI_REPEATER),
            downstream = p[Keys.DOWNSTREAM].toEnum(DownstreamType.AUTO),
            proxyPort = (p[Keys.PORT] ?: defaults.proxyPort).coerceIn(1024, 65535),
            autoChecks = p[Keys.AUTO_CHECKS] ?: defaults.autoChecks,
            sessionTimeoutMin = p[Keys.TIMEOUT] ?: defaults.sessionTimeoutMin,
            notifications = p[Keys.NOTIFY] ?: defaults.notifications,
            showPassword = p[Keys.SHOW_PASSWORD] ?: defaults.showPassword,
            confirmStop = p[Keys.CONFIRM_STOP] ?: defaults.confirmStop,
            routeThroughVpn = p[Keys.ROUTE_VPN] ?: defaults.routeThroughVpn,
            speedUnit = p[Keys.SPEED_UNIT].toEnum(SpeedUnit.AUTO),
            saveHistory = p[Keys.SAVE_HISTORY] ?: defaults.saveHistory,
            autoConnect = p[Keys.AUTO_CONNECT] ?: defaults.autoConnect,
            hapticsEnabled = p[Keys.HAPTICS] ?: defaults.hapticsEnabled,
            serverAdBlock = p[Keys.AD_SERVER] ?: defaults.serverAdBlock,
            receiverAdBlock = p[Keys.AD_MODE].toEnum(AdBlockMode.OFF),
            adListUrl = p[Keys.AD_URL] ?: defaults.adListUrl
        )
    }

    /** Locally chosen device names keyed by IP address. Never leaves the device. */
    val deviceNames: Flow<Map<String, String>> = store.data.map { p ->
        p.asMap().entries
            .filter { it.key.name.startsWith(Keys.DEVICE_NAME_PREFIX) }
            .associate { it.key.name.removePrefix(Keys.DEVICE_NAME_PREFIX) to it.value.toString() }
    }

    /** The user-chosen sharing password, encrypted at rest with the Android Keystore. */
    val savedPassword: Flow<String?> = store.data.map { p -> p[Keys.PASSWORD_ENC]?.let { SecretStore.decrypt(it) } }

    suspend fun setPassword(password: String?) {
        store.edit {
            if (password.isNullOrEmpty()) it.remove(Keys.PASSWORD_ENC) else it[Keys.PASSWORD_ENC] = SecretStore.encrypt(password)
        }
    }

    suspend fun current(): AppSettings = settings.first()

    suspend fun update(block: MutablePreferences.() -> Unit) {
        store.edit { it.block() }
    }

    suspend fun renameDevice(ip: String, name: String) {
        val key = stringPreferencesKey(Keys.DEVICE_NAME_PREFIX + ip)
        store.edit { if (name.isBlank()) it.remove(key) else it[key] = name.trim().take(40) }
    }

    /** Domains that must never be blocked / extra domains to block (one per line). */
    val adAllow: Flow<String> = store.data.map { it[Keys.AD_ALLOW].orEmpty() }
    val adCustom: Flow<String> = store.data.map { it[Keys.AD_CUSTOM].orEmpty() }

    suspend fun setAdAllow(text: String) { store.edit { it[Keys.AD_ALLOW] = text.take(20_000) } }
    suspend fun setAdCustom(text: String) { store.edit { it[Keys.AD_CUSTOM] = text.take(20_000) } }

    /** Relay networks joined from this phone, so the password never has to be typed or scanned again. */
    val savedNetworks: Flow<List<SavedNetwork>> = store.data.map { p ->
        p[Keys.NETWORKS_ENC]?.let { SecretStore.decrypt(it) }?.let { parseNetworks(it) }.orEmpty()
    }

    suspend fun saveNetwork(network: SavedNetwork) {
        store.edit { p ->
            val current = p[Keys.NETWORKS_ENC]?.let { SecretStore.decrypt(it) }?.let { parseNetworks(it) }.orEmpty()
            val updated = (current.filter { it.ssid != network.ssid } + network).takeLast(10)
            p[Keys.NETWORKS_ENC] = SecretStore.encrypt(serializeNetworks(updated))
        }
    }

    suspend fun forgetNetwork(ssid: String) {
        store.edit { p ->
            val current = p[Keys.NETWORKS_ENC]?.let { SecretStore.decrypt(it) }?.let { parseNetworks(it) }.orEmpty()
            val updated = current.filter { it.ssid != ssid }
            if (updated.isEmpty()) p.remove(Keys.NETWORKS_ENC) else p[Keys.NETWORKS_ENC] = SecretStore.encrypt(serializeNetworks(updated))
        }
    }

    companion object {
        private const val SEP = "\u0001"

        fun serializeNetworks(list: List<SavedNetwork>): String = list.joinToString("\n") {
            listOf(it.ssid, it.password.orEmpty(), it.host.orEmpty(), it.port?.toString().orEmpty())
                .joinToString(SEP) { f -> f.replace("\n", " ").replace(SEP, " ") }
        }

        fun parseNetworks(text: String): List<SavedNetwork> = text.lines().mapNotNull { line ->
            val f = line.split(SEP)
            if (f.size != 4 || f[0].isBlank()) null
            else SavedNetwork(f[0], f[1].ifEmpty { null }, f[2].ifEmpty { null }, f[3].toIntOrNull())
        }
    }
}

/** Local-only session history (never uploaded). */
class HistoryRepository(context: Context) {
    private val store = context.applicationContext.relayStore

    val entries: Flow<List<SessionRecord>> = store.data.map { parse(it[Keys.HISTORY]) }

    suspend fun add(record: SessionRecord) {
        store.edit { p ->
            val list = (listOf(record) + parse(p[Keys.HISTORY])).take(MAX_ENTRIES)
            p[Keys.HISTORY] = list.joinToString("\n") {
                "${it.startMillis}|${it.durationSec}|${it.down}|${it.up}|${it.mode.name}"
            }
        }
    }

    suspend fun clear() {
        store.edit { it.remove(Keys.HISTORY) }
    }

    companion object {
        const val MAX_ENTRIES = 50

        fun parse(raw: String?): List<SessionRecord> =
            raw.orEmpty().lines().mapNotNull { line ->
                val f = line.split("|")
                if (f.size != 5) return@mapNotNull null
                runCatching {
                    SessionRecord(
                        f[0].toLong(), f[1].toLong(), f[2].toLong(), f[3].toLong(),
                        ConnectionMode.valueOf(f[4])
                    )
                }.getOrNull()
            }
    }
}

package suhareb.relay.core.adblock

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import suhareb.relay.data.SettingsRepository
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Domain-based ad and tracker blocking shared by the sharing phone and the receiving phone's VPN.
 * Lists: a small built-in list, an optional downloaded list (only when you tap Update) and your own entries.
 */
class AdBlocker(
    private val context: Context,
    scope: CoroutineScope,
    private val settings: SettingsRepository
) : DomainFilter {
    data class Status(
        val domainCount: Int = 0,
        val source: String = "Built-in list",
        val updatedAt: Long = 0,
        val busy: Boolean = false,
        val error: String? = null
    )

    private val file = File(context.filesDir, "adblock.bin")
    @Volatile private var list: BlockList = BlockList.EMPTY
    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status.asStateFlow()
    @Volatile private var allowText = ""
    @Volatile private var customText = ""

    init {
        scope.launch(Dispatchers.IO) {
            combine(settings.adAllow, settings.adCustom) { a, c -> a to c }.collect { (a, c) ->
                allowText = a
                customText = c
                rebuild()
            }
        }
    }

    override fun isBlocked(domain: String): Boolean = list.isBlocked(domain)

    private fun rebuild() {
        val builtin = try {
            context.assets.open("default_blocklist.txt").bufferedReader().useLines { BlockListParser.parse(it) }
        } catch (_: IOException) {
            LongArray(0)
        }
        val downloaded = loadFile()
        val custom = BlockListParser.parse(customText.lineSequence())
        val allowed = BlockListParser.parse(allowText.lineSequence())
        val merged = BlockListParser.merge(builtin, downloaded, custom)
        list = BlockList(merged, allowed)
        _status.update {
            it.copy(
                domainCount = merged.size,
                source = if (file.exists()) "Downloaded list" else "Built-in list",
                updatedAt = if (file.exists()) file.lastModified() else 0
            )
        }
    }

    private fun loadFile(): LongArray {
        if (!file.exists()) return LongArray(0)
        return try {
            DataInputStream(BufferedInputStream(FileInputStream(file))).use { input ->
                val n = input.readInt()
                if (n < 0 || n > 5_000_000) return LongArray(0)
                LongArray(n) { input.readLong() }
            }
        } catch (_: IOException) {
            LongArray(0)
        }
    }

    /** Downloads [url] (hosts file, domain list or AdGuard-style rules) and replaces the downloaded list. */
    suspend fun update(url: String) = withContext(Dispatchers.IO) {
        _status.update { it.copy(busy = true, error = null) }
        try {
            require(url.startsWith("https://")) { "Use an https:// address." }
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", "Relay")
            if (conn.responseCode !in 200..299) throw IOException("The server answered ${conn.responseCode}.")
            val hashes = conn.inputStream.bufferedReader().use { BlockListParser.parse(it.lineSequence().take(3_000_000)) }
            conn.disconnect()
            if (hashes.isEmpty()) throw IOException("No domains found in that list.")
            val tmp = File(file.parentFile, "adblock.tmp")
            DataOutputStream(BufferedOutputStream(FileOutputStream(tmp))).use { out ->
                out.writeInt(hashes.size)
                for (h in hashes) out.writeLong(h)
            }
            if (!tmp.renameTo(file)) throw IOException("Couldn\u2019t save the list.")
            rebuild()
            _status.update { it.copy(busy = false) }
        } catch (e: Exception) {
            _status.update { it.copy(busy = false, error = e.message ?: "Download failed.") }
        }
    }
}

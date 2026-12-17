package suhareb.relay.core.network

import suhareb.relay.domain.ClientInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import suhareb.relay.core.util.SmallStackFactory

/** Where the proxy sends its outbound traffic (normally a specific Android [android.net.Network]). */
interface Upstream {
    fun resolve(host: String): List<InetAddress>
    fun connect(address: InetAddress, port: Int, timeoutMs: Int): Socket

    /** A UDP socket whose traffic leaves through the upstream network (used by [UdpRelay]). */
    fun newDatagramSocket(): java.net.DatagramSocket = java.net.DatagramSocket()
}

class ProxyException(val status: Int, message: String) : Exception(message)

data class ProxyRequest(
    val method: String,
    val target: String,
    val version: String,
    val headers: List<Pair<String, String>>
)

object HttpRequestParser {
    const val MAX_HEAD_BYTES = 16 * 1024

    fun parse(input: InputStream): ProxyRequest {
        val head = readHead(input)
        val lines = head.split("\r\n")
        val parts = lines[0].split(" ")
        if (parts.size != 3 || parts[0].isEmpty() || !parts[0].all { it in 'A'..'Z' || it in 'a'..'z' }) {
            throw ProxyException(400, "Malformed request line")
        }
        if (!parts[2].startsWith("HTTP/1.")) throw ProxyException(400, "Unsupported HTTP version")
        val headers = ArrayList<Pair<String, String>>()
        for (line in lines.drop(1)) {
            if (line.isEmpty()) continue
            val i = line.indexOf(':')
            if (i <= 0 || line[0] == ' ' || line[0] == '\t') throw ProxyException(400, "Malformed header")
            headers += line.substring(0, i).trim() to line.substring(i + 1).trim()
        }
        return ProxyRequest(parts[0].uppercase(), parts[1], parts[2], headers)
    }

    private fun readHead(input: InputStream): String {
        val out = ByteArrayOutputStream(512)
        var state = 0 // progress through \r\n\r\n
        while (true) {
            val b = input.read()
            if (b < 0) throw ProxyException(400, "Incomplete request")
            out.write(b)
            if (out.size() > MAX_HEAD_BYTES) throw ProxyException(431, "Request header too large")
            state = when {
                b == 13 && (state == 0 || state == 2) -> state + 1
                b == 10 && (state == 1 || state == 3) -> state + 1
                b == 13 -> 1
                else -> 0
            }
            if (state == 4) break
        }
        return out.toString(Charsets.ISO_8859_1.name()).removeSuffix("\r\n\r\n")
    }

    fun parseAuthority(authority: String, defaultPort: Int?): Pair<String, Int> {
        val host: String
        val port: Int?
        if (authority.startsWith("[")) {
            val end = authority.indexOf(']')
            if (end < 0) throw ProxyException(400, "Bad host")
            host = authority.substring(1, end)
            val rest = authority.substring(end + 1)
            port = if (rest.startsWith(":")) rest.drop(1).toIntOrNull() else defaultPort
        } else {
            val i = authority.lastIndexOf(':')
            if (i < 0) {
                host = authority; port = defaultPort
            } else {
                host = authority.substring(0, i); port = authority.substring(i + 1).toIntOrNull()
            }
        }
        if (host.isBlank() || port == null || port !in 1..65535) throw ProxyException(400, "Bad host or port")
        return host to port
    }

    fun parseAbsoluteHttp(target: String): Triple<String, Int, String> {
        if (!target.startsWith("http://", ignoreCase = true)) {
            throw ProxyException(
                400,
                "Relay is an HTTP proxy. Set it as the proxy in your Wi-Fi settings instead of opening this address."
            )
        }
        val rest = target.substring(7)
        val slash = rest.indexOf('/')
        val authority = if (slash < 0) rest else rest.substring(0, slash)
        val path = if (slash < 0) "/" else rest.substring(slash)
        val (host, port) = parseAuthority(authority.substringAfterLast('@'), 80)
        return Triple(host, port, path)
    }
}

/** Only devices on a private/link-local network (the sharing network) may use the proxy. */
fun isPrivateClient(addr: InetAddress): Boolean =
    !addr.isLoopbackAddress && (addr.isSiteLocalAddress || addr.isLinkLocalAddress)

/** Clients must not be able to reach this phone's own services or other private networks through the proxy. */
fun isPublicDestination(addr: InetAddress): Boolean {
    if (addr.isLoopbackAddress || addr.isSiteLocalAddress || addr.isLinkLocalAddress ||
        addr.isAnyLocalAddress || addr.isMulticastAddress
    ) return false
    val b = addr.address
    if (b.size == 16 && (b[0].toInt() and 0xFE) == 0xFC) return false // IPv6 unique local fc00::/7
    return true
}

class ClientRecord(val ip: String, val firstSeen: Long) {
    @Volatile var lastSeen: Long = firstSeen
    val down = AtomicLong()
    val up = AtomicLong()
    val active = AtomicInteger()
    @Volatile var heartbeatAt: Long = 0L
    @Volatile var byeAt: Long = 0L
    val sockets: MutableSet<Socket> = ConcurrentHashMap.newKeySet()
}

class ClientRegistry {
    private val records = ConcurrentHashMap<String, ClientRecord>()
    private val blocked: MutableSet<String> = ConcurrentHashMap.newKeySet()

    fun touch(ip: String): ClientRecord {
        val now = System.currentTimeMillis()
        return records.computeIfAbsent(ip) { ClientRecord(it, now) }.also { it.lastSeen = now }
    }

    fun isBlocked(ip: String) = ip in blocked

    fun setBlocked(ip: String, value: Boolean) {
        if (value) {
            blocked += ip
            records[ip]?.sockets?.forEach { runCatching { it.close() } }
        } else blocked -= ip
    }

    fun snapshot(): List<ClientInfo> =
        records.values.map {
            ClientInfo(
                it.ip, it.firstSeen, it.lastSeen, it.down.get(), it.up.get(), it.active.get(), it.ip in blocked,
                it.heartbeatAt, it.byeAt
            )
        }.sortedByDescending { it.lastSeenMillis }
}

class ProxyServer(
    private val port: Int,
    private val upstream: Upstream,
    private val bindAddress: InetAddress? = null,
    private val clientPolicy: (InetAddress) -> Boolean = ::isPrivateClient,
    private val destinationPolicy: (InetAddress) -> Boolean = ::isPublicDestination,
    private val maxConnections: Int = 512,
    val registry: ClientRegistry = ClientRegistry()
) {
    val totalDown = AtomicLong()
    val totalUp = AtomicLong()

    /** Last few connection problems, without destinations or credentials. */
    val errors = MutableStateFlow<List<String>>(emptyList())

    private val executor = Executors.newCachedThreadPool(SmallStackFactory("relay-proxy"))
    private val scope = CoroutineScope(SupervisorJob() + executor.asCoroutineDispatcher())
    private val openSockets: MutableSet<Socket> = ConcurrentHashMap.newKeySet()
    private val activeTunnels = AtomicInteger()
    @Volatile private var udp: UdpRelay? = null
    @Volatile private var server: ServerSocket? = null

    /** Binds and starts accepting. Returns the bound port (useful when [port] is 0). */
    fun start(): Int {
        val ss = ServerSocket()
        ss.reuseAddress = true
        ss.bind(if (bindAddress != null) InetSocketAddress(bindAddress, port) else InetSocketAddress(port), 64)
        server = ss
        try {
            udp = UdpRelay(
                ss.localPort, bindAddress, upstream, clientPolicy, destinationPolicy,
                { registry.isBlocked(it) },
                { ip, up, down ->
                    val record = registry.touch(ip)
                    if (up > 0) { record.up.addAndGet(up); totalUp.addAndGet(up) }
                    if (down > 0) { record.down.addAndGet(down); totalDown.addAndGet(down) }
                }
            ).also { it.start() }
        } catch (_: IOException) {
            udp = null // TCP proxy still works without UDP
        }
        scope.launch {
            while (isActive) {
                val client = try {
                    ss.accept()
                } catch (e: IOException) {
                    break
                }
                val addr = client.inetAddress
                if (!clientPolicy(addr) || registry.isBlocked(addr.hostAddress.orEmpty()) ||
                    openSockets.size >= maxConnections * 4
                ) {
                    closeQuietly(client)
                    continue
                }
                openSockets += client
                launch { handle(client) }
            }
        }
        return ss.localPort
    }

    fun stop() {
        udp?.stop()
        closeQuietly(server)
        openSockets.forEach { closeQuietly(it) }
        openSockets.clear()
        scope.cancel()
        executor.shutdownNow()
    }

    private fun handle(client: Socket) {
        val ip = client.inetAddress?.hostAddress ?: "unknown"
        val record = registry.touch(ip)
        record.active.incrementAndGet()
        record.sockets += client
        var remote: Socket? = null
        var counted = false
        try {
            client.soTimeout = HEAD_TIMEOUT_MS
            client.tcpNoDelay = true
            val input = BufferedInputStream(client.getInputStream(), 8192)
            val request = HttpRequestParser.parse(input)
            client.soTimeout = IDLE_TIMEOUT_MS
            if (request.method == "GET" && request.target.startsWith("/__relay/")) {
                handleControl(client, request.target, record)
                return
            }
            // Heartbeats above are exempt; real tunnels are capped so a flood cannot exhaust file descriptors.
            if (activeTunnels.incrementAndGet() > maxConnections) {
                activeTunnels.decrementAndGet()
                throw ProxyException(503, "Too many connections")
            }
            counted = true
            if (request.method == "CONNECT") {
                val (host, port) = HttpRequestParser.parseAuthority(request.target, null)
                remote = openRemote(host, port)
                record.sockets += remote
                client.getOutputStream().apply {
                    write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray())
                    flush()
                }
            } else {
                val (host, port, path) = HttpRequestParser.parseAbsoluteHttp(request.target)
                remote = openRemote(host, port)
                record.sockets += remote
                val head = buildString {
                    append(request.method).append(' ').append(path).append(' ').append(request.version).append("\r\n")
                    for ((k, v) in request.headers) {
                        when (k.lowercase()) {
                            "proxy-connection", "proxy-authorization", "connection", "keep-alive" -> Unit
                            else -> append(k).append(": ").append(v).append("\r\n")
                        }
                    }
                    append("Connection: close\r\n\r\n")
                }.toByteArray(Charsets.ISO_8859_1)
                remote.getOutputStream().apply { write(head); flush() }
                count(record, up = head.size.toLong())
            }
            pipe(client, input, remote, record)
        } catch (e: ProxyException) {
            report(e.message ?: "Request rejected")
            respond(client, e.status, e.message ?: "Error")
        } catch (e: IOException) {
            // client or network went away; nothing to report
        } finally {
            if (counted) activeTunnels.decrementAndGet()
            record.active.decrementAndGet()
            record.sockets -= client
            remote?.let { record.sockets -= it; closeQuietly(it) }
            openSockets -= client
            closeQuietly(client)
        }
    }

    /** Tiny control endpoint used by other Relay phones: presence heartbeat and goodbye. */
    private fun handleControl(client: Socket, target: String, record: ClientRecord) {
        when (target) {
            "/__relay/ping" -> record.heartbeatAt = System.currentTimeMillis()
            "/__relay/bye" -> record.byeAt = System.currentTimeMillis()
            else -> throw ProxyException(400, "Unknown control request")
        }
        val body = "relay-ok".toByteArray()
        client.getOutputStream().apply {
            write(
                ("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n").toByteArray()
            )
            write(body)
            flush()
        }
    }

    private fun openRemote(host: String, port: Int): Socket {
        val resolved = try {
            upstream.resolve(host)
        } catch (e: IOException) {
            throw ProxyException(502, "Could not resolve the destination (is the upstream connection up?)")
        }
        val allowed = resolved.filter(destinationPolicy)
        if (allowed.isEmpty()) throw ProxyException(403, "Destination not allowed")
        for (addr in allowed) {
            try {
                return upstream.connect(addr, port, CONNECT_TIMEOUT_MS)
            } catch (_: IOException) {
                // try next address
            }
        }
        throw ProxyException(502, "Could not reach the destination")
    }

    private fun pipe(client: Socket, clientIn: InputStream, remote: Socket, record: ClientRecord) {
        remote.soTimeout = IDLE_TIMEOUT_MS
        val uploader = scope.launch {
            try {
                copy(clientIn, remote.getOutputStream()) { count(record, up = it.toLong()) }
            } catch (_: IOException) {
            } finally {
                try { remote.shutdownOutput() } catch (_: IOException) {}
            }
        }
        try {
            copy(remote.getInputStream(), client.getOutputStream()) { count(record, down = it.toLong()) }
        } catch (_: IOException) {
        }
        closeQuietly(client)
        closeQuietly(remote)
        uploader.cancel()
    }

    private fun copy(src: InputStream, dst: OutputStream, onBytes: (Int) -> Unit) {
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = try { src.read(buf) } catch (_: SocketTimeoutException) { -1 }
            if (n < 0) break
            dst.write(buf, 0, n)
            dst.flush()
            onBytes(n)
        }
    }

    private fun count(record: ClientRecord, down: Long = 0, up: Long = 0) {
        if (down > 0) { record.down.addAndGet(down); totalDown.addAndGet(down) }
        if (up > 0) { record.up.addAndGet(up); totalUp.addAndGet(up) }
    }

    private fun report(message: String) {
        errors.update { (it + message).takeLast(5) }
    }

    private fun respond(client: Socket, status: Int, message: String) {
        val reason = when (status) {
            400 -> "Bad Request"; 403 -> "Forbidden"; 431 -> "Request Header Fields Too Large"; 503 -> "Service Unavailable"
            else -> "Bad Gateway"
        }
        val body = message.toByteArray(Charsets.UTF_8)
        try {
            client.getOutputStream().apply {
                write(
                    ("HTTP/1.1 $status $reason\r\nContent-Type: text/plain; charset=utf-8\r\n" +
                        "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n").toByteArray()
                )
                write(body)
                flush()
            }
        } catch (_: IOException) {
        }
    }

    private fun closeQuietly(c: java.io.Closeable?) {
        try { c?.close() } catch (_: IOException) {}
    }

    companion object {
        const val HEAD_TIMEOUT_MS = 15_000
        const val CONNECT_TIMEOUT_MS = 10_000
        const val IDLE_TIMEOUT_MS = 5 * 60_000
    }
}

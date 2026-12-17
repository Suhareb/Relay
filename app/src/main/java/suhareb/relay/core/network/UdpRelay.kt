package suhareb.relay.core.network

import suhareb.relay.core.util.SmallStackFactory
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * UDP relay for other Relay phones (voice chat, games, QUIC). An HTTP proxy cannot carry UDP, so Relay phones
 * wrap each datagram and send it to this relay (same port number as the proxy, UDP). The relay forwards it from a
 * socket bound to the upstream network and wraps any replies.
 *
 * Wire format (10-byte header, then payload):
 *   [0]=0x52  [1]=1 (to internet) or 2 (from internet)  [2..3]=app source port  [4..7]=remote IPv4  [8..9]=remote port
 */
class UdpRelay(
    private val port: Int,
    private val bindAddress: InetAddress?,
    private val upstream: Upstream,
    private val clientPolicy: (InetAddress) -> Boolean,
    private val destinationPolicy: (InetAddress) -> Boolean,
    private val isBlocked: (String) -> Boolean,
    private val onTraffic: (clientIp: String, up: Long, down: Long) -> Unit
) {
    private class Session(val socket: DatagramSocket, val srcPort: Int) {
        @Volatile var client: InetAddress? = null
        @Volatile var clientPort: Int = 0
        @Volatile var lastActive: Long = System.currentTimeMillis()
    }

    private val executor = Executors.newCachedThreadPool(SmallStackFactory("relay-udp"))
    private val sessions = ConcurrentHashMap<String, Session>()
    @Volatile private var server: DatagramSocket? = null
    @Volatile private var running = true

    fun start() {
        val s = DatagramSocket(null)
        s.reuseAddress = true
        s.bind(if (bindAddress != null) InetSocketAddress(bindAddress, port) else InetSocketAddress(port))
        server = s
        executor.execute { serve(s) }
        executor.execute { sweeper() }
    }

    fun stop() {
        running = false
        server?.close()
        sessions.values.forEach { it.socket.close() }
        sessions.clear()
        executor.shutdownNow()
    }

    private fun serve(s: DatagramSocket) {
        val buf = ByteArray(2048)
        val pkt = DatagramPacket(buf, buf.size)
        while (running) {
            try {
                pkt.setData(buf, 0, buf.size)
                s.receive(pkt)
            } catch (e: IOException) {
                break
            }
            val n = pkt.length
            if (n <= HEADER || buf[0] != MAGIC || buf[1] != TO_INTERNET) continue
            val client = pkt.address ?: continue
            val ip = client.hostAddress ?: continue
            if (!clientPolicy(client) || isBlocked(ip)) continue
            val srcPort = ((buf[2].toInt() and 0xff) shl 8) or (buf[3].toInt() and 0xff)
            val dport = ((buf[8].toInt() and 0xff) shl 8) or (buf[9].toInt() and 0xff)
            val dst = try { InetAddress.getByAddress(buf.copyOfRange(4, 8)) } catch (_: Exception) { continue }
            if (dport == 0 || !destinationPolicy(dst)) continue

            val key = "$ip:$srcPort"
            var session = sessions[key]
            if (session == null) {
                if (sessions.size >= MAX_SESSIONS) continue
                val sock = try { upstream.newDatagramSocket() } catch (_: IOException) { continue }
                val created = Session(sock, srcPort)
                val existing = sessions.putIfAbsent(key, created)
                if (existing != null) { sock.close(); session = existing }
                else {
                    session = created
                    executor.execute { replyLoop(key, created, s, ip) }
                }
            }
            session.client = client
            session.clientPort = pkt.port
            session.lastActive = System.currentTimeMillis()
            try {
                session.socket.send(DatagramPacket(buf, HEADER, n - HEADER, dst, dport))
                onTraffic(ip, (n - HEADER).toLong(), 0)
            } catch (_: IOException) {
            }
        }
    }

    private fun replyLoop(key: String, session: Session, server: DatagramSocket, clientIp: String) {
        val buf = ByteArray(2048)
        val pkt = DatagramPacket(buf, HEADER, buf.size - HEADER)
        while (running) {
            try {
                pkt.setData(buf, HEADER, buf.size - HEADER)
                session.socket.receive(pkt)
            } catch (e: IOException) {
                break
            }
            val remote = pkt.address?.address ?: continue
            val client = session.client ?: continue
            if (remote.size != 4) continue
            buf[0] = MAGIC
            buf[1] = TO_CLIENT
            buf[2] = (session.srcPort shr 8).toByte(); buf[3] = session.srcPort.toByte()
            System.arraycopy(remote, 0, buf, 4, 4)
            buf[8] = (pkt.port shr 8).toByte(); buf[9] = pkt.port.toByte()
            try {
                server.send(DatagramPacket(buf, HEADER + pkt.length, client, session.clientPort))
                session.lastActive = System.currentTimeMillis()
                onTraffic(clientIp, 0, pkt.length.toLong())
            } catch (_: IOException) {
            }
        }
        sessions.remove(key, session)
        session.socket.close()
    }

    private fun sweeper() {
        try {
            while (running) {
                Thread.sleep(15_000)
                val now = System.currentTimeMillis()
                sessions.values.filter { now - it.lastActive > IDLE_MS }.forEach { it.socket.close() }
            }
        } catch (_: InterruptedException) {
        }
    }

    companion object {
        const val HEADER = 10
        const val MAGIC: Byte = 0x52
        const val TO_INTERNET: Byte = 1
        const val TO_CLIENT: Byte = 2
        const val MAX_SESSIONS = 256
        const val IDLE_MS = 60_000L
    }
}

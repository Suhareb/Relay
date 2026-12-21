package suhareb.relay.vpn

import suhareb.relay.core.adblock.Dns
import suhareb.relay.core.adblock.DomainFilter
import suhareb.relay.core.util.SmallStackFactory
import suhareb.relay.domain.AdBlockMode
import java.io.DataInputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

private const val M = 0xFFFFFFFFL
private const val FIN = 0x01
private const val SYN = 0x02
private const val RST = 0x04
private const val PSH = 0x08
private const val ACK = 0x10
private const val MAX_MSS = 1360
private const val RCV_LIMIT = 256 * 1024
private const val GLOBAL_INFLIGHT_MAX = 384 * 1024L
private const val UDP_HEADER = 10
private val CLIENT_IP = byteArrayOf(10, 8, 0, 2)
private val EMPTY = ByteArray(0)
private val EOF = ByteArray(0)

private fun u16(b: ByteArray, o: Int) = ((b[o].toInt() and 0xff) shl 8) or (b[o + 1].toInt() and 0xff)
private fun u32(b: ByteArray, o: Int): Long =
    ((b[o].toLong() and 0xff) shl 24) or ((b[o + 1].toLong() and 0xff) shl 16) or
        ((b[o + 2].toLong() and 0xff) shl 8) or (b[o + 3].toLong() and 0xff)

private fun put16(b: ByteArray, o: Int, v: Int) { b[o] = (v shr 8).toByte(); b[o + 1] = v.toByte() }
private fun put32(b: ByteArray, o: Int, v: Long) {
    b[o] = (v shr 24).toByte(); b[o + 1] = (v shr 16).toByte(); b[o + 2] = (v shr 8).toByte(); b[o + 3] = v.toByte()
}

private fun ipString(b: ByteArray) =
    "${b[0].toInt() and 0xff}.${b[1].toInt() and 0xff}.${b[2].toInt() and 0xff}.${b[3].toInt() and 0xff}"

private fun after(a: Long, b: Long) = ((a - b) and M) in 1L..0x7FFFFFFFL

private fun checksum(b: ByteArray, off: Int, len: Int, initial: Long): Int {
    var sum = initial
    var i = off
    var l = len
    while (l > 1) {
        sum += ((b[i].toInt() and 0xff) shl 8) or (b[i + 1].toInt() and 0xff)
        i += 2; l -= 2
    }
    if (l > 0) sum += (b[i].toInt() and 0xff) shl 8
    while ((sum shr 16) != 0L) sum = (sum and 0xffff) + (sum shr 16)
    return (sum.inv() and 0xffff).toInt()
}

private val ipId = AtomicInteger()

private fun writeIp(p: ByteArray, proto: Int, src: ByteArray, dst: ByteArray, total: Int) {
    p[0] = 0x45; p[1] = 0
    put16(p, 2, total)
    put16(p, 4, ipId.incrementAndGet() and 0xffff)
    put16(p, 6, 0x4000)
    p[8] = 64
    p[9] = proto.toByte()
    p[10] = 0; p[11] = 0
    System.arraycopy(src, 0, p, 12, 4)
    System.arraycopy(dst, 0, p, 16, 4)
    put16(p, 10, checksum(p, 0, 20, 0))
}

/** Writes a TCP/IPv4 packet into [p] (a reusable buffer) and returns its length. */
private fun writeTcp(
    p: ByteArray, src: ByteArray, dst: ByteArray, sport: Int, dport: Int, seq: Long, ack: Long, flags: Int, window: Int,
    payload: ByteArray?, poff: Int, plen: Int, mssOpt: Int?
): Int {
    val optLen = if (mssOpt != null) 4 else 0
    val tcpLen = 20 + optLen + plen
    val total = 20 + tcpLen
    writeIp(p, 6, src, dst, total)
    val t = 20
    java.util.Arrays.fill(p, t, t + 20 + optLen, 0.toByte())
    put16(p, t, sport); put16(p, t + 2, dport)
    put32(p, t + 4, seq and M); put32(p, t + 8, ack and M)
    p[t + 12] = (((20 + optLen) / 4) shl 4).toByte()
    p[t + 13] = flags.toByte()
    put16(p, t + 14, window)
    if (mssOpt != null) { p[t + 20] = 2; p[t + 21] = 4; put16(p, t + 22, mssOpt) }
    if (plen > 0 && payload != null) System.arraycopy(payload, poff, p, t + 20 + optLen, plen)
    val init = 6L + tcpLen + u16(src, 0) + u16(src, 2) + u16(dst, 0) + u16(dst, 2)
    put16(p, t + 16, checksum(p, t, tcpLen, init))
    return total
}

private fun buildUdp(src: ByteArray, dst: ByteArray, sport: Int, dport: Int, payload: ByteArray): ByteArray {
    val ulen = 8 + payload.size
    val p = ByteArray(20 + ulen)
    writeIp(p, 17, src, dst, p.size)
    put16(p, 20, sport); put16(p, 22, dport); put16(p, 24, ulen); put16(p, 26, 0) // 0 = no checksum (legal for IPv4)
    System.arraycopy(payload, 0, p, 28, payload.size)
    return p
}

private fun readHeadStatus(input: InputStream): String {
    val sb = StringBuilder()
    var state = 0
    while (true) {
        val b = input.read()
        if (b < 0) throw IOException("Proxy closed the connection")
        if (sb.length > 8192) throw IOException("Proxy reply too large")
        sb.append(b.toChar())
        state = when {
            b == 13 && (state == 0 || state == 2) -> state + 1
            b == 10 && (state == 1 || state == 3) -> state + 1
            b == 13 -> 1
            else -> 0
        }
        if (state == 4) break
    }
    return sb.toString().substringBefore("\r\n")
}

/** Opens an HTTP CONNECT tunnel to [host]:[port] through the Relay proxy at [proxyHost]:[proxyPort]. */
fun openProxyTunnel(newSocket: () -> Socket, proxyHost: String, proxyPort: Int, host: String, port: Int): Socket {
    val s = newSocket()
    try {
        s.connect(InetSocketAddress(proxyHost, proxyPort), 8000)
        s.tcpNoDelay = true
        s.soTimeout = 15000
        val target = "$host:$port"
        s.getOutputStream().apply {
            write("CONNECT $target HTTP/1.1\r\nHost: $target\r\n\r\n".toByteArray())
            flush()
        }
        val status = readHeadStatus(s.getInputStream())
        if (!status.contains(" 200")) throw IOException("Proxy refused: $status")
        s.soTimeout = 0
        return s
    } catch (e: IOException) {
        try { s.close() } catch (_: IOException) {}
        throw e
    }
}

/**
 * Minimal user-space TCP/IP stack for a VPN TUN device.
 *
 * - Every TCP connection from any app becomes an HTTP CONNECT tunnel through the Relay proxy.
 * - DNS (UDP port 53) is forwarded as DNS-over-TCP through the same proxy.
 * - Other UDP (voice chat, games, QUIC) is wrapped and sent to the host phone's UDP relay (same port as the proxy).
 * - ICMP and IPv6 are not carried.
 * - Reliability toward the app: unacknowledged data is retransmitted (timeout and triple duplicate ACK) and the total
 *   amount of data in flight across all connections is capped so the TUN queue never overflows.
 *
 * Resource use: one (small-stack) reader thread per open connection; writes to the proxy are drained by a
 * small shared pool; outgoing packets are built in one reusable buffer; flows are looked up by a numeric key.
 */
class TunEngine(
    private val tunIn: InputStream,
    private val tunOut: OutputStream,
    private val proxyHost: String,
    private val proxyPort: Int,
    private val newSocket: () -> Socket,
    private val udpSocket: DatagramSocket? = null,
    private val domainFilter: DomainFilter? = null
) {
    /** DNS lookups answered as "blocked" by this phone. */
    val blockedCount = AtomicLong()

    /** Set by the service: off, use the sharing phone\u2019s filtered DNS when it has it, or always block locally. */
    @Volatile var adMode: AdBlockMode = AdBlockMode.OFF

    /** True while the sharing phone advertises that its ad blocker is on. */
    @Volatile var hostAdBlock: Boolean = false

    val totalUp = AtomicLong()
    val totalDown = AtomicLong()
    val activeFlows: Int get() = flows.size

    @Volatile private var running = true
    private val flows = ConcurrentHashMap<Long, TcpFlow>()
    private val pool = Executors.newCachedThreadPool(SmallStackFactory("relay-tun"))
    private val writePool = ThreadPoolExecutor(
        16, 16, 30, TimeUnit.SECONDS, LinkedBlockingQueue(), SmallStackFactory("relay-tun-w")
    ).apply { allowCoreThreadTimeOut(true) }
    private val tunLock = Any()
    private val outBuf = ByteArray(2048)
    private val dnsCache = ConcurrentHashMap<String, Pair<ByteArray, Long>>()
    private val inflightTotal = AtomicLong()
    private val proxyAddr: InetAddress by lazy { InetAddress.getByName(proxyHost) }
    private val rnd = SecureRandom()

    private fun openTunnel(host: String, port: Int) = openProxyTunnel(newSocket, proxyHost, proxyPort, host, port)

    /** Blocks, reading packets from the TUN device, until [stop] is called or the device closes. */
    fun run() {
        pool.execute { sweeper() }
        pool.execute { retransmitLoop() }
        udpSocket?.let { sock -> pool.execute { udpReceiver(sock) } }
        val buf = ByteArray(32767)
        try {
            while (running) {
                val n = tunIn.read(buf)
                if (n < 0) break
                if (n > 0) handlePacket(buf, n)
            }
        } catch (_: IOException) {
        } finally {
            stop()
        }
    }

    fun stop() {
        running = false
        flows.values.forEach { it.close() }
        flows.clear()
        pool.shutdownNow()
        writePool.shutdownNow()
        udpSocket?.close()
        try { tunIn.close() } catch (_: IOException) {}
    }

    private fun sweeper() {
        try {
            while (running) {
                Thread.sleep(30_000)
                val now = System.currentTimeMillis()
                flows.values.filter { now - it.lastActive > 600_000 }.forEach { it.close() }
            }
        } catch (_: InterruptedException) {
        }
    }

    private fun retransmitLoop() {
        try {
            while (running) {
                Thread.sleep(250)
                val now = System.currentTimeMillis()
                for (f in flows.values) f.checkRetransmit(now)
            }
        } catch (_: InterruptedException) {
        }
    }

    private fun udpReceiver(sock: DatagramSocket) {
        val buf = ByteArray(2048)
        val pkt = DatagramPacket(buf, buf.size)
        while (running) {
            try {
                pkt.setData(buf, 0, buf.size)
                sock.receive(pkt)
            } catch (_: IOException) {
                break
            }
            if (pkt.length <= UDP_HEADER || buf[0] != 0x52.toByte() || buf[1] != 2.toByte()) continue
            val appPort = u16(buf, 2)
            val remoteIp = buf.copyOfRange(4, 8)
            val remotePort = u16(buf, 8)
            val payload = buf.copyOfRange(UDP_HEADER, pkt.length)
            totalDown.addAndGet(payload.size.toLong())
            tunWrite(buildUdp(remoteIp, CLIENT_IP, remotePort, appPort, payload))
        }
    }

    private fun sendReset(buf: ByteArray, sport: Int, dport: Int, seq: Long) {
        val client = buf.copyOfRange(12, 16)
        val server = buf.copyOfRange(16, 20)
        synchronized(tunLock) {
            val n = writeTcp(outBuf, server, client, dport, sport, 0, (seq + 1) and M, RST or ACK, 0, null, 0, 0, null)
            try { tunOut.write(outBuf, 0, n) } catch (_: IOException) {}
        }
    }

    private fun tunWrite(p: ByteArray) {
        synchronized(tunLock) {
            try { tunOut.write(p) } catch (_: IOException) {}
        }
    }

    private fun handlePacket(buf: ByteArray, n: Int) {
        if (n < 20 || (buf[0].toInt() ushr 4) != 4) return
        val ihl = (buf[0].toInt() and 0x0f) * 4
        val total = u16(buf, 2)
        if (ihl < 20 || total > n || total < ihl) return
        if ((u16(buf, 6) and 0x3fff) != 0) return // fragments are not supported
        when (buf[9].toInt() and 0xff) {
            6 -> handleTcp(buf, ihl, total)
            17 -> handleUdp(buf, ihl, total)
        }
    }

    private fun handleTcp(buf: ByteArray, th: Int, len: Int) {
        if (len < th + 20) return
        val sport = u16(buf, th)
        val dport = u16(buf, th + 2)
        val seq = u32(buf, th + 4)
        val ack = u32(buf, th + 8)
        val off = ((buf[th + 12].toInt() ushr 4) and 0xf) * 4
        val flags = buf[th + 13].toInt() and 0x3f
        val win = u16(buf, th + 14)
        val payloadStart = th + off
        val payloadLen = len - payloadStart
        if (off < 20 || payloadLen < 0) return
        val key = u32(buf, 16) or (dport.toLong() shl 32) or (sport.toLong() shl 48)
        var flow = flows[key]

        if ((flags and RST) != 0) { flow?.close(); return }

        if ((flags and SYN) != 0 && (flags and ACK) == 0) {
            // DNS-over-TLS would bypass DNS filtering; refusing it makes Android fall back to normal DNS.
            if (dport == 853 && adMode != AdBlockMode.OFF) {
                sendReset(buf, sport, dport, seq)
                return
            }
            if (flow == null || (flow.clientIsn != seq && flow.established)) {
                flow?.close()
                var mss = MAX_MSS
                var i = th + 20
                while (i + 1 < payloadStart) {
                    val kind = buf[i].toInt() and 0xff
                    if (kind == 0) break
                    if (kind == 1) { i++; continue }
                    val l = buf[i + 1].toInt() and 0xff
                    if (l < 2) break
                    if (kind == 2 && l == 4 && i + 3 < payloadStart) mss = minOf(mss, u16(buf, i + 2))
                    i += l
                }
                flow = TcpFlow(
                    key, buf.copyOfRange(12, 16), sport, buf.copyOfRange(16, 20), dport, seq, mss.coerceAtLeast(536)
                )
                flows[key] = flow
                flow.start()
            }
            return
        }
        if (flow == null) return
        val data = if (payloadLen > 0) buf.copyOfRange(payloadStart, payloadStart + payloadLen) else EMPTY
        flow.onPacket(seq, ack, flags, win, data)
    }

    private fun handleUdp(buf: ByteArray, uh: Int, len: Int) {
        if (len < uh + 8) return
        val sport = u16(buf, uh)
        val dport = u16(buf, uh + 2)
        val payloadLen = minOf(u16(buf, uh + 4), len - uh) - 8
        if (payloadLen <= 0) return
        if (dport == 53) {
            if (payloadLen < 12) return
            val query = buf.copyOfRange(uh + 8, uh + 8 + payloadLen)
            val src = buf.copyOfRange(12, 16)
            val dst = buf.copyOfRange(16, 20)
            try {
                pool.execute { resolveDns(query, src, sport, dst) }
            } catch (_: Exception) {
            }
            return
        }
        val sock = udpSocket ?: return
        if (payloadLen > 1400 || (buf[16].toInt() and 0xff) >= 224) return // too big for one Wi-Fi frame / multicast
        val w = ByteArray(UDP_HEADER + payloadLen)
        w[0] = 0x52; w[1] = 1
        put16(w, 2, sport)
        System.arraycopy(buf, 16, w, 4, 4)
        put16(w, 8, dport)
        System.arraycopy(buf, uh + 8, w, UDP_HEADER, payloadLen)
        try {
            sock.send(DatagramPacket(w, w.size, proxyAddr, proxyPort))
            totalUp.addAndGet(payloadLen.toLong())
        } catch (_: IOException) {
        }
    }

    private fun tcpDns(dst: ByteArray, query: ByteArray): ByteArray =
        openTunnel(ipString(dst), 53).use { s ->
            s.soTimeout = 8000
            val out = s.getOutputStream()
            out.write(byteArrayOf((query.size shr 8).toByte(), query.size.toByte()))
            out.write(query)
            out.flush()
            val input = DataInputStream(s.getInputStream())
            val rl = input.readUnsignedShort()
            if (rl < 12) throw IOException("Short DNS reply")
            ByteArray(rl).also { input.readFully(it) }
        }

    private fun hostDns(query: ByteArray): ByteArray? =
        try {
            relayDns(newSocket, proxyHost, proxyPort, query)
        } catch (_: IOException) {
            null
        }

    private fun resolveDns(query: ByteArray, src: ByteArray, sport: Int, dst: ByteArray) {
        try {
            val parsed = Dns.parseQuestion(query)
            val mode = adMode
            val viaHost = mode == AdBlockMode.AUTO && hostAdBlock
            val local = if (mode == AdBlockMode.LOCAL || (mode == AdBlockMode.AUTO && !hostAdBlock)) domainFilter else null
            if (local != null && parsed != null && local.isBlocked(parsed.name)) {
                blockedCount.incrementAndGet()
                tunWrite(buildUdp(dst, src, 53, sport, Dns.blockedResponse(query, parsed)))
                return
            }
            val key = String(query, 2, query.size - 2, Charsets.ISO_8859_1)
            val now = System.currentTimeMillis()
            val cached = dnsCache[key]
            val response: ByteArray = if (cached != null && cached.second > now) {
                cached.first.copyOf()
            } else {
                val r = (if (viaHost) hostDns(query) else null) ?: tcpDns(dst, query)
                if ((r[3].toInt() and 0x0f) == 0) {
                    if (dnsCache.size > 512) dnsCache.clear()
                    dnsCache[key] = r.copyOf() to (now + 60_000)
                }
                r
            }
            response[0] = query[0]
            response[1] = query[1]
            tunWrite(buildUdp(dst, src, 53, sport, response))
        } catch (_: Exception) {
            // no reply: the app will retry or fall back
        }
    }

    private class Seg(val seq: Long, val data: ByteArray, val fin: Boolean) {
        @Volatile var sentAt: Long = System.currentTimeMillis()
    }

    private inner class TcpFlow(
        val key: Long,
        val cIp: ByteArray,
        val cPort: Int,
        val sIp: ByteArray,
        val sPort: Int,
        val clientIsn: Long,
        val mss: Int
    ) {
        private val lock = java.lang.Object()
        @Volatile var established = false
        @Volatile var closed = false
        @Volatile var lastActive = System.currentTimeMillis()
        private val isn = rnd.nextInt().toLong() and M
        private var rcvNxt = (clientIsn + 1) and M
        private var sndNxt = isn
        private var sndUna = (isn + 1) and M
        private var cliWnd = 65535
        private var finSent = false
        private var finRecv = false
        @Volatile private var lowWindow = false
        @Volatile private var remote: Socket? = null
        private val queue = LinkedBlockingQueue<ByteArray>()
        private val queued = AtomicInteger()
        private val draining = AtomicBoolean(false)
        private val unacked = java.util.ArrayDeque<Seg>()
        private var inflight = 0
        private var rtoTries = 0
        private var dupAcks = 0

        fun start() {
            try {
                pool.execute { connectAndRun() }
            } catch (_: Exception) {
                close()
            }
        }

        private fun window() = (65535 - queued.get()).coerceIn(0, 65535)

        private fun sendTcp(flags: Int, seq: Long, ack: Long, payload: ByteArray?, off: Int, len: Int, mssOpt: Int?) {
            val w = window()
            lowWindow = w < 8192
            synchronized(tunLock) {
                val n = writeTcp(outBuf, sIp, cIp, sPort, cPort, seq, ack, flags, w, payload, off, len, mssOpt)
                try { tunOut.write(outBuf, 0, n) } catch (_: IOException) {}
            }
        }

        private fun sendAck() = sendTcp(ACK, sndNxt, rcvNxt, null, 0, 0, null)

        private fun connectAndRun() {
            try {
                val s = openTunnel(ipString(sIp), sPort)
                synchronized(lock) {
                    if (closed) { s.close(); return }
                    remote = s
                }
                synchronized(lock) {
                    sendTcp(SYN or ACK, isn, rcvNxt, null, 0, 0, MAX_MSS)
                    sndNxt = (isn + 1) and M
                    established = true
                }
                readerLoop(s)
            } catch (_: IOException) {
                synchronized(lock) {
                    if (!closed) sendTcp(RST or ACK, 0, rcvNxt, null, 0, 0, null)
                }
                close()
            }
        }

        private fun waitWindow(): Int {
            synchronized(lock) {
                while (!closed) {
                    val inflight = ((sndNxt - sndUna) and M).toInt()
                    val avail = cliWnd - inflight
                    if (avail > 0) {
                        if (inflightTotal.get() < GLOBAL_INFLIGHT_MAX) return avail
                        lock.wait(20) // many connections downloading at once: let ACKs drain first
                        continue
                    }
                    lock.wait(1000)
                }
            }
            return -1
        }

        private fun readerLoop(s: Socket) {
            val ins = s.getInputStream()
            val buf = ByteArray(mss)
            try {
                while (true) {
                    val allowed = waitWindow()
                    if (allowed <= 0) return
                    val n = ins.read(buf, 0, minOf(allowed, mss))
                    if (n < 0) { sendFin(); return }
                    totalDown.addAndGet(n.toLong())
                    lastActive = System.currentTimeMillis()
                    synchronized(lock) {
                        if (closed) return
                        val chunk = buf.copyOf(n)
                        sendTcp(PSH or ACK, sndNxt, rcvNxt, chunk, 0, n, null)
                        unacked.addLast(Seg(sndNxt, chunk, false))
                        inflight += n
                        inflightTotal.addAndGet(n.toLong())
                        sndNxt = (sndNxt + n) and M
                    }
                }
            } catch (_: IOException) {
                synchronized(lock) {
                    if (!closed) sendTcp(RST or ACK, sndNxt, rcvNxt, null, 0, 0, null)
                }
                close()
            } catch (_: InterruptedException) {
            }
        }

        /** Writes queued client data to the proxy. Runs on the shared pool and ends when the queue is empty. */
        private fun scheduleDrain() {
            if (draining.compareAndSet(false, true)) {
                try {
                    writePool.execute { drain() }
                } catch (_: Exception) {
                    draining.set(false)
                    close()
                }
            }
        }

        private fun drain() {
            try {
                while (true) {
                    val d = queue.poll()
                    if (d == null) {
                        draining.set(false)
                        if (queue.isEmpty() || !draining.compareAndSet(false, true)) return
                        continue
                    }
                    val s = remote ?: return
                    if (d === EOF) {
                        try { s.shutdownOutput() } catch (_: IOException) {}
                        return
                    }
                    s.getOutputStream().write(d)
                    totalUp.addAndGet(d.size.toLong())
                    val q = queued.addAndGet(-d.size)
                    if (lowWindow && q < 16384) {
                        synchronized(lock) { if (!closed) sendAck() }
                    }
                }
            } catch (_: IOException) {
                close()
            }
        }

        private fun sendFin() {
            synchronized(lock) {
                if (closed || finSent) return
                sendTcp(FIN or ACK, sndNxt, rcvNxt, null, 0, 0, null)
                unacked.addLast(Seg(sndNxt, EMPTY, true))
                sndNxt = (sndNxt + 1) and M
                finSent = true
            }
        }

        fun onPacket(seq: Long, ack: Long, flags: Int, win: Int, data: ByteArray) {
            lastActive = System.currentTimeMillis()
            var remove = false
            synchronized(lock) {
                if (!established || closed) return
                cliWnd = win
                if ((flags and ACK) != 0) {
                    if (after(ack, sndUna) && !after(ack, sndNxt)) {
                        sndUna = ack
                        releaseAcked(ack)
                        dupAcks = 0
                    } else if (ack == sndUna && data.isEmpty() && (flags and FIN) == 0 && unacked.isNotEmpty()) {
                        if (++dupAcks == 3) resendHead(System.currentTimeMillis()) // fast retransmit
                    }
                }
                lock.notifyAll()
                var ackNeeded = false
                var d = data
                var s = seq
                var enqueued = false
                if (d.isNotEmpty()) {
                    val behind = (rcvNxt - s) and M
                    if (behind in 1L..0x7FFFFFFFL) {
                        if (behind >= d.size) {
                            d = EMPTY
                        } else {
                            d = d.copyOfRange(behind.toInt(), d.size)
                            s = rcvNxt
                        }
                    }
                    ackNeeded = true
                    if (d.isNotEmpty() && s == rcvNxt && queued.get() < RCV_LIMIT) {
                        queued.addAndGet(d.size)
                        queue.add(d)
                        rcvNxt = (rcvNxt + d.size) and M
                        enqueued = true
                    }
                }
                if ((flags and FIN) != 0 && !finRecv && ((seq + data.size) and M) == rcvNxt) {
                    finRecv = true
                    rcvNxt = (rcvNxt + 1) and M
                    queue.add(EOF)
                    enqueued = true
                    ackNeeded = true
                }
                if (enqueued) scheduleDrain()
                if (ackNeeded) sendAck()
                if (finRecv && finSent && sndUna == sndNxt) remove = true
            }
            if (remove) close()
        }

        private fun releaseAcked(ack: Long) {
            while (true) {
                val seg = unacked.peekFirst() ?: break
                val end = (seg.seq + (if (seg.fin) 1 else seg.data.size)) and M
                if (after(end, ack)) break
                unacked.pollFirst()
                if (!seg.fin) {
                    inflight -= seg.data.size
                    inflightTotal.addAndGet(-seg.data.size.toLong())
                }
            }
            rtoTries = 0
        }

        /** Caller holds [lock]. */
        private fun resendHead(now: Long) {
            val seg = unacked.peekFirst() ?: return
            sendTcp((if (seg.fin) FIN else PSH) or ACK, seg.seq, rcvNxt, seg.data, 0, seg.data.size, null)
            seg.sentAt = now
        }

        /** Resends the oldest unacknowledged segment when its timer expires; gives up after ~10 tries. */
        fun checkRetransmit(now: Long) {
            var giveUp = false
            synchronized(lock) {
                if (closed || !established) return
                val head = unacked.peekFirst() ?: return
                val rto = minOf(1000L shl minOf(rtoTries, 3), 8000L)
                if (now - head.sentAt < rto) return
                if (rtoTries >= 10) {
                    sendTcp(RST or ACK, sndNxt, rcvNxt, null, 0, 0, null)
                    giveUp = true
                } else {
                    resendHead(now)
                    rtoTries++
                }
            }
            if (giveUp) close()
        }

        fun close() {
            synchronized(lock) {
                if (closed) return
                closed = true
                inflightTotal.addAndGet(-inflight.toLong())
                inflight = 0
                unacked.clear()
                lock.notifyAll()
            }
            flows.remove(key, this)
            try { remote?.close() } catch (_: IOException) {}
        }
    }
}

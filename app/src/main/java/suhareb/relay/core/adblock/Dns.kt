package suhareb.relay.core.adblock

/** The few bits of DNS wire format ad blocking needs. */
object Dns {
    class Question(val name: String, val type: Int, val end: Int)

    private fun u16(b: ByteArray, o: Int) = ((b[o].toInt() and 0xff) shl 8) or (b[o + 1].toInt() and 0xff)

    /** Parses a standard single-question DNS query; returns null for anything else. */
    fun parseQuestion(q: ByteArray): Question? {
        if (q.size < 17) return null
        if ((q[2].toInt() and 0x80) != 0) return null // a response, not a query
        if (u16(q, 4) != 1) return null
        var i = 12
        val sb = StringBuilder()
        while (true) {
            if (i >= q.size) return null
            val len = q[i].toInt() and 0xff
            if (len == 0) { i++; break }
            if (len > 63 || i + 1 + len > q.size) return null
            if (sb.isNotEmpty()) sb.append('.')
            for (k in 0 until len) sb.append((q[i + 1 + k].toInt() and 0xff).toChar().lowercaseChar())
            i += 1 + len
        }
        if (i + 4 > q.size) return null
        return Question(sb.toString(), u16(q, i), i + 4)
    }

    /** "Blocked" answer: 0.0.0.0 for A, :: for AAAA, an empty answer for every other type. */
    fun blockedResponse(query: ByteArray, q: Question): ByteArray {
        val answer = q.type == 1 || q.type == 28
        val rdLen = if (q.type == 28) 16 else 4
        val out = ByteArray(q.end + if (answer) 12 + rdLen else 0)
        System.arraycopy(query, 0, out, 0, q.end)
        out[2] = (0x80 or (query[2].toInt() and 0x01)).toByte() // QR=1, keep RD
        out[3] = 0x80.toByte()                                  // RA=1, rcode 0
        out[6] = 0; out[7] = (if (answer) 1 else 0).toByte()
        out[8] = 0; out[9] = 0; out[10] = 0; out[11] = 0
        if (answer) {
            var o = q.end
            out[o++] = 0xC0.toByte(); out[o++] = 0x0C            // pointer to the question name
            out[o++] = 0; out[o++] = q.type.toByte()
            out[o++] = 0; out[o++] = 1                            // class IN
            out[o++] = 0; out[o++] = 0; out[o++] = 0; out[o++] = 60 // TTL 60 s
            out[o++] = 0; out[o] = rdLen.toByte()                 // rdata stays zero
        }
        return out
    }
}

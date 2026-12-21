package suhareb.relay.core.adblock

import java.util.Arrays

fun interface DomainFilter {
    fun isBlocked(domain: String): Boolean
}

/**
 * Compact domain list: only 64-bit hashes are kept (about 8 bytes per domain), sorted for binary search.
 * A blocked domain also blocks all of its subdomains; the allow list always wins.
 */
class BlockList(private val blocked: LongArray, private val allowed: LongArray) : DomainFilter {
    val size: Int get() = blocked.size

    override fun isBlocked(domain: String): Boolean {
        var s = domain.lowercase().trimEnd('.')
        if (s.isEmpty() || blocked.isEmpty()) return false
        var hit = false
        while (true) {
            val h = hash(s)
            if (allowed.isNotEmpty() && Arrays.binarySearch(allowed, h) >= 0) return false
            if (!hit && Arrays.binarySearch(blocked, h) >= 0) hit = true
            val dot = s.indexOf('.')
            if (dot < 0) break
            val rest = s.substring(dot + 1)
            if (!rest.contains('.')) break // never test a bare TLD
            s = rest
        }
        return hit
    }

    companion object {
        val EMPTY = BlockList(LongArray(0), LongArray(0))

        fun hash(s: String): Long {
            var h = -3750763034362895579L // FNV-1a offset basis
            for (c in s) {
                h = h xor c.code.toLong()
                h *= 1099511628211L
            }
            h = h xor (h ushr 33)
            h *= -49064778989728563L
            return h xor (h ushr 29)
        }
    }
}

/** Reads hosts files, plain domain lists and AdGuard/ABP-style `||domain^` rules. */
object BlockListParser {
    private val domainRe = Regex("^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$")
    private val whitespace = Regex("\\s+")

    fun extractDomain(raw: String): String? {
        var line = raw.trim().lowercase()
        if (line.isEmpty() || line[0] == '#' || line[0] == '!' || line[0] == '[') return null
        val comment = line.indexOf(" #")
        if (comment >= 0) line = line.substring(0, comment).trim()
        if (line.startsWith("@@")) return null
        var d: String
        if (line.startsWith("||")) {
            val end = line.indexOfFirst { it == '^' || it == '$' || it == '/' }
            d = line.substring(2, if (end < 0) line.length else end)
        } else {
            val parts = line.split(whitespace)
            d = when {
                parts.size >= 2 && (parts[0] == "0.0.0.0" || parts[0] == "127.0.0.1" || parts[0] == "::" || parts[0] == "::1") -> parts[1]
                parts.size == 1 -> parts[0]
                else -> return null
            }
        }
        d = d.removePrefix("*.").removePrefix(".").trimEnd('.')
        if (d.length > 253 || d.all { it.isDigit() || it == '.' } || d == "localhost") return null
        return if (domainRe.matches(d)) d else null
    }

    /** Sorted, de-duplicated hashes of every domain found. */
    fun parse(lines: Sequence<String>): LongArray {
        var buf = LongArray(1024)
        var n = 0
        for (line in lines) {
            val d = extractDomain(line) ?: continue
            if (n == buf.size) buf = buf.copyOf(buf.size * 2)
            buf[n++] = BlockList.hash(d)
        }
        return sortedUnique(buf.copyOf(n))
    }

    fun sortedUnique(a: LongArray): LongArray {
        if (a.isEmpty()) return a
        a.sort()
        var w = 1
        for (i in 1 until a.size) if (a[i] != a[w - 1]) a[w++] = a[i]
        return a.copyOf(w)
    }

    fun merge(vararg arrays: LongArray): LongArray {
        val all = LongArray(arrays.sumOf { it.size })
        var o = 0
        for (a in arrays) { System.arraycopy(a, 0, all, o, a.size); o += a.size }
        return sortedUnique(all)
    }
}

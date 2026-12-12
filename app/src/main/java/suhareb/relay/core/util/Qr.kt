package suhareb.relay.core.util

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter

object WifiQr {
    private fun esc(s: String) = buildString {
        for (c in s) {
            if (c == '\\' || c == ';' || c == ',' || c == ':' || c == '"') append('\\')
            append(c)
        }
    }

    /** Standard "WIFI:" QR payload understood by Android and iOS camera apps. */
    fun payload(ssid: String, password: String?): String =
        if (password.isNullOrEmpty()) "WIFI:T:nopass;S:${esc(ssid)};;"
        else "WIFI:T:WPA;S:${esc(ssid)};P:${esc(password)};;"
}

fun qrBitmap(content: String, size: Int = 640): Bitmap {
    val matrix = QRCodeWriter().encode(
        content, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 1)
    )
    val pixels = IntArray(size * size)
    for (y in 0 until size) for (x in 0 until size) {
        pixels[y * size + x] = if (matrix[x, y]) Color.BLACK else Color.WHITE
    }
    return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
}

data class JoinInfo(val ssid: String?, val password: String?, val host: String?, val port: Int?)

/** The Relay-app QR payload (relay://join?...) and a parser that also understands standard WIFI: QR codes. */
object RelayLink {
    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")
    private fun dec(s: String) = java.net.URLDecoder.decode(s, "UTF-8")

    fun payload(ssid: String?, password: String?, host: String, port: Int): String = buildString {
        append("relay://join?h=").append(enc(host)).append("&n=").append(port)
        if (ssid != null) append("&s=").append(enc(ssid))
        if (password != null) append("&p=").append(enc(password))
    }

    fun parse(text: String): JoinInfo? {
        val t = text.trim()
        if (t.startsWith("relay://join?", ignoreCase = true)) {
            val map = t.substringAfter('?').split('&').mapNotNull {
                val i = it.indexOf('=')
                if (i <= 0) null else it.substring(0, i) to runCatching { dec(it.substring(i + 1)) }.getOrDefault("")
            }.toMap()
            val host = map["h"]?.takeIf { it.isNotBlank() } ?: return null
            return JoinInfo(map["s"], map["p"], host, map["n"]?.toIntOrNull())
        }
        if (t.startsWith("WIFI:", ignoreCase = true)) {
            val fields = parseWifiFields(t.substring(5))
            val ssid = fields["S"] ?: return null
            return JoinInfo(ssid, fields["P"], null, null)
        }
        return null
    }

    private fun parseWifiFields(body: String): Map<String, String> {
        val parts = mutableListOf<String>()
        val cur = StringBuilder()
        var i = 0
        while (i < body.length) {
            val c = body[i]
            if (c == '\\' && i + 1 < body.length) { cur.append(body[i + 1]); i += 2; continue }
            if (c == ';') { parts += cur.toString(); cur.clear() } else cur.append(c)
            i++
        }
        if (cur.isNotEmpty()) parts += cur.toString()
        val out = mutableMapOf<String, String>()
        for (p in parts) {
            val k = p.indexOf(':')
            if (k > 0) out[p.substring(0, k)] = p.substring(k + 1)
        }
        return out
    }
}

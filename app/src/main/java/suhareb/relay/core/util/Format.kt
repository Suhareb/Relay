package suhareb.relay.core.util

import suhareb.relay.domain.SpeedUnit

fun formatBytes(bytes: Long): String {
    val b = bytes.toDouble()
    return when {
        bytes < 1024 -> "$bytes B"
        b < 1024.0 * 1024 -> "%.1f KB".format(b / 1024)
        b < 1024.0 * 1024 * 1024 -> "%.1f MB".format(b / (1024 * 1024))
        else -> "%.2f GB".format(b / (1024.0 * 1024 * 1024))
    }
}

fun formatSpeed(bytesPerSecond: Long, unit: SpeedUnit = SpeedUnit.AUTO): String {
    val kb = bytesPerSecond / 1024.0
    return when (unit) {
        SpeedUnit.KB_S -> "%.0f KB/s".format(kb)
        SpeedUnit.MB_S -> "%.2f MB/s".format(kb / 1024)
        SpeedUnit.AUTO -> when {
            bytesPerSecond < 1024 -> "$bytesPerSecond B/s"
            kb < 1024 -> "%.0f KB/s".format(kb)
            else -> "%.2f MB/s".format(kb / 1024)
        }
    }
}

fun formatDuration(totalSeconds: Long): String {
    val s = totalSeconds.coerceAtLeast(0)
    return "%02d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60)
}

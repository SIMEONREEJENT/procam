package com.example.procam.camera

import java.util.ArrayDeque

/**
 * Thread-safe bounded ring buffer recording recent runtime camera events
 * so users can copy/share an accurate diagnostic bundle with one tap.
 */
class DiagnosticLog(private val maxEntries: Int = 80) {
    private val entries = ArrayDeque<String>(maxEntries)
    private val lock = Any()

    fun log(tag: String, message: String, timeMs: Long = System.currentTimeMillis()) {
        val sec = (timeMs / 1000L) % 86_400L
        val stamp = "%02d:%02d:%02d.%03d".format(sec / 3600, (sec / 60) % 60, sec % 60, timeMs % 1000L)
        val line = "[$stamp] $tag: $message"
        synchronized(lock) {
            if (entries.size >= maxEntries) entries.removeFirst()
            entries.addLast(line)
        }
    }

    fun dump(): String = synchronized(lock) {
        if (entries.isEmpty()) "(no events logged)" else entries.joinToString("\n")
    }

    fun clear() = synchronized(lock) { entries.clear() }
}

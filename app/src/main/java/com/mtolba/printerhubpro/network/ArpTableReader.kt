package com.mtolba.printerhubpro.network

import java.io.File

/**
 * §51.4: the kernel's ARP table already holds the IP-to-MAC mapping of every host this
 * phone has talked to on the LAN, which is what makes a MAC OUI readable without SNMP.
 *
 * The honest limit: Android 10 and later refuse `/proc/net/arp` to apps, and on those
 * builds this returns `readable = false` with the reason. The caller then keeps the MAC
 * unknown instead of pretending the network has none, and §51.1's confidence simply
 * misses that one signal.
 *
 * Pure parsing lives in [parse] so every rule is testable on the JVM.
 */
object ArpTableReader {

    const val ZERO_MAC = "00:00:00:00:00:00"
    private const val DEFAULT_PATH = "/proc/net/arp"
    private const val CACHE_TTL_MS = 5_000L

    data class Entry(val ip: String, val mac: String, val flags: String, val device: String) {
        /** An incomplete ARP entry carries the all-zero MAC; it names no vendor. */
        val isComplete: Boolean get() = mac.isNotBlank() && mac != ZERO_MAC
    }

    data class Snapshot(
        val entries: List<Entry> = emptyList(),
        val readable: Boolean = false,
        val reason: String = ""
    ) {
        fun macFor(ip: String): String {
            val wanted = ip.trim()
            if (wanted.isBlank()) return ""
            return entries.firstOrNull { it.ip == wanted && it.isComplete }?.mac.orEmpty()
        }
    }

    @Volatile
    private var cached: Snapshot? = null

    @Volatile
    private var cachedAtMs: Long = 0L

    /** Parses `/proc/net/arp` text. The header line and blank lines are skipped. */
    fun parse(text: String): List<Entry> {
        if (text.isBlank()) return emptyList()
        return text.lineSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .filterNot { it.startsWith("IP address", ignoreCase = true) }
            .mapNotNull { line ->
                val parts = line.split(Regex("\\s+"))
                if (parts.size < 6) return@mapNotNull null
                val ip = parts[0]
                if (ip.isBlank() || !ip.first().isDigit()) return@mapNotNull null
                Entry(ip = ip, mac = parts[3], flags = parts[2], device = parts[5])
            }
            .toList()
    }

    /** Reads the table once. A blocked or missing file is reported, never thrown. */
    fun read(path: String = DEFAULT_PATH): Snapshot {
        val file = File(path)
        if (!file.exists()) {
            return Snapshot(readable = false, reason = "ARP table not available at $path")
        }
        return runCatching { parse(file.readText()) }
            .map { entries ->
                if (entries.isEmpty()) {
                    Snapshot(entries = entries, readable = true, reason = "ARP table is empty")
                } else {
                    Snapshot(entries = entries, readable = true)
                }
            }
            .getOrElse { error ->
                Snapshot(readable = false, reason = "ARP table unreadable: ${error.javaClass.simpleName}")
            }
    }

    /**
     * One read per scan instead of one per host: the cache lives [CACHE_TTL_MS] so a subnet
     * sweep of 254 addresses does not open the file 254 times.
     */
    fun snapshot(nowMs: Long = System.currentTimeMillis()): Snapshot {
        val hit = cached
        if (hit != null && nowMs - cachedAtMs in 0..CACHE_TTL_MS) return hit
        val fresh = read()
        cached = fresh
        cachedAtMs = nowMs
        return fresh
    }

    /** Test and scan-boundary hook: the next snapshot() reads the file again. */
    fun resetCache() {
        cached = null
        cachedAtMs = 0L
    }
}

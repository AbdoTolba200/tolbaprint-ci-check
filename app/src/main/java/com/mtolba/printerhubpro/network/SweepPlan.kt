package com.mtolba.printerhubpro.network

/**
 * Spec 42.4: a subnet sweep is bounded. The prefix must be a private /24 (three octets), the host range is
 * clamped to 1..254 (.0 is the network, .255 the broadcast), and at most [MAX_CONCURRENCY] probes run at once.
 * A prefix that is not private LAN yields a refusal and no hosts, so a typo like "8.8.8" cannot aim a sweep
 * at the internet. Pure: no network access.
 */
object SweepPlan {
    const val MAX_HOSTS = 254
    const val MAX_CONCURRENCY = 32

    /** Rate limit: a new probe is started at most this often, so a sweep cannot burst 254 requests at once. */
    const val MIN_PROBE_INTERVAL_MS = 10L

    /** Shown to the user before a sweep starts: the app is about to probe the local network. */
    const val SCAN_NOTICE =
        "TolbaPrint will check the devices on your local network (up to 254 addresses) to find printers. Nothing is sent to the internet."

    /** Earliest start offset in ms for the [index]-th host (0-based) under the rate limit. */
    fun startOffsetMs(index: Int): Long = index.coerceAtLeast(0) * MIN_PROBE_INTERVAL_MS

    data class Plan(val prefix: String, val first: Int, val last: Int, val refusal: String) {
        val hosts: List<Int> get() = if (refusal.isNotEmpty()) emptyList() else (first..last).toList()
    }

    fun plan(rawPrefix: String, start: Int, end: Int): Plan {
        val prefix = rawPrefix.trim().trimEnd('.')
        val octets = prefix.split('.')
        val shapeOk = octets.size == 3 && octets.all { part ->
            part.length in 1..3 && part.all { it.isDigit() } && part.toInt() in 0..255
        }
        if (!shapeOk) return Plan(prefix, 0, 0, "Subnet must be three numbers like 192.168.1.")
        if (!PrivateNetworkGuard.isPrivateLanHost("$prefix.1")) {
            return Plan(prefix, 0, 0, "Subnet $prefix.x is not a private local network, so it was not scanned.")
        }
        val first = start.coerceAtLeast(1)
        val last = end.coerceAtMost(MAX_HOSTS)
        if (first > last) return Plan(prefix, first, last, "The host range is empty.")
        return Plan(prefix, first, last, "")
    }
}

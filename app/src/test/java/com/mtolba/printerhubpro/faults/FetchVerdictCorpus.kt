package com.mtolba.printerhubpro.faults

/**
 * 51.65: what the two fetch doors answer today, written once so both doors are held to the same table.
 *
 * These doors are not copies of the engine's private-LAN rule and must not be pointed at it: that rule answers
 * "is this the printer's own LAN", and it says no to loopback on purpose, which in a deny list would mean
 * "allowed". These answer "may this be fetched", and the direction of the error is the dangerous one. So the table
 * pins today's answers, including the two places the doors deliberately differ, before anyone moves either of them.
 */
object FetchVerdictCorpus {

    /** One host, what each door answers (true = refused), and the reason they differ where they do. */
    data class Row(
        val host: String,
        val docPolicyRefuses: Boolean,
        val articleRefuses: Boolean,
        val why: String = ""
    )

    val rows = listOf(
        Row("127.0.0.1", true, true, "loopback: refused by both, although the engine calls it not-private"),
        Row("::1", true, true, "IPv6 loopback"),
        Row("10.0.0.1", true, true, "private /8"),
        Row("192.168.1.5", true, true, "private /16"),
        Row("172.16.0.1", true, true, "private /12"),
        Row("169.254.1.1", true, true, "link-local"),
        Row("100.64.0.1", true, true, "carrier-grade NAT"),
        Row("0.0.0.0", true, true, "\"this network\""),
        Row("224.0.0.1", true, true, "multicast"),
        Row("8.8.8.8", false, false, "public"),
        Row("1.1.1.1", false, false, "public"),
        Row("198.18.0.1", true, false,
            "benchmarking range: the documentation policy refuses it and the article fetcher has no branch for it"),
        Row("localhost", true, true, "the name of this device"),
        Row("printer.local", false, true,
            "mDNS name: the policy does not resolve names and leaves this to its caller; the article fetcher refuses it itself"),
        Row("printer.internal", false, true,
            "the policy leaves names to its caller, which resolves them; the article fetcher refuses intranet names itself"),
        Row("example.com", false, false, "a public name")
    )

    /** The rows where the two doors answer differently, so the difference is visible rather than implied. */
    val divergences get() = rows.filter { it.docPolicyRefuses != it.articleRefuses }
}

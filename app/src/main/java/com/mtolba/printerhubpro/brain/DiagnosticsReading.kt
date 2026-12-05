package com.mtolba.printerhubpro.brain

/**
 * Row 13.3 "Analyze Diagnostics": what a diagnostics run means, in plain words.
 *
 * No model and no network. The input is only what the app already decided about each check: its
 * status, the cause the app assigned, and whether the check was probed just now or read from the
 * last discovery. The check's name and its failure text are free text and never reach here, so
 * nothing a printer or a network says can become an instruction.
 *
 * The headline follows the order in which a connection actually breaks: the printer, the network,
 * the port, the protocol, the password, then the printer's own error. Saying "port closed" when the
 * printer is offline would be a guess dressed as a cause, so the earliest broken layer wins and the
 * later ones are left to the counts.
 */
object DiagnosticsReading {

    enum class Status(val code: String) {
        HEALTHY("healthy"),
        WARNING("warning"),
        CRITICAL("critical"),
        UNKNOWN("unknown")
    }

    /** The causes the app already separates (rows 12.4 and 12.5). Never mixed, never inferred. */
    enum class Fault(val code: String) {
        NONE("none"),
        PRINTER_OFFLINE("printer_offline"),
        NETWORK_UNREACHABLE("network_unreachable"),
        PORT_CLOSED("port_closed"),
        PROTOCOL_UNSUPPORTED("protocol_unsupported"),
        AUTH_FAILURE("auth_failure"),
        PRINTER_ERROR("printer_error"),
        STATUS_NOT_REPORTED("status_not_reported"),
        NOT_DETERMINED("not_determined")
    }

    enum class Source(val code: String) {
        /** Probed just now. */
        LIVE("live"),

        /** Read from the last discovery: it says what was true then, not now. */
        STORED("stored")
    }

    data class Finding(val status: Status, val fault: Fault, val source: Source)

    enum class Headline(val key: String) {
        /** The run produced nothing to read. */
        NO_TESTS("noTests"),
        PRINTER_OFFLINE("printerOffline"),
        NETWORK_UNREACHABLE("networkUnreachable"),
        PORT_CLOSED("portClosed"),
        PROTOCOL_UNSUPPORTED("protocolUnsupported"),
        AUTH_FAILURE("authFailure"),
        PRINTER_ERROR("printerError"),
        STATUS_NOT_REPORTED("statusNotReported"),
        /** Something failed and the app could not tell why. Said plainly, not guessed at. */
        FAILED_UNEXPLAINED("failedUnexplained"),
        /** Nothing failed, but at least one check came back with a warning. */
        WARNING_ONLY("warningOnly"),
        /** Every check came back unknown: nothing was concluded either way. */
        NOTHING_CONCLUDED("nothingConcluded"),
        READY("ready")
    }

    data class Cause(val fault: String, val count: Int)

    data class Reading(
        val headline: String,
        val causes: List<Cause>,
        val total: Int,
        val failed: Int,
        val warned: Int,
        val unknown: Int,
        /** Every result came from the last discovery: nothing was probed just now. */
        val stale: Boolean
    )

    /** How a broken connection is found, in the order it breaks. */
    private val LAYER_ORDER: List<Pair<Fault, Headline>> = listOf(
        Fault.PRINTER_OFFLINE to Headline.PRINTER_OFFLINE,
        Fault.NETWORK_UNREACHABLE to Headline.NETWORK_UNREACHABLE,
        Fault.PORT_CLOSED to Headline.PORT_CLOSED,
        Fault.PROTOCOL_UNSUPPORTED to Headline.PROTOCOL_UNSUPPORTED,
        Fault.AUTH_FAILURE to Headline.AUTH_FAILURE
    )

    fun read(findings: List<Finding>): Reading {
        if (findings.isEmpty()) {
            return Reading(Headline.NO_TESTS.key, emptyList(), 0, 0, 0, 0, stale = false)
        }
        val failed = findings.count { it.status == Status.CRITICAL }
        val warned = findings.count { it.status == Status.WARNING }
        val unknown = findings.count { it.status == Status.UNKNOWN }
        return Reading(
            headline = headlineOf(findings).key,
            causes = causesOf(findings),
            total = findings.size,
            failed = failed,
            warned = warned,
            unknown = unknown,
            // One live probe is enough for the reading to be about now.
            stale = findings.all { it.source == Source.STORED }
        )
    }

    private fun headlineOf(findings: List<Finding>): Headline {
        val broken = findings.filter { it.status == Status.CRITICAL }
        for ((fault, headline) in LAYER_ORDER) {
            if (broken.any { it.fault == fault }) return headline
        }
        if (broken.any { it.fault == Fault.PRINTER_ERROR }) return Headline.PRINTER_ERROR
        if (broken.any { it.fault == Fault.STATUS_NOT_REPORTED }) return Headline.STATUS_NOT_REPORTED
        // A failure with no cause is still a failure: it is never rounded down to "warning".
        if (broken.isNotEmpty()) return Headline.FAILED_UNEXPLAINED
        if (findings.any { it.status == Status.WARNING }) return Headline.WARNING_ONLY
        if (findings.all { it.status == Status.UNKNOWN }) return Headline.NOTHING_CONCLUDED
        if (findings.any { it.status == Status.UNKNOWN }) return Headline.WARNING_ONLY
        return Headline.READY
    }

    /**
     * Which causes came up, most common first, then in layer order so a tie reads the same way
     * every time. `none` is not a cause and is left out.
     */
    private fun causesOf(findings: List<Finding>): List<Cause> {
        val rank = Fault.values().mapIndexed { i, f -> f to i }.toMap()
        return findings
            .map { it.fault }
            .filter { it != Fault.NONE }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedWith(compareByDescending<Map.Entry<Fault, Int>> { it.value }.thenBy { rank[it.key] ?: 99 })
            .take(MAX_CAUSES)
            .map { Cause(it.key.code, it.value) }
    }

    const val MAX_CAUSES = 5
}

package com.mtolba.printerhubpro.printing

/**
 * 34.24: what a RAW 9100 or thermal-LAN send that did not report ok becomes in Kotlin.
 *
 * [outcome] is the field Rust's tcp_send result carries: "failed" (nothing reached the printer) or
 * "uncertain" (bytes had started going out). An uncertain send may be partly on paper, so it is a
 * PrintOutcomeUncertainException, which the journal files as Unknown and RetryGatePolicy will not call Clear.
 * Every other outcome stays the IllegalStateException the senders always threw.
 */
object RawSendFailure {
    fun of(label: String, outcome: String, detail: String): RuntimeException =
        if (outcome == "uncertain") {
            PrintOutcomeUncertainException("$label: the send stopped after data reached the printer, so it may have printed. $detail")
        } else {
            IllegalStateException("$label: $detail")
        }
}

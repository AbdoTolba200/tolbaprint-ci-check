package com.mtolba.printerhubpro.nativecore

/**
 * Doc 10 section 4: the answer to a scan-plan request.
 *
 * [available] false means the engine could not be asked at all, which is its own state and
 * never "no printers found". [ok] false with [reason] means Rust was asked and answered that
 * there is no range. [ok] true is a plan, and [note] is the sentence the card shows.
 */
data class ScanPlan(
    val available: Boolean,
    val ok: Boolean,
    val prefix: String = "",
    val startHost: Int = 0,
    val endHost: Int = 0,
    val timeoutMs: Int = 0,
    val channels: List<String> = emptyList(),
    val source: String = "",
    val interfaceName: String = "",
    val narrowed: Boolean = false,
    val note: String = "",
    val reason: String = "",
    val failure: String = ""
)

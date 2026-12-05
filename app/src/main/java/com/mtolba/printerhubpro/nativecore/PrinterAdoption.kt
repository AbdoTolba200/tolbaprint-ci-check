package com.mtolba.printerhubpro.nativecore

/**
 * Which probe report a row may be built from.
 *
 * This is a lookup, not a decision. Rust decides which report a row is built from - in
 * `adoption::adopt_for_row`, applying the doc-08 variant order and then the lowest port - and
 * marks that one report `adopted` on the wire. This object returns that report and nothing
 * else. Do not add an ordering, a comparison or a fallback here: a second ordering is exactly
 * the divergence that put four copies of the adoption rule in the app in the first place, and
 * a confidence comparison here is the rule the owner removed rather than moved.
 *
 * A device that identified nothing has no adopted report at all. It is not discarded: it keeps
 * its evidence line, it stays listed, and it is not offered for printing because nothing said
 * what it is.
 */
object PrinterAdoption {
    /**
     * The report Rust chose for this host, or null when it chose none.
     *
     * `ok` stays in the filter because a probe that did not run cannot have produced an answer.
     * The flag is Rust's and the order of [reports] is Rust's too: the first flagged report wins,
     * which is the only element of ordering this file is allowed to have.
     */
    fun adopted(
        reports: List<RustNetBridge.AdaptiveProbeResult>
    ): RustNetBridge.AdaptiveProbeResult? =
        reports.firstOrNull { it.ok && it.adopted }
}

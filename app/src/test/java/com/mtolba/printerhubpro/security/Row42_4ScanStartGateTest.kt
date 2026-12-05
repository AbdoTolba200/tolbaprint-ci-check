package com.mtolba.printerhubpro.security

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 42.4: a sweep starts only after the notice has been shown, and the engine refuses a sweep
 * without the acknowledgement. A blank notice is therefore a failure to obtain it, not
 * permission to scan: starting anyway reaches the user as "no printers found" instead of as
 * an error. This is the only place that rule is asserted in Kotlin; the engine's own refusal
 * is pinned in Rust (`row42_4_a_sweep_without_the_notice_acknowledged_is_refused`).
 */
class Row42_4ScanStartGateTest {
    @Test
    fun row42_4_a_blank_notice_is_a_failure_not_permission_to_scan() {
        assertEquals(ScanStartGate.NOTICE_UNAVAILABLE, ScanStartGate.refusalCode(""))
        assertEquals(ScanStartGate.NOTICE_UNAVAILABLE, ScanStartGate.refusalCode("   "))
        assertEquals(ScanStartGate.NOTICE_UNAVAILABLE, ScanStartGate.refusalCode("\n\t"))
    }

    @Test
    fun row42_4_a_notice_that_arrived_lets_the_scan_start_once_it_is_shown() {
        assertEquals("", ScanStartGate.refusalCode("سيفحص التطبيق الأجهزة على شبكتك المحلية"))
    }
}

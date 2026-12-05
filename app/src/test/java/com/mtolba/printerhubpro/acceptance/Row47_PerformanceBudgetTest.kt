package com.mtolba.printerhubpro.acceptance

import com.mtolba.printerhubpro.data.PerformanceBudget
import com.mtolba.printerhubpro.data.PerformanceBudget.Measurement
import com.mtolba.printerhubpro.data.PerformanceBudget.Target
import com.mtolba.printerhubpro.data.PerformanceBudget.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Row47_PerformanceBudgetTest {
    private fun m(t: Target, v: Double?, dev: String? = "Pixel 6", av: String? = "14", d: String? = "2026-12-05",
                  set: String? = "set-A", runs: Int? = 20) = Measurement(t, dev, av, d, v, set, runs)

    @Test fun constantsAreTheSpecSentence() {
        assertEquals(5_000L, PerformanceBudget.DISCOVERY_MAX_MS)
        assertEquals(2_000L, PerformanceBudget.APP_OPEN_MAX_MS)
        assertEquals(1_000L, PerformanceBudget.FIRST_PREVIEW_PAGE_MAX_MS)
        assertEquals(50, PerformanceBudget.PREVIEW_FIXTURE_PAGES)
        assertEquals(300, PerformanceBudget.MEMORY_UNDER_MIB)
        assertEquals(40, PerformanceBudget.PACKAGE_UNDER_MIB_PER_ABI)
        assertEquals(95.0, PerformanceBudget.DISCOVERY_SUCCESS_MIN_PERCENT, 0.0)
        assertEquals(90.0, PerformanceBudget.MODEL_IDENTIFICATION_MIN_PERCENT, 0.0)
    }

    @Test fun withinIsInclusiveUnderIsStrictOrMoreIsInclusive() {
        assertEquals(Verdict.PASS, PerformanceBudget.verdict(m(Target.DISCOVERY, 5000.0)))
        assertEquals(Verdict.FAIL, PerformanceBudget.verdict(m(Target.DISCOVERY, 5001.0)))
        assertEquals(Verdict.PASS, PerformanceBudget.verdict(m(Target.APP_OPEN, 2000.0)))
        assertEquals(Verdict.FAIL, PerformanceBudget.verdict(m(Target.APP_OPEN, 2001.0)))
        assertEquals(Verdict.PASS, PerformanceBudget.verdict(m(Target.FIRST_PREVIEW_PAGE, 1000.0)))
        assertEquals(Verdict.FAIL, PerformanceBudget.verdict(m(Target.FIRST_PREVIEW_PAGE, 1001.0)))
        assertEquals(Verdict.PASS, PerformanceBudget.verdict(m(Target.MEMORY, 299.9)))
        assertEquals(Verdict.FAIL, PerformanceBudget.verdict(m(Target.MEMORY, 300.0)))
        assertEquals(Verdict.PASS, PerformanceBudget.verdict(m(Target.PACKAGE_PER_ABI, 39.9)))
        assertEquals(Verdict.FAIL, PerformanceBudget.verdict(m(Target.PACKAGE_PER_ABI, 40.0)))
        assertEquals(Verdict.PASS, PerformanceBudget.verdict(m(Target.DISCOVERY_SUCCESS, 95.0)))
        assertEquals(Verdict.FAIL, PerformanceBudget.verdict(m(Target.DISCOVERY_SUCCESS, 94.9)))
        assertEquals(Verdict.PASS, PerformanceBudget.verdict(m(Target.MODEL_IDENTIFICATION, 90.0)))
        assertEquals(Verdict.FAIL, PerformanceBudget.verdict(m(Target.MODEL_IDENTIFICATION, 89.9)))
    }

    @Test fun noValueOrNoNamedDeviceOrDateIsNeverAPass() {
        for (t in Target.values()) assertEquals(Verdict.NOT_MEASURED, PerformanceBudget.verdict(m(t, null)))
        assertEquals(Verdict.NOT_MEASURED, PerformanceBudget.verdict(m(Target.APP_OPEN, 1.0, dev = null)))
        assertEquals(Verdict.NOT_MEASURED, PerformanceBudget.verdict(m(Target.APP_OPEN, 1.0, dev = " ")))
        assertEquals(Verdict.NOT_MEASURED, PerformanceBudget.verdict(m(Target.APP_OPEN, 1.0, av = null)))
        assertEquals(Verdict.NOT_MEASURED, PerformanceBudget.verdict(m(Target.APP_OPEN, 1.0, d = "")))
        assertEquals(Verdict.NOT_MEASURED, PerformanceBudget.verdict(m(Target.APP_OPEN, Double.NaN)))
        assertEquals(Verdict.NOT_MEASURED, PerformanceBudget.verdict(m(Target.APP_OPEN, -1.0)))
    }

    @Test fun ratiosNeedADeclaredDeviceSetAndRuns() {
        assertEquals(Verdict.NOT_MEASURED, PerformanceBudget.verdict(m(Target.DISCOVERY_SUCCESS, 99.0, set = null)))
        assertEquals(Verdict.NOT_MEASURED, PerformanceBudget.verdict(m(Target.MODEL_IDENTIFICATION, 99.0, set = "")))
        assertEquals(Verdict.NOT_MEASURED, PerformanceBudget.verdict(m(Target.DISCOVERY_SUCCESS, 99.0, runs = 0)))
        assertEquals(Verdict.NOT_MEASURED, PerformanceBudget.verdict(m(Target.DISCOVERY_SUCCESS, 101.0)))
        assertEquals(Verdict.PASS, PerformanceBudget.verdict(m(Target.APP_OPEN, 1500.0, set = null, runs = null)))
    }

    @Test fun percentFromCounts() {
        assertEquals(95.0, PerformanceBudget.percent(19, 20)!!, 1e-9)
        assertNull(PerformanceBudget.percent(0, 0))
        assertNull(PerformanceBudget.percent(5, 4))
        assertNull(PerformanceBudget.percent(-1, 4))
    }

    @Test fun reportRowHasTheSixColumnsAndDashesWhereUnknown() {
        assertEquals(listOf("App open <= 2 s", "Pixel 6", "14", "2026-12-05", "1800 ms", "pass"),
            PerformanceBudget.reportRow(m(Target.APP_OPEN, 1800.0)))
        assertEquals(listOf("Memory < 300 MB", "-", "-", "-", "not measured", "-"),
            PerformanceBudget.reportRow(Measurement(Target.MEMORY)))
        assertEquals("fail", PerformanceBudget.reportRow(m(Target.MEMORY, 310.5))[5])
        assertEquals("310.5 MiB", PerformanceBudget.reportRow(m(Target.MEMORY, 310.5))[4])
        // a value without a named device is shown as not measured, not as a number
        assertEquals("not measured", PerformanceBudget.reportRow(m(Target.APP_OPEN, 1.0, dev = null))[4])
    }
}

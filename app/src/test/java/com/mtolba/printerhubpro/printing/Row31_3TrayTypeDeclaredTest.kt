package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 31.3 (tray-type half): the app tells declared configuration from physically verified paper, in
 * both directions. PaperSelectionGuardTest already checks that TRAY_TYPE_DECLARED exists for a match.
 * It does not read the message, and nothing covered TRAY_TYPE_UNKNOWN.
 */
class Row31_3TrayTypeDeclaredTest {

    private fun tray(type: String?) = ReportedTray("t1", "Tray 1", "A4", type, 60, true, "SNMP", 5)
    private val needs = JobNeeds(pages = 3, mediaSize = "A4", mediaType = "plain")

    /**
     * Fails at PaperSelectionGuard.kt:78-83 if the TRAY_TYPE_DECLARED message loses its "declared, not
     * physically verified" wording ("إعداد معلن" and "ليس تحققًا ماديًا"), or if a matching type stops
     * producing that code.
     */
    @Test
    fun `a matching tray type is labelled declared and not verified`() {
        val result = PaperSelectionGuard.verifyManualTray(needs, tray("plain"))
        assertTrue(result.compatible)
        val reason = result.reasons.firstOrNull { it.code == "TRAY_TYPE_DECLARED" }
        assertNotNull("expected TRAY_TYPE_DECLARED in ${result.reasons.map { it.code }}", reason)
        assertTrue(reason!!.textAr, reason.textAr.contains("إعداد معلن"))
        assertTrue(reason.textAr, reason.textAr.contains("ليس تحققًا ماديًا"))
        assertEquals("SNMP", reason.source)
        assertTrue(result.warnings.none { it.code == "TRAY_TYPE_UNKNOWN" })
    }

    /**
     * Fails at PaperSelectionGuard.kt:60-65 if a tray that reports no type is treated as a match: the
     * warning would vanish, and TRAY_TYPE_DECLARED would appear for a type nobody declared.
     */
    @Test
    fun `a tray that reports no type is unknown and never assumed to match`() {
        val result = PaperSelectionGuard.verifyManualTray(needs, tray(null))
        val warning = result.warnings.firstOrNull { it.code == "TRAY_TYPE_UNKNOWN" }
        assertNotNull("expected TRAY_TYPE_UNKNOWN in ${result.warnings.map { it.code }}", warning)
        assertTrue(warning!!.textAr, warning.textAr.contains("plain"))
        assertEquals("SNMP", warning.source)
        assertFalse(
            "no declared-type claim without a reported type",
            result.reasons.any { it.code == "TRAY_TYPE_DECLARED" }
        )
    }
}

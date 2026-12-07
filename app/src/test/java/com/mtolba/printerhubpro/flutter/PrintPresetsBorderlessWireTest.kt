package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.printing.PrintSettingsRequest
import com.mtolba.printerhubpro.printing.PrintSettingsSupport
import com.mtolba.printerhubpro.printing.PrintSettingsValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 6.20: the stored borderless answer reaches the settings rule.
 *
 * The blob was handed to supportFrom and never read, so borderlessSupported was always null and
 * PrintSettingsValidation.kt's borderless rule could not fire: a borderless job on a printer that
 * cannot print borderless was offered as if it were fine.
 *
 * What it would catch: dropping the field from the PrintSettingsSupport built here (the rule goes
 * dead again, silently), or reading a missing key as false instead of null (a printer whose margins
 * were never read would start refusing borderless, which it never said).
 */
class PrintPresetsBorderlessWireTest {

    private fun support(capabilitiesJson: String) = PrintPresetsPayload.supportFrom(
        paperSizes = "", qualities = "", colorModes = "", duplexModes = "",
        resolutions = "", mediaTypes = "", paperSources = "",
        copiesMin = null, copiesMax = null, capabilitiesJson = capabilitiesJson
    )

    @Test
    fun `a stored refusal reaches the rule and refuses a borderless job`() {
        val s = support("""{"ippBorderlessSupported":false}""")
        assertEquals(false, s.borderlessSupported)
        val violations = PrintSettingsValidator.validate(
            PrintSettingsRequest(borderless = true), s
        ).map { it.field }
        assertTrue("expected a borderless violation, got $violations", "borderless" in violations)
    }

    @Test
    fun `a stored yes allows the job and a silent record refuses nothing`() {
        val yes = support("""{"ippBorderlessSupported":true}""")
        assertEquals(true, yes.borderlessSupported)
        assertTrue(PrintSettingsValidator.validate(PrintSettingsRequest(borderless = true), yes).isEmpty())

        // Never read: unknown, and unknown refuses nothing.
        val silent = support("{}")
        assertEquals(null, silent.borderlessSupported)
        assertTrue(PrintSettingsValidator.validate(PrintSettingsRequest(borderless = true), silent).isEmpty())
        // Not JSON at all is the same answer: unknown, not a refusal.
        assertEquals(null, support("not json").borderlessSupported)
        // And a non-borderless job is never refused whatever the printer said.
        assertTrue(PrintSettingsValidator.validate(PrintSettingsRequest(borderless = false), support("""{"ippBorderlessSupported":false}""")).isEmpty())
    }
}

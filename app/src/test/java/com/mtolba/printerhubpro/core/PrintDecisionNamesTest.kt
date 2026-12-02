package com.mtolba.printerhubpro.core

import org.junit.Assert.assertEquals
import org.junit.Test

class PrintDecisionNamesTest {

    @Test
    fun `the name the bridge sent wins`() {
        assertEquals("Hallway M404", PrintDecisionNames.resolve("Hallway M404", "Stored", "p1"))
    }

    @Test
    fun `a bridge that sent nothing falls back to the stored printer`() {
        // The real shape today: revalidatePrintDecision sends no name at all.
        assertEquals("Stored", PrintDecisionNames.resolve(null, "Stored", "p1"))
    }

    @Test
    fun `blank and missing both fall through, and the id is the last resort`() {
        assertEquals("p1", PrintDecisionNames.resolve("  ", null, "p1"))
        assertEquals("p1", PrintDecisionNames.resolve("", "   ", " p1 "))
    }

    @Test
    fun `a name is never empty, which is the hole this closes`() {
        for (pair in listOf(null to null, "" to "", " " to "\t")) {
            val resolved = PrintDecisionNames.resolve(pair.first, pair.second, "printer-7")
            assertEquals("printer-7", resolved)
        }
    }
}

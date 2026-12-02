package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Spec §30.2 / row 30.10: the registry that lets the send path compare a fresh decision with the
 * one the user actually saw. The comparison rule itself is [PrintDecisionRevalidation]'s and has
 * its own test; this covers only what this file owns - what is kept, what is dropped, and that an
 * unknown record id never invents a decision to compare against.
 */
class ShownDecisionRegistryTest {

    private fun decision(printerId: String?) = PrintDecision(
        chosenPrinterId = printerId,
        chosenPrinterName = printerId?.let { "Printer $it" },
        eligible = emptyList(),
        rejected = emptyList(),
        tray = TrayDecision(trayId = null, trayName = null, reasons = emptyList(), warning = null),
        duplex = false,
        color = false,
        warnings = emptyList(),
        explanation = emptyList(),
        snapshotFacts = emptyList(),
        needsUserConfirmation = false,
        autoPickAllowed = true,
        confidence = FactConfidence.UNKNOWN
    )

    @Test
    fun rememberThenGetReturnsTheNeedsAndTheDecisionThatWereShown() {
        val registry = ShownDecisionRegistry()
        val needs = JobNeeds(copies = 3, wantsDuplex = true)
        registry.remember("record-1", needs, decision("printer-a"))

        val shown = registry.get("record-1")

        assertNotNull("a decision that was remembered must be readable by its record id", shown)
        assertEquals(needs, shown!!.first)
        assertEquals("printer-a", shown.second.chosenPrinterId)
    }

    @Test
    fun anUnknownRecordIdReadsAsNothingRatherThanAsAnEmptyDecision() {
        val registry = ShownDecisionRegistry()
        registry.remember("record-1", JobNeeds(), decision("printer-a"))

        assertNull(registry.get("record-2"))
        assertNull(registry.get(null))
        assertNull(registry.get(""))
        assertNull(registry.get("   "))
    }

    @Test
    fun onlyTheNewestEntriesAreKept() {
        val registry = ShownDecisionRegistry(maxEntries = 3)
        repeat(5) { index -> registry.remember("record-$index", JobNeeds(), decision("printer-$index")) }

        assertNull("the oldest entry must be dropped rather than kept forever", registry.get("record-0"))
        assertNull(registry.get("record-1"))
        assertNotNull(registry.get("record-2"))
        assertNotNull(registry.get("record-3"))
        assertNotNull(registry.get("record-4"))
    }

    @Test
    fun rememberingTheSameRecordAgainReplacesItInsteadOfDuplicatingIt() {
        val registry = ShownDecisionRegistry(maxEntries = 2)
        registry.remember("record-a", JobNeeds(), decision("printer-old"))
        registry.remember("record-b", JobNeeds(), decision("printer-b"))
        // Re-remembering a is a correction, not a second entry: it must become the newest, so
        // that the next entry to be pruned is record-b and not the one just corrected.
        registry.remember("record-a", JobNeeds(copies = 9), decision("printer-new"))
        registry.remember("record-c", JobNeeds(), decision("printer-c"))

        assertNotNull("the corrected record must survive pruning", registry.get("record-a"))
        assertEquals("printer-new", registry.get("record-a")!!.second.chosenPrinterId)
        assertEquals(9, registry.get("record-a")!!.first.copies)
        assertNull("the entry that is now the oldest must be the one dropped", registry.get("record-b"))
        assertNotNull(registry.get("record-c"))
    }

    @Test
    fun aBlankRecordIdIsNeverStored() {
        val registry = ShownDecisionRegistry()
        registry.remember("", JobNeeds(), decision("printer-a"))

        assertNull(registry.get(""))
        assertNull(registry.get(null))
    }
}

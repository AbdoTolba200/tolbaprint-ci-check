package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Row 46.6: which resolution stamp the merge keeps.
 *
 * mergeCatalogClaims takes `maxOf(incoming.catalogResolvedAt, stored.catalogResolvedAt)` on the
 * ordinary path, so the stamp follows the newer observation whichever side it arrives from. Both
 * cases in StaleCatalogClaimsTest use an incoming stamp of 0 against a stored 1000, which pins only
 * the "stored is newer" direction: a merge rewritten to keep the stored stamp whenever one exists
 * would pass every test in the tree today. The first two cases below pin the two directions
 * separately, so deleting either side of the maxOf turns one of them red, and the third pins the tie
 * so that "newer wins" cannot be implemented as "the incoming one always wins".
 *
 * The fourth case is the cleared path, where maxOf must not be applied at all: a withdrawn claim has
 * no stamp of its own, and carrying the stored one forward would date a claim that is gone.
 */
class CatalogClaimResolvedAtTest {
    private fun row(resolvedAt: Long, name: String = "HP LaserJet Pro M404dn") =
        PrinterDevice(name = name, ip = "10.0.0.7", catalogModelName = name,
            catalogResolvedAt = resolvedAt)

    private fun merge(incoming: PrinterDevice, stored: PrinterDevice?, cleared: Boolean = false) =
        mergeCatalogClaims(incoming, stored, cleared, { "notes" }, { "recommendation" })

    @Test
    fun anIncomingStampNewerThanTheStoredOneWins() {
        val merged = merge(row(2_000L), row(1_000L))
        assertEquals("the later observation dates the claim", 2_000L, merged.catalogResolvedAt)
    }

    @Test
    fun aStoredStampNewerThanTheIncomingOneWins() {
        val merged = merge(row(1_000L), row(2_000L))
        assertEquals("a save that knows less must not date the claim backwards", 2_000L,
            merged.catalogResolvedAt)
    }

    @Test
    fun anEqualStampStaysThatStamp() {
        val merged = merge(row(1_500L), row(1_500L))
        assertEquals(1_500L, merged.catalogResolvedAt)
    }

    @Test
    fun aClearedRowTakesItsOwnStampAndNeverTheStoredOne() {
        val cleared = merge(row(500L), row(9_000L), cleared = true)
        assertEquals("a withdrawn claim has no stored stamp to inherit", 500L,
            cleared.catalogResolvedAt)
    }

    @Test
    fun withNoStoredRowTheIncomingStampStands() {
        val merged = merge(row(2_000L), null)
        assertEquals(2_000L, merged.catalogResolvedAt)
    }
}

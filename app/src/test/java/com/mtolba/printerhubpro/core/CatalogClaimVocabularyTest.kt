package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The app writes the catalog source note in two spellings, and the clear only ever acts on one of them. This pins the
 * vocabulary and the decision behind it, so neither is something a reader has to infer from a string comparison.
 */
class CatalogClaimVocabularyTest {

    private fun row(source: String, notes: String, modelName: String = "HP LaserJet Pro M404dn", score: Int = 92) =
        PrinterDevice(
            name = "Office",
            ip = "10.0.0.9",
            brandHint = "HP",
            modelHint = "HP LaserJet Pro M404dn",
            catalogModelName = modelName,
            catalogSource = source,
            compatibilityScore = score,
            compatibilityNotes = notes
        )

    private fun localRow() = row(
        "EXACT_MODEL",
        "Use IPP first, with RAW as fallback. | $LOCAL_CATALOG_SOURCE_NOTE | $EXACT_MODEL_TYPE_NOTE"
    )

    private fun onlineRow() = row(
        "EXACT_MODEL",
        "Official page matched | Catalog source: ONLINE | Catalog match type: EXACT_MODEL"
    )

    @Test fun aLocalClaimIsALocalClaim() {
        assertEquals(CatalogClaimKind.LOCAL, catalogClaimKind(localRow()))
        assertTrue(hasLocalCatalogClaims(localRow()))
    }

    @Test fun anOnlineClaimIsRecognisedAndIsNotALocalClaim() {
        assertEquals(CatalogClaimKind.ONLINE, catalogClaimKind(onlineRow()))
        assertFalse(hasLocalCatalogClaims(onlineRow()))
    }

    @Test fun aRowWithoutACatalogClaimIsNone() {
        assertEquals(CatalogClaimKind.NONE, catalogClaimKind(row("UNRESOLVED", "Use IPP first, with RAW as fallback.")))
        assertEquals(CatalogClaimKind.NONE, catalogClaimKind(row("EXACT_MODEL", "")))
        // The note without the label is not a claim: the label is what the rest of the app reads.
        assertEquals(CatalogClaimKind.NONE, catalogClaimKind(row("UNRESOLVED", LOCAL_CATALOG_SOURCE_NOTE)))
    }

    @Test fun thisPassLeavesAnOnlineClaimOnTheRow() {
        // The documented decision, not an oversight: an ONLINE claim can only be re-checked over the network and this
        // pass runs before that lookup, so withdrawing it here would drop a good claim whenever the printer is seen
        // offline and put it back on the next successful lookup.
        val online = onlineRow()
        val after = clearStaleLocalCatalogClaims(online, null)
        assertEquals(online.catalogModelName, after.catalogModelName)
        assertEquals(online.compatibilityScore, after.compatibilityScore)
        assertFalse(after.catalogClaimsCleared)
    }

    @Test fun theLocalClaimIsStillWithdrawn() {
        val after = clearStaleLocalCatalogClaims(localRow(), null)
        assertTrue(after.catalogModelName.isBlank())
        assertEquals(0, after.compatibilityScore)
        assertEquals(UNRESOLVED_SOURCE, after.catalogSource)
        assertTrue(after.catalogClaimsCleared)
    }
}

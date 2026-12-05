package com.mtolba.printerhubpro.core.catalog

import org.junit.Assert.*
import org.junit.Test

class CatalogConsistencyTest {
    private fun prof(colour: Boolean? = true, duplex: Boolean? = true, trays: List<String> = listOf("Upper", "Lower")): CatalogProfile {
        val (id, o) = CatalogTestSupport.profile("HP", "X", colour = colour, duplex = duplex, trays = trays)
        return CatalogProfile.fromShard(CatalogTestSupport.shardJson("HP", id to o), id)!!
    }

    @Test fun agreementIsConsistent() {
        val v = CatalogConsistency.check(prof(), LiveObservation(true, true, listOf("tray-1", "tray-2")))
        assertEquals(listOf("colour", "duplex", "trays"), (v as ConsistencyVerdict.Consistent).compared)
    }

    @Test fun colourDisagreementDropsTheProfile() {
        val v = CatalogConsistency.check(prof(colour = true), LiveObservation(false, null, null))
        assertEquals(listOf("colour"), (v as ConsistencyVerdict.Dropped).fields)
    }

    @Test fun duplexAndTrayCountDisagreementsAreAllReported() {
        val v = CatalogConsistency.check(prof(duplex = true), LiveObservation(null, false, listOf("tray-1", "tray-2", "tray-3")))
        assertEquals(listOf("duplex", "trays"), (v as ConsistencyVerdict.Dropped).fields)
    }

    @Test fun nothingComparableIsNotCheckedNeverConsistent() {
        assertEquals(ConsistencyVerdict.NotChecked, CatalogConsistency.check(prof(), LiveObservation(null, null, null)))
        assertEquals(ConsistencyVerdict.NotChecked, CatalogConsistency.check(prof(colour = null, duplex = null, trays = emptyList()), LiveObservation(true, true, listOf("a"))))
    }

    @Test fun autoAndManualFeedAreNotCountedAsTrays() {
        assertEquals(2, CatalogConsistency.physicalTrays(listOf("Auto", "Upper", "Lower", "Manual", "MultiPurpose")))
    }
}

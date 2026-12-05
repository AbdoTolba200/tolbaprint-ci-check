package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.core.catalog.CatalogIdentityInput
import com.mtolba.printerhubpro.core.catalog.CatalogProfile
import com.mtolba.printerhubpro.core.catalog.CatalogState
import com.mtolba.printerhubpro.core.catalog.CatalogLookup
import com.mtolba.printerhubpro.core.catalog.CatalogTestSupport
import com.mtolba.printerhubpro.core.catalog.CatalogTier
import com.mtolba.printerhubpro.core.catalog.ConsistencyVerdict
import com.mtolba.printerhubpro.model.CapabilityAvailability
import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.*
import org.junit.Test

/**
 * Rule 4: a catalog value must never display as if read from the printer. These tests pin that on the Kotlin side
 * of the bridge; catalog_profile_card_test.dart pins it on the screen.
 */
class CatalogBridgeShapesTest {
    private fun profile(): CatalogProfile {
        val (id, o) = CatalogTestSupport.profile("Epson", "XP-4100 Series")
        return CatalogProfile.fromShard(CatalogTestSupport.shardJson("Epson", id to o), id)!!
    }
    private val modelLookup = CatalogLookup(CatalogState.MODEL_PROFILE, profile(), CatalogTier.DEVICE_ID, ConsistencyVerdict.Consistent(listOf("colour")))

    @Test fun catalogValuesAreNeverLabelledAsReadFromTheDevice() {
        val p = CatalogBridgeShapes.payload(modelLookup)
        assertEquals("model_profile", p["state"])
        assertEquals(false, p["fromDevice"])
        assertEquals("OpenPrinting foomatic-db", p["source"])
        val fields = p["fields"] as List<*>
        assertTrue(fields.isNotEmpty())
        for (f in fields) {
            val m = f as Map<*, *>
            assertEquals("catalog", m["origin"])
            assertEquals(false, m["fromDevice"])
        }
        // Not one key of the payload speaks the derived-identity vocabulary ("what the device proved").
        assertFalse(p.keys.any { it in setOf("firmware", "multifunction", "deviceType", "isEmpty") })
    }

    @Test fun printerWithoutAUsableProfileGetsGenericAndNoValuesAtAll() {
        for (s in listOf(CatalogState.GENERIC_NO_CATALOG, CatalogState.GENERIC_NO_MATCH, CatalogState.GENERIC_AMBIGUOUS, CatalogState.GENERIC_DROPPED)) {
            val p = CatalogBridgeShapes.payload(CatalogLookup(s))
            assertEquals("generic", p["state"]); assertEquals(false, p["fromDevice"])
            assertTrue((p["fields"] as List<*>).isEmpty()); assertNull(p["source"]); assertEquals(false, p["trayMapAllowed"])
        }
    }

    @Test fun onlyWhatThePrinterReportedFeedsTheLookup() {
        // modelHintInferred and the catalog's own answer (catalogModelName) must not come back in as evidence.
        val printer = PrinterDevice(
            name = "x", ip = "10.0.0.2", modelHint = "XP-4100", brandHint = "Epson",
            modelHintInferred = "Some Web Page Model", catalogModelName = "Catalog Model", webTitle = "Web Title",
            endpointTxtRecords = "ty=Epson XP-4100 Series;product=(Epson XP-4100);usb_MFG=EPSON;usb_MDL=XP-4100 Series"
        )
        val inputs = CatalogBridgeShapes.inputsFrom(printer)
        val texts = inputs.map { it.model }
        assertTrue(texts.none { it.contains("Web Page") || it.contains("Catalog Model") || it.contains("Web Title") })
        assertTrue(inputs.any { it.tier == CatalogTier.DNS_SD_TXT && it.make == "EPSON" && it.model == "XP-4100 Series" })
        assertTrue(inputs.any { it.tier == CatalogTier.DNS_SD_TXT && it.model == "Epson XP-4100" })
        assertTrue(inputs.any { it.tier == CatalogTier.DEVICE_REPORTED_MODEL && it.model == "XP-4100" })
    }

    @Test fun capabilitiesCountOnlyWhenTheyWereActuallyRead() {
        val unread = PrinterDevice(name = "x", ip = "i", supportedColorModes = "COLOR", supportedDuplexModes = "DUPLEX_LONG",
            capabilityTruth = CapabilityAvailability.UNKNOWN.name)
        val o1 = CatalogBridgeShapes.observedFrom(unread)
        assertNull(o1.colour); assertNull(o1.duplex); assertNull(o1.trays)
        val read = unread.copy(capabilityTruth = CapabilityAvailability.AVAILABLE.name)
        val o2 = CatalogBridgeShapes.observedFrom(read)
        assertEquals(true, o2.colour); assertEquals(true, o2.duplex)
        val mono = read.copy(supportedColorModes = "AUTO,MONO", supportedDuplexModes = "SIMPLEX")
        val o3 = CatalogBridgeShapes.observedFrom(mono)
        assertEquals(false, o3.colour); assertEquals(false, o3.duplex)
    }
}

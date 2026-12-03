package com.mtolba.printerhubpro.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** §15.2: groups come from evidence, and two of the six are only ever the user's choice. */
class PrinterGroupsTest {

    @Test
    fun officeAndHomeAreNeverDerived() {
        val everything = PrinterGroupEvidence(
            connectionType = "شبكة",
            endpointServiceType = "_ipp._tcp",
            ippUrl = "http://10.0.0.5:631/ipp/print",
            webUrl = "http://10.0.0.5/",
            colorSupported = true,
            capabilitiesRead = true
        )
        val derived = PrinterGroups.derive(everything)
        assertFalse(PrinterGroup.OFFICE in derived)
        assertFalse(PrinterGroup.HOME in derived)
        assertEquals(listOf(PrinterGroup.NETWORK, PrinterGroup.COLOR), derived)
    }

    @Test
    fun aUsbPrinterIsFiledUnderUsbOnly() {
        val derived = PrinterGroups.derive(PrinterGroupEvidence(connectionType = "USB"))
        assertEquals(listOf(PrinterGroup.USB), derived)
    }

    @Test
    fun aNetworkPrinterIsRecognisedFromAnyNetworkSignal() {
        assertEquals(listOf(PrinterGroup.NETWORK), PrinterGroups.derive(PrinterGroupEvidence(connectionType = "شبكة")))
        assertEquals(listOf(PrinterGroup.NETWORK), PrinterGroups.derive(PrinterGroupEvidence(connectionType = "Wi-Fi Direct")))
        assertEquals(listOf(PrinterGroup.NETWORK), PrinterGroups.derive(PrinterGroupEvidence(endpointServiceType = "_ipps._tcp")))
        assertEquals(listOf(PrinterGroup.NETWORK), PrinterGroups.derive(PrinterGroupEvidence(ippUrl = "ipp://10.0.0.9/ipp/print")))
    }

    @Test
    fun aManualPrinterGetsNoTransportGroup() {
        assertTrue(PrinterGroups.derive(PrinterGroupEvidence(connectionType = "يدوي")).isEmpty())
        assertTrue(PrinterGroups.derive(PrinterGroupEvidence()).isEmpty())
    }

    @Test
    fun monochromeNeedsCapabilitiesThatWereActuallyRead() {
        assertEquals(
            listOf(PrinterGroup.MONOCHROME),
            PrinterGroups.derive(PrinterGroupEvidence(colorSupported = false, capabilitiesRead = true))
        )
        assertTrue(PrinterGroups.derive(PrinterGroupEvidence(colorSupported = false)).isEmpty())
        assertTrue(PrinterGroups.derive(PrinterGroupEvidence(colorSupported = null, capabilitiesRead = true)).isEmpty())
        assertEquals(listOf(PrinterGroup.COLOR), PrinterGroups.derive(PrinterGroupEvidence(colorSupported = true)))
    }

    @Test
    fun aPrinterCanBeInSeveralGroupsAtOnce() {
        val derived = PrinterGroups.derive(
            PrinterGroupEvidence(connectionType = "شبكة", colorSupported = true, capabilitiesRead = true)
        )
        assertEquals(listOf(PrinterGroup.NETWORK, PrinterGroup.COLOR), derived)
    }

    @Test
    fun theUsersAssignmentIsShownAsAssignedNotDerived() {
        val memberships = PrinterGroups.memberships(
            PrinterGroupEvidence(connectionType = "شبكة", userGroups = listOf("Office", "الطابق الثاني"))
        )
        assertEquals(listOf("network", "office", "الطابق الثاني"), memberships.map { it.key })
        assertEquals(listOf(true, false, false), memberships.map { it.derived })
        assertEquals("مكتب", memberships[1].label)
        assertEquals("الطابق الثاني", memberships[2].label)
    }

    @Test
    fun theUsersAssignmentDoesNotDuplicateADerivedGroup() {
        val memberships = PrinterGroups.memberships(
            PrinterGroupEvidence(connectionType = "شبكة", userGroups = listOf("Network", "network"))
        )
        assertEquals(1, memberships.size)
        assertEquals("network", memberships.single().key)
        assertTrue(memberships.single().derived)
    }

    @Test
    fun filteringByACustomGroupFindsThePrinter() {
        val inOffice = PrinterGroupEvidence(connectionType = "شبكة", userGroups = listOf("Office"))
        val atHome = PrinterGroupEvidence(connectionType = "USB", userGroups = listOf("home"))
        val all = listOf(inOffice, atHome)
        assertEquals(listOf(inOffice), PrinterGroups.filter(all, "office"))
        assertEquals(listOf(atHome), PrinterGroups.filter(all, "Home"))
        // "شبكة" is the network group, so the USB printer is not in it: a USB printer is not
        // filed as a network printer without network evidence.
        assertEquals(listOf(inOffice), PrinterGroups.filter(all, "شبكة"))
        assertEquals(listOf(atHome), PrinterGroups.filter(all, "USB"))
        assertTrue(PrinterGroups.filter(all, "   ").isEmpty())
    }

    @Test
    fun storedGroupsRoundTrip() {
        assertEquals(listOf("office", "الطابق الثاني"), PrinterGroups.parseStored(" Office , الطابق الثاني , office "))
        assertEquals("office,الطابق الثاني", PrinterGroups.serializeStored(listOf("Office", "الطابق الثاني", "office")))
        assertEquals("", PrinterGroups.serializeStored(emptyList()))
        assertTrue(PrinterGroups.parseStored("").isEmpty())
    }
}

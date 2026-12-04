package com.mtolba.printerhubpro.repo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 15.2, whole: Office, Home, Network, USB, Color, Monochrome, other custom groups. Not covered: any screen
 * for choosing a group (host work). One stored user group per printer; derived groups come on top.
 * Written, not compiled, not run.
 */
class Row15_2PrinterGroupsTest {
    private fun g(cat: String = "General", conn: String = "Manual", ch: String = "LAN", colors: String = "", net: Boolean = true) =
        PrinterGroups.groupsOf(cat, conn, ch, colors, net)

    @Test fun theSixNamedGroupsAndCustomOnesExist() {
        assertEquals(listOf("Office", "Home", "Network", "USB", "Color", "Monochrome"), PrinterGroups.named)
        assertEquals("Warehouse 2", PrinterGroups.normalizeUserGroup("  Warehouse   2 "))
    }

    @Test fun officeAndHomeAreUserGroupsWithCanonicalSpelling() {
        assertEquals("Office", PrinterGroups.normalizeUserGroup("office"))
        assertEquals("Home", PrinterGroups.normalizeUserGroup(" HOME "))
        assertEquals(listOf("Office", "Network"), g(cat = "Office"))
    }

    @Test fun networkAndUsbAreDerivedFromTheConnection() {
        assertEquals(listOf("Network"), g())
        assertEquals(listOf("USB"), g(conn = "USB", ch = "USB", net = false))
    }

    @Test fun colourGroupsComeOnlyFromReportedModes() {
        assertEquals(listOf("Network", "Color", "Monochrome"), g(colors = "Color,Monochrome"))
        assertEquals(listOf("Network", "Monochrome"), g(colors = "monochrome"))
        assertEquals(listOf("Network", "Color"), g(colors = "color"))
        assertEquals("nothing reported, nothing invented", listOf("Network"), g(colors = ""))
    }

    @Test fun derivedNamesCannotBeTypedInAsUserGroups() {
        for (n in listOf("Network", "usb", "COLOR", "Monochrome")) assertNull(n, PrinterGroups.normalizeUserGroup(n))
        assertNull(PrinterGroups.normalizeUserGroup("x".repeat(41)))
    }

    @Test fun blankAndDefaultsClearTheUserGroup() {
        for (n in listOf("", "  ", "General", "عام")) assertEquals(n, "", PrinterGroups.normalizeUserGroup(n))
        assertNull(PrinterGroups.userGroupOf("General"))
        assertNull(PrinterGroups.userGroupOf("عام"))
    }

    @Test fun customGroupShowsUpAfterTheFixedOnes() {
        val a = g(cat = "Lab", colors = "color")
        assertTrue(a.contains("Lab"))
        assertEquals("Lab", a.first())
    }
}

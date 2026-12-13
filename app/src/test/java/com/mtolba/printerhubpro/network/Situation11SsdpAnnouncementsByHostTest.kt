package com.mtolba.printerhubpro.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Situation 11 in the SSDP channel: one address, several announcements.
 *
 * What this witnesses: the channel no longer keeps the first answer per address and drops the rest
 * silently (it ended in distinctBy { it.ip }). A printer and its embedded scanner are one device, so
 * the fold prefers the announcement that describes a printer; when two announcements both describe
 * printers and carry different UUIDs there is nothing left to prefer, and the address is reported
 * instead of being decided. An announcement with no UUID is never called a second device: the same
 * asymmetry as the address merge - withdraw on evidence, never on silence.
 *
 * The fold is generic over the announcement type, so this file drives it with a three-field stand-in
 * rather than the bridge's class: the rule under test is the fold, and the call sites pass the two
 * real announcement types.
 */
class Situation11SsdpAnnouncementsByHostTest {

    private data class Answer(
        val host: String = "",
        val deviceType: String = "",
        val uniqueServiceName: String = ""
    )

    private fun fold(answers: List<Answer>): SsdpFold<Answer> = SsdpDiscovery.foldSsdpByHost(
        answers,
        host = { it.host },
        deviceType = { it.deviceType },
        uniqueServiceName = { it.uniqueServiceName }
    )

    @Test
    fun aPrinterAndItsEmbeddedScannerAreOneDevice() {
        val printer = Answer("192.168.1.50", "urn:schemas-upnp-org:device:Printer:1", "uuid:aaaa-1111::urn:schemas-upnp-org:device:Printer:1")
        val scanner = Answer("192.168.1.50", "urn:schemas-upnp-org:device:Scanner:1", "uuid:bbbb-2222::urn:schemas-upnp-org:device:Scanner:1")

        val folded = fold(listOf(printer, scanner))

        assertEquals("the address keeps one announcement", 1, folded.kept.size)
        assertEquals(
            "the printer-looking announcement is the one kept, because the scanner is part of the same device",
            printer,
            folded.kept["192.168.1.50"]
        )
        assertTrue("and nothing is reported: this is one device", folded.collisions.isEmpty())
    }

    @Test
    fun twoAnnouncementsThatBothDescribePrintersAreReported() {
        val first = Answer("192.168.1.50", "urn:schemas-upnp-org:device:Printer:1", "uuid:aaaa-1111::urn:schemas-upnp-org:device:Printer:1")
        val second = Answer("192.168.1.50", "urn:schemas-upnp-org:device:Printer:1", "uuid:cccc-3333::urn:schemas-upnp-org:device:Printer:1")

        val folded = fold(listOf(first, second))

        assertEquals(
            "the address is not decided: two printers with different UUIDs leave nothing to prefer",
            0,
            folded.kept.size
        )
        assertEquals(listOf("192.168.1.50"), folded.collisions)
    }

    @Test
    fun oneDeviceAnsweringTwiceForTwoSearchTargetsIsOneDevice() {
        val device = Answer("192.168.1.50", "urn:schemas-upnp-org:device:Printer:1", "uuid:aaaa-1111::urn:schemas-upnp-org:device:Printer:1")
        val service = Answer("192.168.1.50", "urn:schemas-upnp-org:device:Printer:1", "uuid:aaaa-1111::urn:schemas-upnp-org:service:PrintBasic:1")

        val folded = fold(listOf(device, service))

        assertEquals("one UUID is one device, however many search targets it answered", 1, folded.kept.size)
        assertTrue(folded.collisions.isEmpty())
    }

    @Test
    fun announcementsWithNoUuidAreNotASecondDevice() {
        val printer = Answer("192.168.1.50", "urn:schemas-upnp-org:device:Printer:1", "")
        val other = Answer("192.168.1.50", "urn:schemas-upnp-org:device:Printer:1", "")

        val folded = fold(listOf(printer, other))

        assertEquals("silence is not evidence: the address keeps its row", 1, folded.kept.size)
        assertTrue(folded.collisions.isEmpty())
    }

    @Test
    fun differentAddressesEachKeepTheirOwnAnswer() {
        val one = Answer("192.168.1.50", "urn:schemas-upnp-org:device:Printer:1", "uuid:aaaa-1111::urn:schemas-upnp-org:device:Printer:1")
        val two = Answer("192.168.1.51", "urn:schemas-upnp-org:device:Printer:1", "uuid:cccc-3333::urn:schemas-upnp-org:device:Printer:1")

        val folded = fold(listOf(one, two))

        assertEquals(2, folded.kept.size)
        assertTrue(folded.collisions.isEmpty())
    }

    @Test
    fun aBlankHostIsNeverAFoldKey() {
        val blank = Answer("", "urn:schemas-upnp-org:device:Printer:1", "uuid:aaaa-1111::urn:schemas-upnp-org:device:Printer:1")

        val folded = fold(listOf(blank, blank))

        assertTrue("two answers with no address are not one address answering twice", folded.kept.isEmpty())
        assertTrue(folded.collisions.isEmpty())
    }
}

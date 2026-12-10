package com.mtolba.printerhubpro.repo

import com.mtolba.printerhubpro.model.PrinterAddressUsability
import com.mtolba.printerhubpro.model.PrinterDevice
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The address guard where a print actually starts, and the two cases that pull in opposite directions.
 *
 * Before this change the check at the submit path was dead for the row it was written for: a Wi-Fi Direct
 * peer sits on `0.0.0.0` and holds its MAC in `connectionAddress`, which is never blank, so the three-clause
 * check never fired. The job then reached `fallbackSequence`, which resolves protocols from what the printer
 * reported - and a peer that was never asked reports nothing, so `supportedProtocolsOrdered()` is empty,
 * `fallbackSequence` returns an empty list, and the send failed there saying the printer had reported no
 * protocol. Nothing had ever been asked.
 *
 * So the refusal moves to where the answer is known, and it has to say the true thing: a device known only
 * by its MAC has no address to send to, which is different from a printer that reported no protocol.
 *
 * What this file proves: the rule's decision for both rows, the words of the refusal, and that the submit
 * path asks the rule instead of re-deriving it. What it does not prove: that a real submit was watched
 * refusing on a device. That needs an instrumented submit carrying a MAC-only peer.
 */
class RowWiFiDirectAddressGuardTest {

    private fun peer(connectionAddress: String, ip: String = "0.0.0.0") = PrinterDevice(
        id = "peer-1",
        name = "HP LaserJet M404",
        ip = ip,
        connectionAddress = connectionAddress,
        connectionType = "WIFI_DIRECT"
    )

    // (a) A peer holding only a MAC has nowhere to send: refused here, early, not later at a point that
    // blames the printer for a protocol it was never asked about.
    @Test
    fun aPeerKnownOnlyByItsMacIsRefusedAtTheGuard() {
        val onlyMac = peer("AA:BB:CC:DD:EE:FF")
        assertFalse("a MAC is an identifier, not an address to dial", PrinterAddressUsability.hasUsableAddress(onlyMac))
        val message = PrinterAddressUsability.refusalMessage(onlyMac)
        assertTrue("the refusal must name the MAC as the reason", message.contains("AA:BB:CC:DD:EE:FF"))
        assertTrue("the refusal must say there is no address", message.contains("no address to send to"))
        assertFalse(
            "the refusal must not blame a protocol the printer was never asked about",
            message.contains("reported no protocol")
        )
    }

    // (b) The case that protects the print the person asked for: a peer that does have a dialable address is
    // not refused, whatever else it holds, so its send reaches fallbackSequence.
    @Test
    fun aPeerWithADialableAddressIsNotRefusedAndItsSendCanReachTheFallbackSequence() {
        val dialable = peer(connectionAddress = "192.168.49.1", ip = "0.0.0.0")
        assertTrue(
            "a peer the group gave a real address to has somewhere to send",
            PrinterAddressUsability.hasUsableAddress(dialable)
        )
        // The same row with the address in `ip` rather than in connectionAddress, which is how a discovered
        // host looks: neither field alone decides it.
        assertTrue(PrinterAddressUsability.hasUsableAddress(peer(connectionAddress = "", ip = "10.0.0.7")))
        // And a row with a real protocol endpoint needs no address at all (USB, Bluetooth).
        assertTrue(
            PrinterAddressUsability.hasUsableAddress(
                PrinterDevice(id = "usb-1", name = "USB printer", ip = "0.0.0.0", connectionType = "USB")
            )
        )
    }

    @Test
    fun aRowWithNothingAtAllIsRefusedWithItsOwnWordsNotTheMacOne() {
        val nothing = peer(connectionAddress = "", ip = "0.0.0.0")
        assertFalse(PrinterAddressUsability.hasUsableAddress(nothing))
        val message = PrinterAddressUsability.refusalMessage(nothing)
        assertTrue(message.contains("no address to send to"))
        assertFalse("there is no MAC to name here", message.contains("MAC address ("))
    }

    // The wiring: the submit path asks the rule rather than re-deriving a check of its own, which is what
    // made the old guard dead. Read from the host source the way DocumentPlanReviewTest reads it, because
    // the alternative is an Android stack this tree does not stand up in a unit test.
    @Test
    fun theSubmitPathAsksTheAddressRuleAndNoLongerCarriesItsOwnCopy() {
        val root = if (File("src/main").isDirectory) File("..") else File(".")
        val repository = File(root, "app/src/main/java/com/mtolba/printerhubpro/repo/PrinterRepository.kt").readText()
        assertTrue(
            "the submit path must ask PrinterAddressUsability",
            repository.contains("PrinterAddressUsability.hasUsableAddress(printer)")
        )
        assertFalse(
            "the dead three-clause check must be gone, or the guard is dead twice over",
            repository.contains("printer.connectionAddress.isBlank()")
        )
        assertTrue(
            "the refusal must come from the rule, so its words are the row's own",
            repository.contains("PrinterAddressUsability.refusalMessage(printer)")
        )
        val printText = repository.substringAfter("suspend fun printText(")
        val guardAt = printText.indexOf("PrinterAddressUsability.hasUsableAddress(printer)")
        val fallbackAt = printText.indexOf("fallbackSequence(")
        assertTrue("the guard must exist inside the submit path", guardAt >= 0)
        assertTrue(
            "the address guard must run before anything is sent",
            fallbackAt > 0 && guardAt < fallbackAt
        )
    }

    // The test-page path used to refuse on "no protocol endpoint" alone, which is the same defect in the
    // other direction: a peer whose group gave it a real address has somewhere to send and was refused
    // anyway. It asks the same rule now, and the row it used to refuse is the one this test names.
    @Test
    fun theTestPagePathAsksTheSameRuleAndNoLongerRefusesADialablePeer() {
        val peerWithAddress = peer(connectionAddress = "192.168.49.1", ip = "0.0.0.0")
        assertTrue(
            "the row the old test-print check refused is one the rule allows",
            PrinterAddressUsability.hasUsableAddress(peerWithAddress)
        )
        assertFalse(
            "and a row with nothing dialable is still refused there",
            PrinterAddressUsability.hasUsableAddress(peer(connectionAddress = "AA:BB:CC:DD:EE:FF"))
        )
        val root = if (File("src/main").isDirectory) File("..") else File(".")
        val repository = File(root, "app/src/main/java/com/mtolba/printerhubpro/repo/PrinterRepository.kt").readText()
        val testPage = repository.substringAfter("suspend fun printTestPage(")
        assertTrue(
            "the test-page path must ask PrinterAddressUsability too, or the wrong refusal just moves down",
            testPage.contains("PrinterAddressUsability.hasUsableAddress(printer)")
        )
        assertFalse(
            "and it must not carry its own hasRealEndpoint copy",
            testPage.substringBefore("val payload").contains("val hasRealEndpoint")
        )
    }
}

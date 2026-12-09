package com.mtolba.printerhubpro.network

import com.mtolba.printerhubpro.repo.PrinterSaveValidation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §3.2 / I-1: the address a discovery notice carries is an address the save path refuses.
 *
 * A channel that found nothing reports a notice row instead of nothing at all, and that row
 * has to look like a device to travel through the pipeline (`AndroidDiscoveryTools.discoveryNotice`
 * builds a full `PrinterDevice`). Its address comes from `pseudoIpFor`, which is why the save
 * gate knows the `10.255.` prefix at all (`PrinterSaveValidation.PSEUDO_IP_PREFIX`). The two
 * halves live in different files, and until now only the gate's half was tested: `isPseudoIp`
 * was checked against hand-written strings ("10.255.1.2") that the generator was never asked
 * to produce. Change the generator's prefix and every one of those tests still passes while
 * every notice in the app becomes a saveable printer.
 *
 * What this file does not cover: `mergeByIdentity` and `verdictRank`. Both read the §51 band
 * through `DiscoveryFingerprint.bandOf`, which is a JNI call, so neither can be witnessed in a
 * JVM run: `mergeByIdentity` wraps its whole body in `runCatching`, the engine's absence throws
 * inside it, and the row is kept unmerged - a JVM test of the merge would be asserting that
 * degraded path. The identity merge itself is `DiscoveryIdentityMerge` and is witnessed by
 * `DiscoveryIdentityMergeTest`, where the engine-backed cases are skipped by `EngineRequiredRule`
 * when libprinter_core is absent.
 */
class Row3_2PseudoAddressTest {

    private data class Notice(val channel: String, val title: String)

    /**
     * The (channel, title) pairs `AndroidDiscoveryTools` actually passes to `discoveryNotice`:
     * the crash notice every channel reports through `safeDiscover` (AndroidDiscoveryTools.kt:131),
     * Wi-Fi Direct without permissions (:149), the Bluetooth failure notice (:297), and the two
     * USB notices (:344, :396).
     */
    private val noticesTheAppEmits = listOf(
        Notice("LAN", "LAN discovery notice"),
        Notice("MDNS", "MDNS discovery notice"),
        Notice("SSDP", "SSDP discovery notice"),
        Notice("WIFI_DIRECT", "Wi-Fi Direct requires permissions"),
        Notice("BLUETOOTH", "Bluetooth discovery notice"),
        Notice("NFC", "NFC discovery notice"),
        Notice("USB", "USB host ready"),
        Notice("USB", "USB device attached")
    )

    /**
     * Two titles whose seed lands on the edges of the octet range: `"notice-LAN-range high"`
     * hashes to a multiple of 250 (so the last octet is the smallest it can be) and
     * `"notice-LAN-row edge"` hashes into the top of the third octet's window. They are not
     * production strings; they exist so the range is not asserted on easy values only.
     */
    private val edgeTitles = listOf(Notice("LAN", "range high"), Notice("LAN", "row edge"))

    private fun notice(case: Notice) =
        AndroidDiscoveryTools.discoveryNotice(case.channel, case.title, "no printer answered")

    @Test
    fun everyNoticeAddressIsOneTheSavePathRefuses() {
        noticesTheAppEmits.forEach { case ->
            val ip = notice(case).ip
            assertTrue(
                "${case.channel}/\"${case.title}\" carries $ip, which the save gate does not read as a pseudo address",
                PrinterSaveValidation.isPseudoIp(ip)
            )
        }
    }

    @Test
    fun aNoticeAddressIsRefusedEvenWhenTheRowIsNotMarkedAsANotice() {
        val notice = notice(Notice("LAN", "LAN discovery notice"))
        // The category check is the save gate's first gate, so strip it. What is left is an
        // ordinary-looking LAN row at an address no host answers on: if the address alone did
        // not refuse it, a notice that lost its category would be persisted as a printer.
        val relabelled = notice.copy(category = "Discovered", connectionType = "LAN")
        val verdict = PrinterSaveValidation.validate(relabelled)
        assertFalse(
            "${relabelled.ip} was accepted for saving (${verdict.reason})",
            verdict.allowed
        )
        assertTrue(
            "the refusal must name the pseudo prefix, not something else: ${verdict.reason}",
            verdict.reason.contains(PrinterSaveValidation.PSEUDO_IP_PREFIX)
        )
    }

    @Test
    fun twoNoticesNeverShareAnAddress() {
        // mergeByIdentity keys a candidate on its address (AndroidDiscoveryTools.kt:420-424), so
        // two notices at one address collapse into a single row and one channel's notice is lost.
        val addresses = noticesTheAppEmits.associate { case ->
            "${case.channel}/${case.title}" to notice(case).ip
        }
        val duplicates = addresses.entries.groupBy({ it.value }, { it.key })
            .filterValues { it.size > 1 }
        assertEquals("two notices resolved to one address: $duplicates", emptyMap<String, List<String>>(), duplicates)
    }

    @Test
    fun theSameNoticeGetsTheSameAddressOnEveryScan() {
        // The address is what a rescan compares against; if it moved, the same notice would
        // arrive as a second row every time the user scanned.
        noticesTheAppEmits.forEach { case ->
            assertEquals(notice(case).ip, notice(case).ip)
        }
    }

    @Test
    fun theAddressStaysInsideTheRangeTheSavePathDocuments() {
        val shape = Regex("""^10\.255\.(\d{1,3})\.(\d{1,3})$""")
        (noticesTheAppEmits + edgeTitles).forEach { case ->
            val ip = notice(case).ip
            val match = shape.matchEntire(ip)
                ?: throw AssertionError("${case.channel}/\"${case.title}\" produced $ip, which is not 10.255.a.b")
            val third = match.groupValues[1].toInt()
            val last = match.groupValues[2].toInt()
            // PrinterSaveValidation documents 1..250 for both octets; a 0 would be a network
            // address and a 251+ would leave the range the gate's comment promises.
            assertTrue("$ip: third octet $third is outside 1..250", third in 1..250)
            assertTrue("$ip: last octet $last is outside 1..250", last in 1..250)
        }
        // The two edge cases pinned by value: if the seed format changes on purpose these move,
        // and if the +1 on either octet is dropped they stay put and the range assert above fails.
        assertEquals("10.255.71.1", notice(Notice("LAN", "range high")).ip)
        assertEquals("10.255.250.93", notice(Notice("LAN", "row edge")).ip)
    }
}

package com.mtolba.printerhubpro.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Row 51.18: «يُسمح فقط بالاستعلامات التي لا تُنتج طباعة: قراءة خصائص IPP، وقراءة SNMP، وطلبات HTTP
 * للقراءة، وقراءة الشهادة.» - only queries that produce no printing are allowed: IPP property reads,
 * SNMP reads, HTTP read requests and certificate reads.
 *
 * Row51_18ReadOnlyProbesOnlyTest proves the allow-list says yes to the three kinds Kotlin sends - HTTP
 * reads, TLS certificate reads and PJL reads - and no to printing ones. The other two kinds the row names,
 * IPP property reads and SNMP reads, are built and written by the engine, and their allow-list lives in
 * native/printer_core/src/probe_guard.rs. What this test cannot show is that the Kotlin probes go through
 * the guard: a guard that is correct and never called refuses nothing. This test is that half, for the
 * Kotlin send sites.
 *
 * Which test covers which of the four kinds:
 *  - IPP property reads and SNMP reads are sent from the engine, not from Kotlin
 *    (native/printer_core/src/discovery/protocol_detector.rs), and their bytes are asserted there:
 *    ipp_probe_body_is_wellformed_get_printer_attributes, ipp_post_framing_declares_exact_body_length,
 *    ipp_probe_gating_requires_http_evidence_or_ipp_port, raw_detection_is_passive_only.
 *  - HTTP read requests are built in PrinterNetworkTools.kt and certificate reads in TlsIdentityReader.kt,
 *    both through ProbeRunner, which asks the guard before the block runs.
 * So this closes the Kotlin half of the row, not the row. Two languages each proving their own half is
 * not one test that proves the probe set; a single test cannot span both.
 *
 * The scan below assumes a ProbeRequest is built and handed to the guard or the runner on one line,
 * which is how all five sites are written today. A construction split across lines would slip past the
 * count - if that ever happens, extend the scan rather than deleting it.
 *
 * Mutations that must turn this red: add a ProbeRequest construction in main that calls its reader
 * directly instead of going through ProbeRunner.run or DiscoveryProbeGuard.check; build an IPP or SNMP
 * probe in Kotlin; change what PjlIdentityReader.requestBytes() writes.
 */
class Row51_18EveryProbeGoesThroughTheGuardTest {

    private val mainRoot: File = listOf("app/src/main/java", "src/main/java")
        .map(::File).firstOrNull { it.isDirectory }
        ?: throw AssertionError("cannot find the main sources from ${File(".").absolutePath}")

    /** file name -> how many ProbeRequest sites it holds. */
    private val expected = mapOf(
        // Two sites in PrinterNetworkTools: the discovery scan's page read, and the page probe's transport,
        // which sends the same GET on behalf of a Wi-Fi Direct peer. Both are handed to ProbeRunner on the
        // line that builds them, which is what the loop below checks.
        "PrinterNetworkTools.kt" to 2,
        "TlsIdentityReader.kt" to 1,
        "PjlIdentityReader.kt" to 2
    )

    private fun sitesIn(file: File): List<Pair<Int, String>> =
        file.readLines().withIndex()
            .filter { (_, line) -> "ProbeRequest(" in line && "class ProbeRequest(" !in line }
            .map { (i, line) -> (i + 1) to line }

    @Test
    fun everyProbeRequestBuiltInMainIsHandedToTheGuardOrTheRunner() {
        var total = 0
        for ((name, count) in expected) {
            val file = mainRoot.walkTopDown().firstOrNull { it.isFile && it.name == name }
                ?: throw AssertionError("$name is gone from $mainRoot")
            val sites = sitesIn(file)
            assertEquals("$name builds $count probes", count, sites.size)
            for ((lineNo, line) in sites) {
                assertTrue(
                    "$name:$lineNo builds a ProbeRequest that is not handed to ProbeRunner.run or DiscoveryProbeGuard.check: $line",
                    "runner.run(" in line || "probeRunner.run(" in line || "DiscoveryProbeGuard.check(" in line
                )
            }
            total += sites.size
        }
        assertEquals("five probe sites in main", 5, total)
    }

    @Test
    fun noOtherFileInMainBuildsAProbeRequest() {
        val found = mainRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" && sitesIn(it).isNotEmpty() }
            .map { it.name }
            .toSet()
        assertEquals("a new probe site appeared outside the guarded list", expected.keys, found)
    }

    @Test
    fun ippAndSnmpProbesAreNotBuiltInKotlin() {
        // The row names four kinds. Two of them belong to the engine; if one appears here, the Kotlin
        // half has grown and this test's header is no longer telling the truth about what it covers.
        for (kind in listOf("IPP_GET_PRINTER_ATTRIBUTES", "SNMP_READ")) {
            val inKotlin = mainRoot.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .filter { f -> sitesIn(f).any { (_, line) -> "ProbeKind.$kind" in line } }
                .map { it.name }
                .toList()
            assertTrue("$kind is built in Kotlin ($inKotlin); the engine's half is no longer the engine's", inKotlin.isEmpty())
        }
    }

    @Test
    fun thePjlProbeTheAppReallySendsIsOneReadAndCarriesNoDocument() {
        val bytes = PjlIdentityReader.requestBytes()
        assertEquals(
            "UEL, one INFO ID line, UEL - nothing else",
            "\u001B%-12345X@PJL INFO ID\r\n\u001B%-12345X",
            String(bytes, Charsets.US_ASCII)
        )
        assertEquals(ProbeVerdict.Allowed, DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.PJL_READ, bytes)))
    }

    @Test
    fun aDocumentAppendedToTheRealProbeBytesIsRefused() {
        val withDoc = PjlIdentityReader.requestBytes() + "%PDF-1.4\n".toByteArray(Charsets.US_ASCII)
        val verdict = DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.PJL_READ, withDoc))
        // The refusal names bytes, not a command, and that is the right order: the guard strips the UEL from
        // both ends first, the appended document sits after the trailing UEL, so stripping stops there and the
        // ESC byte in what remains trips the non-text check before any line of it is parsed. A guard that named
        // a command here would have had to read bytes it had already decided are not text.
        assertEquals("PJL_NON_TEXT_BYTES", (verdict as ProbeVerdict.Refused).code)
    }
}

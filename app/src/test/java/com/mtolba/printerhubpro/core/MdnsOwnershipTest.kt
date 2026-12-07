package com.mtolba.printerhubpro.core

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * The owner's rule for mDNS, enforced: NsdManager stays in Kotlin because it is Android's; every
 * decision about what it reports is in `native/printer_core/src/discovery/mdns.rs`.
 *
 * A source scan, because the behaviour is asserted in Rust (`tests/mdns_wire.rs`) and a Kotlin
 * behavioural test would only prove the bridge parses JSON. It fails if the dedupe, the merge,
 * the ordering or the interpretation comes back into the Kotlin files, or if the dead second
 * mDNS path in PrinterNetworkTools returns.
 *
 * Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green), the applier's job, which shows this class
 * passing.
 */
class MdnsOwnershipTest {


    @get:Rule
    val engineRequired = com.mtolba.printerhubpro.testing.EngineRequiredRule()
    private fun source(relative: String): String {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).firstOrNull { it.isDirectory }
        assertNotNull("guard must find the Kotlin sources from ${File(".").absolutePath}", root)
        val file = File(root, "com/mtolba/printerhubpro/$relative")
        assertTrue("missing ${file.path}", file.isFile)
        return file.readText()
    }

    /** Catches decision code returning to the two Kotlin mDNS files. */
    @Test
    fun theKotlinMdnsFilesDecideNothing() {
        val forbidden = listOf(
            "normalizeServiceType", "mergeByServiceName", "protocolFlagsFor", "protocolGuessFor",
            "endpointPathFor", "txtRecordsJson", "typePriority", "PRINT_SERVICE_TYPES",
            "INFORMATIONAL_SERVICE_TYPES", "ConcurrentLinkedQueue", "newKeySet", "groupBy", "sortedBy",
            "RESOLVE_ATTEMPT_MS", "coerceIn"
        )
        listOf("core/MdnsDiscovery.kt", "core/MdnsParsing.kt").forEach { name ->
            val text = source(name)
            forbidden.forEach { token -> assertFalse("$name must not contain $token", text.contains(token)) }
        }
    }

    /** Catches the listeners being detached from the engine: each announcement must be offered to it. */
    @Test
    fun theNsdBridgeAsksTheEngineAboutEveryAnnouncementAndResolve() {
        val text = source("core/MdnsDiscovery.kt")
        listOf("RustNetBridge.mdnsPlan(", "RustNetBridge.mdnsBegin()", "RustNetBridge.mdnsOffer(",
            "RustNetBridge.mdnsResolved(")
            .forEach { call -> assertTrue("MdnsDiscovery must call $call", text.contains(call)) }
        // The runId mdnsBegin hands back must be the one the resolve and the finish are given: a
        // resolve asked of one run and services read from another would be a silent mismatch.
        val runId = Regex("""val\s+(\w+)\s*=\s*RustNetBridge\.mdnsBegin\(\)""")
            .find(text)?.groupValues?.get(1)
        assertNotNull("MdnsDiscovery must keep the runId mdnsBegin returned", runId)
        assertTrue(
            "the resolve must be given that same runId",
            text.contains("RustNetBridge.mdnsNextToResolve($runId)")
        )
        assertTrue(
            "the finish must be given that same runId",
            text.contains("RustNetBridge.mdnsFinish($runId)")
        )
    }

    /** Catches the empty-stub mDNS path (and the hint pipeline behind it) coming back. */
    @Test
    fun thereIsOnlyOneMdnsPath() {
        val text = source("network/PrinterNetworkTools.kt")
        listOf("discoverMdns", "MdnsServiceResult", "enrichWithMdns", "createMdnsCandidate",
            "parseMdnsProtocolGuess", "extractMdnsPath", "buildMdnsQuery", "mdnsHint")
            .forEach { token -> assertFalse("PrinterNetworkTools must not contain $token", text.contains(token)) }
    }

    /**
     * Catches the channel failure being swallowed again: discoverMdns must rethrow
     * DiscoveryChannelUnavailable before its catch-all, and SSDP must require the engine, so the
     * chain's safeDiscover shows a notice instead of an empty list.
     */
    @Test
    fun aChannelThatCouldNotRunReachesTheDiscoveryNoticeInsteadOfAnEmptyList() {
        val mdns = source("core/MdnsDiscovery.kt")
        val rethrow = mdns.indexOf("catch (error: DiscoveryChannelUnavailable)")
        val catchAll = mdns.indexOf("catch (error: Throwable)")
        assertTrue("mDNS must rethrow DiscoveryChannelUnavailable", rethrow in 0 until catchAll)
        val ssdp = source("network/SsdpDiscovery.kt")
        val require = ssdp.indexOf("RustNetBridge.requireEngine(\"SSDP\")")
        val tryBlock = ssdp.indexOf("try {", require.coerceAtLeast(0))
        assertTrue("SSDP must require the engine before its try block", require >= 0 && require < tryBlock)
    }
}

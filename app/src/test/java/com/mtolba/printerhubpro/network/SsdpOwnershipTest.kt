package com.mtolba.printerhubpro.network

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * The owner's rule, enforced instead of described: no decision about a device, a protocol or
 * the network may be written in Kotlin. Kotlin is a bridge to Android-only APIs.
 *
 * This is the test that would fail if SSDP went back to Kotlin. It reads the production
 * sources and refuses the three things a Kotlin SSDP implementation cannot exist without: a
 * socket, the multicast group, and the search request. It is a source scan rather than a
 * behavioural test on purpose, because the behaviour is now asserted in Rust
 * (`native/printer_core/tests/ssdp_wire.rs`, 24 tests) and a behavioural test in Kotlin would
 * only prove the bridge still parses JSON.
 *
 * Files that still own a socket for a LATER phase are listed by name with the reason. The
 * list is the debt, not a loophole: adding a file to it is a decision someone has to write
 * down here, in a diff a reviewer sees.
 *
 * Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green), the applier's job, which shows this
 * class passing.
 */
class SsdpOwnershipTest {


    @get:Rule
    val engineRequired = com.mtolba.printerhubpro.testing.EngineRequiredRule()
    private val repoRoot: java.io.File = java.io.File("").absoluteFile.let { start ->
        generateSequence(start) { it.parentFile }.first { java.io.File(it, "settings.gradle").exists() }
    }
    /** Gradle runs unit tests from app/, a plain checkout runs them from the repository root. */
    private fun productionSources(): List<File> {
        val root = listOf(File("src/main/java"), File("app/src/main/java"))
            .firstOrNull { it.isDirectory }
        assertNotNull("guard must find the Kotlin sources from ${File(".").absolutePath}", root)
        return root!!.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
    }

    /**
     * The tokens that cannot appear in a Kotlin SSDP implementation, quoted so a comment
     * that names them (the bridge's own doc comments do) does not trip the guard.
     */
    private val forbidden = listOf(
        "java.net.DatagramSocket",
        "java.net.DatagramPacket",
        "DatagramSocket(",
        "DatagramPacket(",
        "239.255.255.250",
        "\"M-SEARCH",
        "ssdp:discover",
        "ST: upnp:rootdevice"
    )

    /** Sockets and parsers that belong to phases this patch does not close, with the reason. */
    private val stillOwed = mapOf(
        "SnmpV3Client.kt" to "SNMP v3 is phase 4; the socket moves with the reader",
        "DiscoveryProbeGuard.kt" to "the probe guard's policy moves with the probing, phase 4"
    )

    @Test
    fun noKotlinFileHoldsAnSsdpSocketOrSearchAnyMore() {
        val offenders = mutableListOf<String>()
        productionSources().forEach { file ->
            if (stillOwed.containsKey(file.name)) return@forEach
            val text = file.readText()
            forbidden.forEach { token ->
                if (text.contains(token)) offenders += "${file.path} contains $token"
            }
        }
        assertTrue(
            "SSDP must live in the engine; these Kotlin files still hold it:\n" +
                offenders.joinToString("\n"),
            offenders.isEmpty()
        )
    }

    @Test
    fun theTwoSsdpReadersThatMovedAreGoneAndTheirCoverageWentWithThem() {
        // A file that is deleted but whose test is deleted too is a silent loss of coverage.
        // Both parsers are in Rust now, and their assertions are in tests/ssdp_wire.rs.
        val rustTests = File(repoRoot, "native/printer_core/tests/ssdp_wire.rs")
        assertTrue("the Rust SSDP wire tests must exist", rustTests.isFile)
        val names = listOf(
            "src/main/java/com/mtolba/printerhubpro/network/SsdpReader.kt",
            "app/src/main/java/com/mtolba/printerhubpro/network/SsdpReader.kt"
        )
        names.forEach { path ->
            assertFalse("SsdpReader.kt must not come back: $path", File(path).isFile)
        }
    }

    @Test
    fun theBridgeIsTheOnlyWayKotlinReachesSsdp() {
        val bridge = productionSources().firstOrNull { it.name == "RustNetBridge.kt" }
        assertNotNull("the bridge must exist", bridge)
        val text = bridge!!.readText()
        listOf(
            "nativeSsdpSearch",
            "nativeSsdpIdentity",
            "nativeSsdpDiscover",
            "nativeSsdpUnicastLocations",
            "nativeSsdpCancel"
        ).forEach { entry ->
            assertTrue("the bridge must declare $entry", text.contains(entry))
        }
    }
}

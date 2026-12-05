package com.mtolba.printerhubpro.nativecore

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The guard for doc 08 / doc 12 step 4.
 *
 * It reads source on purpose. The adoption rule used to be inlined in four places, and a
 * selector-only suite stays green while one call site quietly goes back to the old
 * comparison - which is exactly how this rule came to exist in four copies. So this test
 * scans the call sites and names the file and line it found, and a failure says where the
 * old rule came back rather than only that it did.
 *
 * If a site ever needs a legitimate mention of the printer-related flag, that is a signal to
 * move the mention into [PrinterAdoption] rather than to loosen this list.
 */
class PrinterAdoptionSourceGuardTest {
    /** The three call sites that used to carry their own copy of the rule. */
    private val callSites = listOf(
        "src/main/java/com/mtolba/printerhubpro/repo/PrinterRepository.kt",
        "src/main/java/com/mtolba/printerhubpro/network/PrinterNetworkTools.kt",
        "src/main/java/com/mtolba/printerhubpro/flutter/ProbeHostAddressSupport.kt"
    )

    /** The call sites plus the selector itself: none of them may read a confidence number. */
    private val scanned = callSites + "src/main/java/com/mtolba/printerhubpro/nativecore/PrinterAdoption.kt"

    /**
     * Anything that means "decide adoption from something other than the Rust verdict".
     *
     * Deliberately narrow: these are large files that sort and pick for unrelated features, so
     * a bare `minByOrNull` would fail on code this rule has nothing to do with. What may never
     * appear again is a pick *by confidence*, or a read of the printer-related flag.
     */
    private val forbidden = listOf(
        "confidence >= 60",
        "confidence>=60",
        "maxByOrNull { it.confidence }",
        "minByOrNull { it.confidence }",
        ".isPrinterRelated"
    )

    @Test
    fun noCallSiteDecidesAdoptionFromConfidenceOrPrinterRelatedness() {
        val found = mutableListOf<String>()
        for (site in scanned) {
            val file = resolve(site)
            file.readLines().forEachIndexed { index, line ->
                for (needle in forbidden) {
                    if (line.contains(needle)) {
                        found += "${site}:${index + 1}: $needle"
                    }
                }
            }
        }
        assertTrue(
            "the old adoption rule is back at:\n" + found.joinToString("\n"),
            found.isEmpty()
        )
    }

    @Test
    fun everyCallSiteGoesThroughTheOneSharedSelector() {
        val missing = callSites
            .filter { site -> !resolve(site).readText().contains("PrinterAdoption.adopted(") }
        assertTrue(
            "these sites no longer adopt through PrinterAdoption.adopted:\n" + missing.joinToString("\n"),
            missing.isEmpty()
        )
    }

    private fun resolve(site: String): File {
        val root = moduleRoot()
        val file = File(root, site)
        assertTrue("$site is missing under ${root.absolutePath}", file.isFile)
        return file
    }

    /**
     * The module directory, from wherever the test happens to be run: the app module itself,
     * the repository root, or a few levels above either.
     */
    private fun moduleRoot(): File {
        val start = File(System.getProperty("user.dir") ?: ".").absoluteFile
        val probe = callSites.first()
        val bases = generateSequence(start as File?) { it?.parentFile }.take(5)
        for (base in bases) {
            for (candidate in listOf(base, File(base, "app"))) {
                if (File(candidate, probe).isFile) return candidate
            }
        }
        throw AssertionError("could not find $probe from ${start.absolutePath}")
    }
}

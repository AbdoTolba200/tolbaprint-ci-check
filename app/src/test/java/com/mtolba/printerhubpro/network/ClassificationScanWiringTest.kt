package com.mtolba.printerhubpro.network

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Doc 12 step 3: the sweep's probe fan-out has to run inside the classification scan.
 *
 * ClassificationScanScopeTest proves the helper keeps a scan open across its body. Nothing proved that
 * the production call site actually puts the probes inside that body - and the wiring arrived once
 * already without anything noticing, which means nothing would notice if it left.
 *
 * What this would catch: the probe fan-out being moved back out of withinClassificationScan, which
 * drops every answer the probe decoded and classifies each device on its port connection alone. There
 * is no behaviour test that can see this, because the difference is only observable inside a running
 * sweep against a real device: a Kotlin unit test cannot open the Rust registry.
 *
 * It reads the source rather than the compiled class on purpose, the same shape FrozenLaneHoldTest and
 * FrameworkPrintPathReachTest use for guards that cannot be seen at runtime. If the call site is ever
 * restructured the assertion fails and the test has to be re-read rather than re-tuned: the thing it
 * checks is that there is exactly one withinClassificationScan call site and that the probe call is
 * inside it.
 */
class ClassificationScanWiringTest {

    /** Same two-path lookup FrozenLaneHoldTest uses: the test may run from the module or the repo root. */
    private fun sourceFile(): File =
        listOf(
            "app/src/main/java/com/mtolba/printerhubpro/network/PrinterNetworkTools.kt",
            "src/main/java/com/mtolba/printerhubpro/network/PrinterNetworkTools.kt"
        ).map(::File).firstOrNull { it.isFile }
            ?: throw AssertionError(
                "PrinterNetworkTools.kt not found from ${File(".").absolutePath}"
            )

    /** The text between the brace that opens at [openIndex] and its matching close brace. */
    private fun blockAt(source: String, openIndex: Int): String {
        var depth = 0
        for (i in openIndex until source.length) {
            when (source[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return source.substring(openIndex, i + 1)
                }
            }
        }
        throw AssertionError("unbalanced braces from index $openIndex")
    }

    /** Index of the '{' that opens the body of the function declared at [start]. */
    private fun bodyBraceAfter(source: String, start: Int, markerLength: Int): Int {
        var i = start + markerLength
        var parens = 1 // the marker ends inside the parameter list
        while (i < source.length && parens > 0) {
            when (source[i]) {
                '(' -> parens++
                ')' -> parens--
            }
            i++
        }
        // A double-quoted needle, not a char literal: the structure checker reads a bare '{' char
        // literal as an open brace and reports the file as unbalanced.
        val open = source.indexOf("{", i)
        if (open < 0) throw AssertionError("no body brace after the helper declaration")
        return open
    }

    @Test
    fun the_probe_fan_out_runs_inside_the_classification_scan() {
        val source = sourceFile().readText()
        val marker = "withinClassificationScan {"
        assertEquals(
            "there must be exactly one withinClassificationScan call site in the sweep",
            1,
            Regex(Regex.escape(marker)).findAll(source).count()
        )
        val open = source.indexOf(marker) + marker.length - 1
        val block = blockAt(source, open)
        assertTrue(
            "the probe fan-out must be inside withinClassificationScan, or every answer the probe " +
                "decoded is dropped and each device is classified on its port connection alone",
            block.contains("probe(")
        )
    }

    @Test
    fun the_scan_helper_opens_and_closes_the_engine_scan() {
        val source = sourceFile().readText()
        val marker = "internal suspend fun <T> withinClassificationScan("
        val start = source.indexOf(marker)
        assertTrue("the helper must still exist", start >= 0)
        // The bridge calls live in the helper's default arguments, so the assertion covers the whole
        // declaration: from the name, past the parameter list, through the body. It stops at the body's
        // closing brace, so a bridge call elsewhere in the file cannot satisfy it.
        val bodyOpen = bodyBraceAfter(source, start, marker.length)
        val declaration = source.substring(start, bodyOpen + blockAt(source, bodyOpen).length)
        assertTrue(
            "the helper must open the engine scan through the bridge",
            declaration.contains("RustNetBridge.fingerprintAnswersBegin()")
        )
        assertTrue(
            "the helper must close the engine scan through the bridge",
            declaration.contains("RustNetBridge.fingerprintAnswersEnd()")
        )
    }
}

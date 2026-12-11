package com.mtolba.printerhubpro.ui.screens

import com.mtolba.printerhubpro.data.repairedScanEnd
import com.mtolba.printerhubpro.data.repairedScanStart
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The scan-end field must refuse a value it cannot sweep, and must never quietly sweep a different one.
 *
 * The screen used to do `(end.value.toIntOrNull() ?: 254).coerceAtMost(254)`: a typed 300 swept to 254
 * and a typed "abc" swept to 254, both without a word, while the field kept showing what was typed.
 * That is the clamp `discovery/scan_policy.rs` replaced with a refusal, reintroduced one layer up.
 *
 * What these tests prove: the rule, that the screen is wired to it, and that the screen's refusals
 * carry the engine's own names (`HOST_OUT_OF_RANGE`, `RANGE_INVERTED`) rather than sentences of the
 * screen's invention - `theRangeCodesAreTheEnginesOwn` reads the engine source to check that.
 *
 * What they do NOT prove: that Compose renders the supporting text or that a disabled button looks
 * disabled - no Compose test runs here, and `theScreenNoLongerClampsAndShowsTheReason` reads the
 * screen as text, which catches a removed wire and not a misdrawn one. They do not prove the engine
 * accepts what the mirror accepts; only running both against the same range would, and no test here
 * does that.
 */
class ScanRangeInputTest {

    private val repoRoot: File = File("").absoluteFile.let { start ->
        generateSequence(start) { it.parentFile }.first { File(it, "settings.gradle").exists() }
    }

    @Test
    fun aTypedThreeHundredIsRefusedAndNeverBecomesTwoFiftyFour() {
        val message = ScanRangeInput.error("300")
        assertNotNull("300 is past the last host of a /24 and must be refused", message)
        assertTrue("the reason must say where the limit is: $message", message!!.contains("254"))
        assertNull("300 must not resolve to a number at all, least of all 254", ScanRangeInput.value("300"))
    }

    @Test
    fun twoFiftyFiveIsRefusedWithTheEnginesOwnName() {
        val message = ScanRangeInput.error("255")
        assertNotNull("255 is the broadcast address", message)
        assertTrue(
            "the refusal must carry the engine's name for it: $message",
            message!!.contains(ScanRangeInput.HOST_OUT_OF_RANGE)
        )
        assertTrue("the reason must name the number and the range: $message", message.contains("255") && message.contains("254"))
        assertNull(ScanRangeInput.value("255"))
        val start = ScanRangeInput.startError("0")
        assertNotNull("0 is out of range as a start too", start)
        assertTrue("the start's refusal carries the same name: $start", start!!.contains(ScanRangeInput.HOST_OUT_OF_RANGE))
    }

    @Test
    fun blankZeroAndWordsAreRefusedRatherThanDefaulted() {
        listOf("", "   ", "0", "abc", "12a", "-3", "254.5").forEach { raw ->
            assertNotNull("\"$raw\" is not a host number and must be refused", ScanRangeInput.error(raw))
            assertNull("\"$raw\" must not resolve to a number", ScanRangeInput.value(raw))
        }
    }

    @Test
    fun aTypedValueInRangeIsSweptExactlyAsTyped() {
        assertEquals(254, ScanRangeInput.value("254"))
        assertEquals(1, ScanRangeInput.value("1"))
        assertEquals(37, ScanRangeInput.value(" 37 "))
        assertNull("a value in range carries no message", ScanRangeInput.error("37"))
    }

    @Test
    fun theScreenNoLongerClampsAndShowsTheReason() {
        val screen = File(
            repoRoot,
            "app/src/main/java/com/mtolba/printerhubpro/ui/screens/ScanScreen.kt"
        )
        assertTrue("the scan screen must exist: ${screen.path}", screen.isFile)
        val text = screen.readText()
        assertTrue(
            "the silent clamp must be gone: ScanScreen still narrows the typed value with coerceAtMost(254)",
            !text.contains("coerceAtMost(254)")
        )
        assertTrue(
            "the field must render the rule's reason as its error",
            text.contains("isError = ScanRangeInput.error(end.value) != null")
        )
        assertTrue(
            "the sweep must read the typed number through the rule, not through toIntOrNull()",
            text.contains("ScanRangeInput.value(end.value)")
        )
        assertTrue(
            "the start field must be held to the same rule as the end field",
            text.contains("isError = ScanRangeInput.startError(start.value) != null")
        )
        assertTrue(
            "a start after its end must be said out loud under the two fields",
            text.contains("ScanRangeInput.errorPair(start.value, end.value)")
        )
        val gated = Regex("enabled = ScanRangeInput\\.rangeError\\(start\\.value, end\\.value\\) == null").findAll(text).count()
        assertEquals(
            "both buttons that sweep the typed range must be gated on the whole range, not on the end " +
                "alone (prepare-environment and the deep scan)",
            2,
            gated
        )
    }

    /**
     * Row 51.64, second screen: the settings screen carried the same silent clamp the scan screen
     * did, so a typed 300 was stored and swept as 300 while the engine refused it by name, and an
     * inverted range was stored too. It reads the same rule now - one object, not a second copy.
     *
     * This is a source check, not a behaviour test: SettingsScreen builds its settings inside a
     * composable and there is no JVM harness for it. What it holds is that the copy is gone and
     * that the field renders the rule's own reason, which is the part that was wrong.
     */
    @Test
    fun theSettingsScreenReadsTheSameRuleInsteadOfItsOwnClamp() {
        val screen = File(
            repoRoot,
            "app/src/main/java/com/mtolba/printerhubpro/ui/screens/SettingsScreen.kt"
        )
        assertTrue("the settings screen must exist: ${screen.path}", screen.isFile)
        val text = screen.readText()
        assertFalse(
            "the silent default must be gone: SettingsScreen still reads the end field through toIntOrNull()",
            text.contains("end.value.toIntOrNull() ?: 254")
        )
        assertFalse(
            "the silent default must be gone: SettingsScreen still reads the start field through toIntOrNull()",
            text.contains("start.value.toIntOrNull() ?: 1")
        )
        assertTrue(
            "the saved range must come from the rule",
            text.contains("ScanRangeInput.value(end.value)") && text.contains("ScanRangeInput.value(start.value)")
        )
        assertTrue(
            "both fields must render the rule's reason as their error",
            text.contains("isError = ScanRangeInput.error(end.value) != null") &&
                text.contains("isError = ScanRangeInput.startError(start.value) != null")
        )
        assertTrue(
            "an inverted range must be said out loud under the two fields",
            text.contains("ScanRangeInput.errorPair(start.value, end.value)")
        )
    }

    @Test
    fun theStartFieldIsHeldToTheSameRuleAsTheEndField() {
        listOf("", "0", "abc", "12a", "255", "300").forEach { raw ->
            assertNotNull("start \"$raw\" is not a host number and must be refused", ScanRangeInput.startError(raw))
            assertNull("start \"$raw\" must not resolve to a number", ScanRangeInput.value(raw))
        }
        assertEquals(5, ScanRangeInput.value("5"))
        assertNull(ScanRangeInput.startError("5"))
        assertNull(ScanRangeInput.error("5"))
        assertTrue("a start that is refused is not silently accepted as an end rule", ScanRangeInput.startError("")!!.contains("بداية"))
    }

    @Test
    fun aStartAfterItsEndIsRefusedAsARange() {
        val message = ScanRangeInput.errorPair("200", "100")
        assertNotNull("a start of 200 with an end of 100 cannot be swept", message)
        assertTrue("the reason must name both numbers: $message", message!!.contains("200") && message.contains("100"))
        assertTrue(
            "the refusal must carry the engine's name for it: $message",
            message.contains(ScanRangeInput.RANGE_INVERTED)
        )
        assertNull("a start before its end is a range", ScanRangeInput.errorPair("100", "200"))
        assertNull("a start equal to its end is one host, which is a range", ScanRangeInput.errorPair("5", "5"))
        assertNull("a field with its own message does not also get the pair's", ScanRangeInput.errorPair("0", "100"))
        assertNotNull("the buttons gate on the whole range", ScanRangeInput.rangeError("200", "100"))
        assertNull("a good range gates nothing", ScanRangeInput.rangeError("1", "254"))
        assertNotNull("a refused start gates even when the pair would be fine", ScanRangeInput.rangeError("0", "254"))
    }

    /**
     * The mirror must speak the engine's names, and the engine must still be speaking them.
     *
     * This reads the crate as text - every `.rs` under `native/printer_core/src`, not one named file.
     * 0022 moved the host bound out of `lib.rs` into `discovery/scan_policy.rs` and spelled it as
     * `HOSTS_IN_A_SLASH_24`, so the assertion that looked for the literal `(1..=254)` in `lib.rs`
     * went red when the rule moved. That is not the change this test is here to catch: it has to
     * fail when the rule changes, not when the file it lives in moves.
     *
     * The bound is read from the constant the crate declares it as, so the figure comes out of the
     * declaration rather than a bare number searched for across the crate - a bare `254` also matches
     * a comment, a doc sentence or another test's literal, and the comparison would then pass for the
     * wrong reason. A declaration that cannot be parsed fails the test instead of skipping it, since
     * that is itself a change worth noticing.
     *
     * What this still does not do: it does not run the engine, so it cannot check that the two sides
     * agree on anything else.
     */
    @Test
    fun theRangeCodesAreTheEnginesOwn() {
        assertEquals("HOST_OUT_OF_RANGE", ScanRangeInput.HOST_OUT_OF_RANGE)
        assertEquals("RANGE_INVERTED", ScanRangeInput.RANGE_INVERTED)

        val crate = File(repoRoot, "native/printer_core/src")
        assertTrue("the engine source must be readable from the repo root: ${crate.path}", crate.isDirectory)
        val sources = crate.walkTopDown()
            .filter { it.isFile && it.extension == "rs" }
            .sortedBy { it.path }
            .toList()
        assertTrue("the crate has no Rust source under ${crate.path}", sources.isNotEmpty())
        val text = sources.joinToString("\n") { it.readText() }

        assertTrue(
            "the engine no longer refuses with \"${ScanRangeInput.HOST_OUT_OF_RANGE}\" - the screen's copy is stale",
            text.contains("\"${ScanRangeInput.HOST_OUT_OF_RANGE}\"")
        )
        assertTrue(
            "the engine no longer refuses with \"${ScanRangeInput.RANGE_INVERTED}\" - the screen's copy is stale",
            text.contains("\"${ScanRangeInput.RANGE_INVERTED}\"")
        )

        val bound = Regex("""const\s+HOSTS_IN_A_SLASH_24\s*:\s*\w+\s*=\s*(\d+)""").find(text)
            ?.groupValues
            ?.get(1)
            ?: "no HOSTS_IN_A_SLASH_24 constant is declared in the crate"
        assertEquals(
            "the engine's host bound, read from its own declaration under ${crate.path}, is no longer " +
                "the bound the screen mirrors",
            ScanRangeInput.MAX_SCAN_END.toString(),
            bound
        )
    }

    /**
     * The repair of a stored range is held to the same figure, at the three edges.
     *
     * `data/SettingsStore.kt` repairs a stored value into 1..254 on read, because a stored 0 or 255
     * predates the engine's bound and the engine refuses both. That repair carries its own copy of
     * the number, so the test above pins the copy against the engine's declaration and this one says
     * what the repair does below the bound, above it, and inside it. A change to either figure fails
     * one of the two, which is what makes the pair an invariant across the two languages rather than
     * a text check.
     */
    @Test
    fun aStoredRangeIsRepairedToTheEnginesBound() {
        assertEquals("a stored 0 is below the first host", ScanRangeInput.MIN_HOST, repairedScanEnd(0))
        assertEquals("255 is the broadcast address, not a host", ScanRangeInput.MAX_SCAN_END, repairedScanEnd(255))
        assertEquals("a value inside the bound is repaired to itself", 37, repairedScanEnd(37))
        assertEquals("no stored value means the /24 default", ScanRangeInput.DEFAULT_SCAN_END, repairedScanEnd(null))
        assertEquals("a stored start of 0 is below the first host", ScanRangeInput.MIN_HOST, repairedScanStart(0))
        assertEquals("a stored start of 255 is not a host either", ScanRangeInput.MAX_SCAN_END, repairedScanStart(255))
        assertEquals("a start inside the bound is repaired to itself", 37, repairedScanStart(37))
    }
}
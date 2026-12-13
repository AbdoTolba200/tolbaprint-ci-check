package com.mtolba.printerhubpro.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Rows 51.66 and 51.72: the job-password rule has one owner.
 *
 * 51.66: the engine owns the length rule (native/printer_core/src/ipp.rs, secure_print_capabilities_from), and the
 * second statement of it in the app was dead - nothing read the length it derived - so it is deleted rather than
 * kept in step.
 *
 * 51.72: the question "does this printer take a job password at all" was answered twice. The app's answer was a
 * boolean, which cannot say "the printer never said", and the engine's is an Option that can. A silent printer is
 * most printers, so the lost answer is the common case, not the edge.
 *
 * The declaration carries the engine's tri-state, the release description takes it as it is and gives the third
 * answer its own sentence, and the app keeps no copy of the rule and no boolean shadow of the answer.
 *
 * The engine's own tests hold the rule; this file holds the app's side of it: that the app asks, that the three
 * answers come through unchanged, and that the sentence a person reads never puts a refusal in a printer's mouth.
 */
class Row51_66_51_72SecurePrintOwnershipTest {

    /** Two rows the deleted app-side rule read as "takes a password, up to 1020 characters". */
    private val rows = listOf(
        "job-password-supported" to "255",
        "job-password-length-supported" to "4-1020"
    )

    private fun describe(passwordSupported: Boolean?) = ReleaseModel.describe(
        holdForRelease = true,
        printerDeclaresRelease = true,
        printerDeclaresAccounting = false,
        accountingRequired = false,
        hasPin = true,
        hasAccountId = false,
        hasAccountingUserId = false,
        passwordSupported = passwordSupported
    )

    @Test
    fun theDeclarationFollowsTheEnginesAnswerAndNotTheRows() {
        val silent = ReleaseCapabilities.from(rows, passwordAnswer = { null })
        assertNull("the engine said the printer never stated one, and that is carried as null", silent.passwordSupported)
        assertFalse("and its own row text no longer declares release", silent.release)

        val said = ReleaseCapabilities.from(rows, passwordAnswer = { true })
        assertEquals(true, said.passwordSupported)
        assertTrue(said.release)

        val refused = ReleaseCapabilities.from(rows, passwordAnswer = { false })
        assertEquals(false, refused.passwordSupported)
        assertFalse(refused.release)
    }

    @Test
    fun theThreeAnswersStayThree() {
        assertEquals(true, ReleaseCapabilities.from(emptyList(), passwordAnswer = { true }).passwordSupported)
        assertEquals(false, ReleaseCapabilities.from(emptyList(), passwordAnswer = { false }).passwordSupported)
        assertNull(ReleaseCapabilities.from(emptyList(), passwordAnswer = { null }).passwordSupported)
    }

    @Test
    fun aHoldingKeywordStillDeclaresReleaseWithNoPasswordAnswerAtAll() {
        // The hold keywords are the app's own reading of job-hold-until-supported and stay here; only the password
        // half moved to the engine.
        val declared = ReleaseCapabilities.from(
            listOf("job-hold-until-supported" to "no-hold,indefinite"),
            passwordAnswer = { null }
        )
        assertTrue(declared.release)
        assertEquals(listOf("indefinite"), declared.holdValues)
        assertTrue(declared.holdsIndefinitely)
        assertNull(declared.passwordSupported)
    }

    @Test
    fun theEngineIsAskedOnceWithTheRowsUnchanged() {
        // One owner means one question. A second read of the same rows inside this object is how the two copies
        // came apart in the first place.
        var asked = 0
        var seen: List<Pair<String, String>> = emptyList()
        ReleaseCapabilities.from(rows, passwordAnswer = { seen = it; asked++; null })
        assertEquals(1, asked)
        assertEquals(rows, seen)
    }

    @Test
    fun theDescriptionStopsClaimingARefusalThePrinterNeverMade() {
        // The defect 51.72 names: a printer that never said is not a printer that said no.
        val silent = describe(null)
        assertFalse("a printer that never said does not make the job wait", silent.hold == ReleaseModel.HoldState.WAITING)
        assertTrue("and the app must not send it as a secure job either", silent.hold == ReleaseModel.HoldState.REFUSED)
        assertEquals("the third answer has its own key, not the refusal's", ReleaseModel.Reason.PIN_UNSTATED, silent.message)
        assertFalse(silent.printerSupportsPassword)

        // Said no: the old sentence, unchanged, because that is what the printer said.
        val saidNo = describe(false)
        assertEquals(ReleaseModel.Reason.PRINTER_SAYS_NO_HOLD, saidNo.message)
        assertFalse(saidNo.hold == ReleaseModel.HoldState.WAITING)

        // Said yes: a PIN alone holds the job.
        val saidYes = describe(true)
        assertTrue(saidYes.hold == ReleaseModel.HoldState.WAITING)
        assertTrue(saidYes.printerSupportsPassword)
    }

    /**
     * 51.66: the app does not answer "how long may the print code be" - the engine does
     * (native/printer_core/src/ipp.rs, secure_print_capabilities_from).
     *
     * This is a SHAPE guard, not a name search. It asserts the exact set of public getters, so any property that comes
     * back reds it whatever it is called. The version before it searched for one name ("MaxPasswordLength") and had
     * three ways to stay green while the app answered the question again: a typo in that literal disarmed it
     * permanently, a private field was invisible to getMethods(), and a @JvmField is not a method at all. The field
     * check below closes the last two; this closes the first two.
     *
     * It needs a deliberate update whenever Declared grows. A red here is that prompt, not a breakage.
     *
     * Not executed by the lane that wrote it - there is no Android toolchain there - so android-unit-tests is its
     * first runner.
     */
    @Test
    fun theDeclarationCannotAnswerHowLong() {
        val getters = ReleaseCapabilities.Declared::class.java.methods
            .map { it.name }
            .filter { it.startsWith("get") && it != "getClass" }
            .toSet()
        assertEquals(
            "Declared's public getters changed. If a property was added on purpose, add it here deliberately - and if " +
                "it answers how long a print code may be, it does not belong on this class at all: the engine owns " +
                "that answer.",
            setOf(
                "getRelease",
                "getAccountId",
                "getAccountingUserId",
                "getHoldValues",
                "getPasswordSupported",
                "getAccounting",
                "getHoldsIndefinitely",
            ),
            getters,
        )
    }

    /**
     * The half [theDeclarationCannotAnswerHowLong] cannot see: a private backing field and a @JvmField are not methods,
     * so getMethods() never lists them.
     *
     * maxPinLength is the name this tree already uses for the same fact (PrinterRepository.kt:10076), so a regression
     * could arrive wearing a name that looks native here. A Kotlin property called maxPinLength compiles to a private
     * field of that name, which this catches - the case is stated rather than added as a redundant test.
     */
    @Test
    fun theDeclarationHoldsNoFieldAboutThePrintCodesSize() {
        val fields = ReleaseCapabilities.Declared::class.java.declaredFields.map { it.name }
        val suspicious = fields.filter { name ->
            val lower = name.lowercase()
            lower.contains("length") || lower.contains("max") || lower.contains("pin")
        }
        assertTrue(
            "Declared must not hold a field about a print code's size: $suspicious (all fields: $fields). The engine " +
                "owns that answer; maxPinLength is the name the rest of the tree uses for it.",
            suspicious.isEmpty(),
        )
    }

    @Test
    fun theDeclarationKeepsNoBooleanShadowOfTheAnswer() {
        // 51.72: with the release description taking the tri-state, a boolean copy on the declaration would have
        // no reader - which is how the next copy starts. getPasswordSupported is the answer; getPassword is not.
        val members = ReleaseCapabilities.Declared::class.java.methods.map { it.name }
        assertFalse("no boolean shadow of the password answer: $members", members.contains("getPassword"))
    }
}

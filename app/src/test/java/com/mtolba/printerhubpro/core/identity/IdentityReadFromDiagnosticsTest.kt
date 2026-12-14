package com.mtolba.printerhubpro.core.identity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §51.40: the identity read's code is already stored on the row - the scan wrote the probe record into the
 * evidence - so the card can say which way the read ended without anything new being stored. These tests are the
 * read-back, including the two cases that must stay silent: a model was read, and no identity read ran at all.
 */
class IdentityReadFromDiagnosticsTest {

    private fun diagnostics(vararg probes: String): String =
        """{"band":"UNKNOWN_DEVICE","probes":[${probes.joinToString(",")}]}"""

    private fun probe(kind: String, result: String) =
        """{"kind":"$kind","attempt":1,"result":"$result","durationMs":120}"""

    @Test
    fun theIdentityProbesCodeIsReadBackWithItsSentence() {
        val stored = diagnostics(probe("HTTP_READ", "OK"), probe("PJL_READ", "NO_ANSWER"))
        assertEquals("NO_ANSWER", IdentityReadFromDiagnostics.codeOf(stored))
        val sentences = IdentityReadFromDiagnostics.sentences(stored)
        assertTrue("the read that got nothing back says so", sentences!!.second.contains("Nothing came back"))
        assertTrue("and says it in Arabic too", sentences.first.isNotBlank())
    }

    @Test
    fun eachWayOfNotReadingReachesTheCardAsItself() {
        val english = listOf("NO_ANSWER", "UNREACHABLE", "NO_HOST", "NOT_DECODABLE", "NOT_SENT").map { code ->
            IdentityReadFromDiagnostics.sentences(diagnostics(probe("PJL_READ", code)))!!.second
        }
        assertEquals("five ways of not reading, five sentences", 5, english.toSet().size)
        assertTrue(
            "none of them is the sentence for a printer that reported nothing",
            english.none { it.contains("named no model", ignoreCase = true) }
        )
    }

    @Test
    fun aModelThatWasReadIsNotAFailureToReport() {
        val stored = diagnostics(probe("PJL_READ", "OK"))
        assertEquals("OK", IdentityReadFromDiagnostics.codeOf(stored))
        assertNull("a model was read, so the card has nothing to add", IdentityReadFromDiagnostics.sentences(stored))
    }

    @Test
    fun aPrinterThatAnsweredAndNamedNothingIsNotAFailureEither() {
        val stored = diagnostics(probe("PJL_READ", "NO_MODEL"))
        assertNull("that absence is the catalogue's to state, not this one's", IdentityReadFromDiagnostics.sentences(stored))
    }

    @Test
    fun aRefusedRequestIsReportedAsNotSent() {
        val stored = diagnostics(probe("PJL_READ", "REFUSED_PJL_COMMAND_NOT_READ"))
        assertEquals("NOT_SENT", IdentityReadFromDiagnostics.codeOf(stored))
        assertTrue(
            "a request that never left the phone is not a statement about the device",
            IdentityReadFromDiagnostics.sentences(stored)!!.second.contains("was not sent")
        )
    }

    /**
     * 51.45: the pair the printer card carries. The one thing this has to get right is which sentence is
     * which - the reader answers Arabic first, and a swap would put an English sentence on an Arabic
     * screen with nothing in a log looking wrong.
     */
    @Test
    fun theCardPairNamesEachSentenceInItsOwnLanguage() {
        val stored = diagnostics(probe("PJL_READ", "NO_ANSWER"))
        val pair = IdentityReadFromDiagnostics.sentencePair(stored)

        assertTrue(
            "the English sentence must be the English one: " + pair.english,
            pair.english.contains("Nothing came back")
        )
        assertTrue(
            "the Arabic sentence must be the Arabic one: " + pair.arabic,
            pair.arabic.any { it in '\u0600'..'\u06FF' }
        )
        assertFalse("nothing is silent when there is a failure to report", pair.isSilent)
    }

    @Test
    fun aRowWithNothingToReportIsSilentRatherThanEmptyStringsWithMeaning() {
        // A model was read, and a row with no identity read at all: both are "nothing to say", and the row
        // that reads this must not render at all - an empty row with a title is worse than no row.
        val model = IdentityReadFromDiagnostics.sentencePair(diagnostics(probe("PJL_READ", "OK")))
        assertTrue(model.isSilent)
        assertEquals("", model.arabic)
        assertEquals("", model.english)

        val none = IdentityReadFromDiagnostics.sentencePair("")
        assertTrue(none.isSilent)
    }

    @Test
    fun aRowWithNoIdentityReadSaysNothing() {
        assertNull(IdentityReadFromDiagnostics.codeOf(""))
        assertNull(IdentityReadFromDiagnostics.codeOf("{}"))
        assertNull(IdentityReadFromDiagnostics.codeOf(diagnostics(probe("HTTP_READ", "OK"))))
        assertNull(IdentityReadFromDiagnostics.codeOf("not json at all"))
    }
}

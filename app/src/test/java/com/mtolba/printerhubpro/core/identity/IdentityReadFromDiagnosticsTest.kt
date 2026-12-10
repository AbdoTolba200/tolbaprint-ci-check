package com.mtolba.printerhubpro.core.identity

import org.junit.Assert.assertEquals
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

    @Test
    fun aRowWithNoIdentityReadSaysNothing() {
        assertNull(IdentityReadFromDiagnostics.codeOf(""))
        assertNull(IdentityReadFromDiagnostics.codeOf("{}"))
        assertNull(IdentityReadFromDiagnostics.codeOf(diagnostics(probe("HTTP_READ", "OK"))))
        assertNull(IdentityReadFromDiagnostics.codeOf("not json at all"))
    }
}

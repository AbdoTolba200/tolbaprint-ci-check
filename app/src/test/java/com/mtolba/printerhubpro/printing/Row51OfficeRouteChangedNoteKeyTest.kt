package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/**
 * Row 51.x: the note that says the route changed speaks the app's language too.
 *
 * It was the one office note with no key: the host composed an Arabic sentence naming two routes and two
 * protocols, and an English screen had nothing to word, so it drew the Arabic. The names are values and the
 * key is fixed, which is what this pins.
 *
 * Mutation that must make it fail: putting the changed-route sentence back to a null noteKey (the screen has
 * nothing to word), or building the key from the route names (a key that changes with the values is the
 * defect this replaces).
 */
class Row51OfficeRouteChangedNoteKeyTest {

    private val docxMime =
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document"

    @Test
    fun `a changed route carries a fixed key with both routes and both protocols as values`() {
        val outcome = OfficeRouteAttempts.of(
            name = "letter.docx",
            attempted = listOf(PrinterProtocol.RAW, PrinterProtocol.IPP),
            isNetwork = true,
            advertised = listOf(docxMime)
        )
        assertNotNull("the send attempted protocols, so there is a route to reconcile", outcome)
        assertEquals("TEXT", outcome!!.promised)
        assertEquals("NATIVE", outcome.actual)
        val key = outcome.noteKey
        assertNotNull("the changed-route note must carry a key, or the screen draws the host's Arabic", key)
        assertEquals("OFFICE_NOTE_ROUTE_CHANGED", key!!.key)
        assertEquals("TEXT", key.params["promised"])
        assertEquals("NATIVE", key.params["actual"])
        assertEquals("RAW", key.params["promisedProtocol"])
        assertEquals("IPP", key.params["actualProtocol"])
        // The sentence is still there for the job record; the screen reads the key.
        assertEquals(true, outcome.note.isNotEmpty())
    }
}

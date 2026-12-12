package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 50.85, the replay half: an outcome recorded after a job ran used to answer with its sentence alone, so
 * the second time a screen asked about that printer and file it printed the host's Arabic on an English
 * screen. The outcome now records the key of its sentence ([OfficePrintPlan.NoteKey], the same type the live
 * answer uses), and the map a replay answers with carries it under the same field names.
 *
 * The mutation that must make these fail: dropping the key from [OfficeRouteAttempts.replayPayload], or
 * recording a null key for the unchanged case.
 *
 * The case this does not cover, stated so nobody counts it: when the route changed between the promise and
 * the send, the sentence names two route names and two protocols, and those names have no keys yet, so that
 * one still travels as prose with an empty key. The last test pins that as the behaviour rather than
 * leaving it to chance.
 */
class Row50_85OutcomeReplayTest {

    private fun recorded(name: String, advertised: List<String>, attempted: List<PrinterProtocol>) =
        OfficeRouteAttempts.of(
            name = name,
            attempted = attempted,
            isNetwork = true,
            advertised = advertised
        )!!

    @Test
    fun `a recorded text-route outcome keeps the key and a replay carries it`() {
        val outcome = recorded("letter.docx", emptyList(), listOf(PrinterProtocol.IPP))
        assertEquals("OFFICE_NOTE_TEXT_ASK", outcome.noteKey?.key)
        assertEquals(emptyMap<String, String>(), outcome.noteKey?.params)
        val replay = OfficeRouteAttempts.replayPayload(outcome)
        assertEquals(true, replay["ok"])
        assertEquals("OFFICE_NOTE_TEXT_ASK", replay["noteKey"])
        assertEquals(emptyMap<String, String>(), replay["noteParams"])
        // The sentence itself is still there, and still the sentence the same decision words: a host that
        // words its own text keeps working, and the two answers cannot describe different decisions.
        assertEquals(outcome.note, replay["note"])
        assertEquals(
            OfficePrintPlan.noteFor(OfficePrintPlan.Route.Text(needsUserApproval = true)),
            outcome.note
        )
    }

    @Test
    fun `a recorded refusal keeps its extension so the replay names the format too`() {
        val outcome = recorded("contract.doc", emptyList(), listOf(PrinterProtocol.IPP))
        assertEquals("OFFICE_NOTE_NO_EXTRACTOR", outcome.noteKey?.key)
        assertEquals(mapOf("ext" to "DOC"), outcome.noteKey?.params)
        val replay = OfficeRouteAttempts.replayPayload(outcome)
        assertEquals("OFFICE_NOTE_NO_EXTRACTOR", replay["noteKey"])
        assertEquals(mapOf("ext" to "DOC"), replay["noteParams"])
    }

    @Test
    fun `the replay carries the same key the live answer would`() {
        // The live answer decides the same route through the same function; if the two ever disagreed the
        // screen would change its wording the second time the person looked at the same job.
        val advertised = emptyList<String>()
        val live = OfficePrintPlan.route("letter.docx", PrinterProtocol.IPP, true, advertised)
        val replay = OfficeRouteAttempts.replayPayload(
            recorded("letter.docx", advertised, listOf(PrinterProtocol.IPP))
        )
        assertEquals(OfficePrintPlan.noteKeyFor(live)?.key, replay["noteKey"])
        assertEquals(OfficePrintPlan.noteKeyFor(live)?.params, replay["noteParams"])
    }

    @Test
    fun `the replay answers under the two field names the app reads`() {
        // The app reads noteKey and noteParams and nothing else; a rename on either side is a silent fallback
        // to the host's Arabic, so the names are asserted rather than assumed.
        val replay = OfficeRouteAttempts.replayPayload(
            recorded("letter.docx", emptyList(), listOf(PrinterProtocol.IPP))
        )
        assertTrue(replay.containsKey("noteKey"))
        assertTrue(replay.containsKey("noteParams"))
    }

    /**
     * 8.53: «سبب كل رفض من المستخرِج كود ومعاملات لا جملة، ولكل كود سطح يصوغه.» 19.18: every refusal code the
     * engine can produce is worded in both languages, and what is not produced is deleted rather than left as
     * a silent constant. The changed route is a code the engine can produce, so it carries a key and its four
     * values like every other refusal - the earlier version of this test pinned the gap instead (an empty key
     * and prose), and 50.85 is why that gap matters: prose composed on the host side is the host's Arabic on
     * an English screen.
     *
     * 50.85's own sentence is about the preset validator's Arabic reasons reaching an English label
     * (PresetValidator.kt through print_setup_screen.dart), not about office notes. The row number in this
     * class's name points at that sentence; it does not govern this contract.
     */
    @Test
    fun `a changed route carries its key and its four values, and the replay keeps them`() {
        val docx = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        val outcome = recorded("letter.docx", listOf(docx), listOf(PrinterProtocol.IPP, PrinterProtocol.RAW))
        assertTrue("the route has to change for this case to exist", outcome.changed)
        assertEquals("OFFICE_NOTE_ROUTE_CHANGED", outcome.noteKey?.key)
        val params = outcome.noteKey?.params ?: emptyMap<String, String>()
        assertEquals(
            setOf("promised", "actual", "promisedProtocol", "actualProtocol"),
            params.keys
        )
        params.forEach { (name, value) ->
            assertTrue("$name is a placeholder, not a value: '$value'", value.isNotBlank() && value != "-")
        }
        val replay = OfficeRouteAttempts.replayPayload(outcome)
        assertEquals("OFFICE_NOTE_ROUTE_CHANGED", replay["noteKey"])
        assertEquals(params, replay["noteParams"])
        // The invariant a future edit will break, kept from the version of this test that asserted the empty
        // key: the replay and the live answer name the same key, so the second time a person looks at the same
        // job the wording cannot change under them.
        val live = OfficePrintPlan.route("letter.docx", PrinterProtocol.RAW, true, listOf(docx))
        assertEquals(OfficePrintPlan.noteKeyFor(live)?.key, replay["noteKey"])
    }
}

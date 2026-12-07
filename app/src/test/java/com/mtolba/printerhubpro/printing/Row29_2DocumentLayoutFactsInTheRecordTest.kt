package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PrinterDevice
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Row 29.2, the richer half: the document's layout facts have a home in the record.
 *
 * Four facts the reader can know about a document - the orientation of each page, the margin its
 * content requires, the scaling mode that was chosen, and the file's type - lived on [JobNeeds] and
 * were dropped by the record, so a decision that was made with them could not be read back with them.
 * The record is the only thing a recovery has to go on, so dropping a field there is dropping it for
 * good.
 *
 * Everything here goes through the production path: [DocumentJobPlanner.requirementsOf] for facts ->
 * needs (not a hand-built JobNeeds), [RecordedJobNeeds.from] for needs -> record, and
 * [writeNeeds] / [readNeeds] for record -> JSON -> record, which is what the checkpoint store and the
 * decision record both use.
 *
 * What this does NOT cover: a real PrinterRepository and its journal, and the screen that fills
 * [DocumentFacts]. The one production call of [PrintJobNeedsBuilder.record] is
 * FlutterFrontendActivity.kt:4783, which is not touched here, so nothing in this file proves the app
 * passes the file type yet - only that the record keeps it once it is passed.
 */
@RunWith(RobolectricTestRunner::class) // real org.json, as the other journal tests
@Config(sdk = [34])
class Row29_2DocumentLayoutFactsInTheRecordTest {

    /** The facts a reader that measured the page can give, built the way the router would. */
    private fun facts() = DocumentFacts(
        totalPages = 4,
        pageSizes = listOf("A4"),
        pageOrientations = listOf("portrait", "landscape"),
        contentMarginsMm = 3,
        scaling = "fit"
    )

    private fun printer() = PrinterDevice(
        id = "p1",
        name = "HP LaserJet Pro",
        ip = "192.168.1.50",
        status = "IDLE",
        supportedPaperSizes = "A4"
    )

    /**
     * Mutation: delete `marginsMm = marginsMm` (or `scaling`, `fileType`, `pageOrientations`) from
     * [RecordedJobNeeds.from], and the matching assertion goes red while the needs still hold the
     * value - the loss would be in the record, which is where it used to be.
     */
    @Test
    fun theLayoutFactsSurviveTheRecordAndTheReader() {
        val needs = DocumentJobPlanner.requirementsOf(facts(), fileType = "pdf").jobNeeds
        assertEquals(3, needs.marginsMm)
        assertEquals("fit", needs.scaling)

        val back = readNeeds(writeNeeds(RecordedJobNeeds.from(needs)))!!.toJobNeeds()!!
        assertEquals(listOf("portrait", "landscape"), back.pageOrientations)
        assertEquals(3, back.marginsMm)
        assertEquals("fit", back.scaling)
        assertEquals("pdf", back.fileType)
    }

    /**
     * The half that decides the row: the engine acts on what the record carried.
     *
     * Mutation: the same four lines in [RecordedJobNeeds.from] (or the four in `toJobNeeds`). The
     * printer advertises no margin and no scaling list, so both warnings can only appear when the
     * needs really carry the two values (PrintDecisionEngine.kt:178 and :181).
     */
    @Test
    fun theEngineWarnsBecauseTheRecordCarriedThem() {
        val back = readNeeds(writeNeeds(RecordedJobNeeds.from(
            DocumentJobPlanner.requirementsOf(facts(), fileType = "pdf").jobNeeds
        )))!!.toJobNeeds()!!
        val plan = PrintOrchestrator.plan(back, listOf(PrintDecisionInputs.snapshot(printer(), 5_000L)))
        val warnings = plan.decision.warnings.toString()
        assertTrue("the margin did not reach the engine: $warnings", warnings.contains("MARGIN_UNCONFIRMED"))
        assertTrue("the scaling mode did not reach the engine: $warnings", warnings.contains("SCALING_UNCONFIRMED"))
    }

    /**
     * The older-record question, as a test. A record written before these keys existed must read back
     * as unknown - null margins, null scaling, null type, no orientations - and never as a default,
     * because a default would change what an old job means when it is resent.
     *
     * Mutation: give any of the new fields a non-null default in the data class, or read it with
     * `optInt`/`optString` instead of `intOrNull`/`stringOrNull`, and this fails.
     */
    @Test
    fun aRecordWrittenBeforeTheseKeysReadsThemAsUnknown() {
        val old = JSONObject().put("pages", 4).put("copies", 2).put("wantsDuplex", false)
        val back = readNeeds(old)!!.toJobNeeds()!!
        assertNull(back.marginsMm)
        assertNull(back.scaling)
        assertNull(back.scalingPercent)
        assertNull(back.fileType)
        assertTrue("an older record must not invent page orientations", back.pageOrientations.isEmpty())
    }

    /**
     * The setup path, which is the one the app calls: what the reader measured is recorded, and what
     * it did not measure is not. A "custom" scale with no percentage is a question for the user, so
     * it records as nothing rather than as a mode the job cannot reproduce.
     *
     * Mutation: drop any of the five assignments in [PrintJobNeedsBuilder.record], or remove the
     * completeness check in `completeScaling`, and this fails.
     */
    @Test
    fun theSetupPathRecordsWhatTheReaderGaveAndNothingElse() {
        val record = PrintJobNeedsBuilder.record(
            PrintSetupState(orientation = PageOrientation.PORTRAIT, copies = 1),
            facts(),
            fileType = "pdf"
        )
        assertEquals(listOf("portrait", "landscape"), record.pageOrientations)
        assertEquals(3, record.marginsMm)
        assertEquals("fit", record.scaling)
        assertEquals("pdf", record.fileType)

        val incomplete = PrintJobNeedsBuilder.record(
            PrintSetupState(copies = 1),
            facts().copy(scaling = "custom")
        )
        assertNull("a custom scale with no percentage is not a decided value", incomplete.scaling)
        assertNull(incomplete.scalingPercent)
    }

    /**
     * Row 29.2's other record half, kept here so the decision record and the checkpoint agree:
     * [RecordedJobNeeds.from] used to store neither the orientation nor the page sizes it was built
     * with. Mutation: set either back to null in `from` and the first two assertions go red.
     */
    @Test
    fun aDecisionRecordKeepsTheOrientationAndPageSizesItWasBuiltWith() {
        val needs = JobNeeds(
            pages = 6,
            copies = 2,
            wantsDuplex = false,
            orientation = "landscape",
            pageSizes = listOf("A4", "A5")
        )
        val record = RecordedJobNeeds.from(needs)
        assertEquals("landscape", record.orientation)
        assertEquals(listOf("A4", "A5"), record.pageSizes)

        val back = readNeeds(writeNeeds(record))!!.toJobNeeds()!!
        assertEquals("landscape", back.orientation)
        // The record stores what the needs held; toJobNeeds hands the engine the canonical form, so
        // the same two sizes come back as "a4" and "a5" (canonicalPageSizes in PrintJobNeedsBuilder).
        assertEquals(listOf("a4", "a5"), back.pageSizes)
    }
}

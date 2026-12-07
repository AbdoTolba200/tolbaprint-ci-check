package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.AppSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Row 37.4 — «تحقق من حالات loading/empty/error/success، ومن إظهار الخطأ للمستخدم بدل الصمت أو
 * توقف الواجهة»: the submission half of the four states, and the error reaching the user.
 *
 * This is the state machine the setup screen renders from. busy is the loading state; the answer
 * coming back with no error is the success state; an answer with a non-blank error is the error
 * state, and it must still be there afterwards (silence is the failure this row names) while busy
 * must be false again (a stuck busy flag is the frozen UI the row names). A blank error string is
 * not a readable message, so it is stored as no error rather than as an empty banner.
 *
 * Mutation that turns it red: have markSubmissionCompleted drop the error it was handed (the user
 * gets silence), or leave busy true, or have markSubmissionStarted keep the previous attempt's
 * error so a new attempt shows a stale failure.
 *
 * What this does NOT cover:
 *  - the document states. empty/loading for the picked file live in PrintFlowController.loadDocuments
 *    (documentPreview.loading, PreviewKind.NONE, the "لم يتم اختيار مستند" message), which needs a
 *    Context and a real file, so it is not in this test.
 *  - the rendering. That the screen draws a spinner, an empty pane, a sentence or a success line is
 *    the Dart lane's; this proves only what the state carries.
 *  - any printer or transport. Nothing here submits anything.
 */
class Row37_4SubmissionStatesTest {

    private var originalWriter: ((String) -> Unit)? = null

    /**
     * Every transition here now records a journey line (row 37.5's seam), so without this the test would
     * write into PrintJourney's process-wide history and could make an unrelated test fail depending on
     * the order the classes happen to run in. Silenced and cleared the way PrintSubmitRequestTest does it:
     * a test that leaves state behind is a test that can fail another file.
     */
    @Before
    fun silenceTheJourney() {
        originalWriter = PrintJourney.writer
        PrintJourney.clear()
        PrintJourney.writer = { }
    }

    @After
    fun restoreTheJourney() {
        originalWriter?.let { PrintJourney.writer = it }
        PrintJourney.clear()
    }

    private fun controller() = PrintFlowController(null, AppSettings())

    @Test
    fun `nothing is busy and nothing is reported before a submission`() {
        val flow = controller()
        assertFalse("no submission has started", flow.state.submission.busy)
        assertNull("no error has been reported", flow.state.submission.lastError)
        assertEquals("", flow.state.submission.lastRequestId)
    }

    @Test
    fun `starting a submission is the loading state and clears the previous error`() {
        val flow = controller()
        flow.markSubmissionCompleted("req-0", "فشل الإرسال السابق")
        assertTrue(flow.state.submission.lastError != null)

        flow.markSubmissionStarted("req-1")
        assertTrue("busy is the loading state the screen renders", flow.state.submission.busy)
        assertEquals("req-1", flow.state.submission.lastRequestId)
        assertNull(
            "a new attempt must not show the previous attempt's failure",
            flow.state.submission.lastError
        )
    }

    @Test
    fun `a failure is kept for the user and the screen is not left busy`() {
        val flow = controller()
        flow.markSubmissionStarted("req-2")
        flow.markSubmissionCompleted("req-2", "تعذر الاتصال بالطابعة")

        assertFalse("a busy flag left true is a frozen UI", flow.state.submission.busy)
        assertEquals("req-2", flow.state.submission.lastRequestId)
        assertEquals(
            "the error must reach the user instead of silence",
            "تعذر الاتصال بالطابعة",
            flow.state.submission.lastError
        )
    }

    @Test
    fun `a successful answer reports no error and a blank one is not an error`() {
        val flow = controller()
        flow.markSubmissionStarted("req-3")
        flow.markSubmissionCompleted("req-3", null)
        assertFalse(flow.state.submission.busy)
        assertNull("success carries no error", flow.state.submission.lastError)

        flow.markSubmissionStarted("req-4")
        flow.markSubmissionCompleted("req-4", "   ")
        assertNull("a blank error is not a message the user can read", flow.state.submission.lastError)
    }
}

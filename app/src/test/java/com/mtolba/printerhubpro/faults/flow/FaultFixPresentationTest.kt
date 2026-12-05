package com.mtolba.printerhubpro.faults.flow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The words, tested as words. The user's requirement is that a web fix never looks like a database fix, so the test
 * reads the label itself rather than trusting that some screen remembered to use it.
 */
class FaultFixPresentationTest {

    private fun allStages(): List<FaultEscalationState> = listOf(
        FaultEscalation.start(2),
        FaultEscalation.next(FaultEscalation.start(2), FaultEscalationEvent.FixDidNotWork),
        FaultEscalationState(FaultStage.WEB_LOOKUP),
        FaultEscalationState(FaultStage.WEB, webIndex = 0, webCount = 1),
        FaultEscalationState(FaultStage.RESOLVED, localIndex = 0, localCount = 1),
        FaultEscalationState(FaultStage.HANDOFF, handoffReason = HandoffReason.ALL_FIXES_TRIED),
        FaultEscalationState(FaultStage.HANDOFF, handoffReason = HandoffReason.WEB_FOUND_NOTHING),
        FaultEscalationState(FaultStage.HANDOFF, handoffReason = HandoffReason.NO_INTERNET)
    )

    @Test
    fun `the web badge says it is not confirmed and is not the database badge`() {
        val web = FaultFixPresentation.badge(FaultFixSource.WEB)
        assertNotEquals(FaultFixPresentation.badge(FaultFixSource.VENDOR_DATABASE), web)
        assertTrue(web.en.contains("web", ignoreCase = true))
        assertTrue(web.en.contains("not confirmed", ignoreCase = true))
        assertTrue(web.ar.contains("غير مؤكد"))
        // The database badge must not borrow the disclaimer, or the two labels stop telling the user anything.
        val db = FaultFixPresentation.badge(FaultFixSource.VENDOR_DATABASE)
        assertFalse(db.en.contains("not confirmed", ignoreCase = true))
        assertFalse(db.ar.contains("غير مؤكد"))
    }

    @Test
    fun `only the database source is confirmed`() {
        assertTrue(FaultFixPresentation.isConfirmed(FaultFixSource.VENDOR_DATABASE))
        assertFalse(FaultFixPresentation.isConfirmed(FaultFixSource.WEB))
    }

    @Test
    fun `the hand-off never reads as a success`() {
        val handoffs = allStages().filter { it.stage == FaultStage.HANDOFF }
        assertEquals(3, handoffs.size)
        val successWords = listOf("fixed", "resolved", "done", "success", "تم الإصلاح", "تم الحل")
        for (state in handoffs) {
            val headline = FaultFixPresentation.headline(state)
            val body = FaultFixPresentation.body(state)
            for (word in successWords) {
                assertFalse(
                    "hand-off (${state.handoffReason}) must not say '$word': ${headline.en} / ${body.en}",
                    headline.en.contains(word, ignoreCase = true) || body.en.contains(word, ignoreCase = true) ||
                        headline.ar.contains(word) || body.ar.contains(word)
                )
            }
            // And it must not be the same sentence the resolved state shows.
            val resolved = FaultEscalationState(FaultStage.RESOLVED, localIndex = 0, localCount = 1)
            assertNotEquals(FaultFixPresentation.headline(resolved), headline)
            assertNotEquals(FaultFixPresentation.body(resolved), body)
        }
    }

    @Test
    fun `each hand-off reason says something different, because they mean different things`() {
        val bodies = allStages().filter { it.stage == FaultStage.HANDOFF }
            .map { FaultFixPresentation.body(it).en }
        assertEquals(bodies.size, bodies.distinct().size)
        val noInternet = FaultFixPresentation.body(FaultEscalationState(FaultStage.HANDOFF, handoffReason = HandoffReason.NO_INTERNET))
        assertTrue(noInternet.en.contains("could not be reached", ignoreCase = true))
        val nothingOnWeb = FaultFixPresentation.body(FaultEscalationState(FaultStage.HANDOFF, handoffReason = HandoffReason.WEB_FOUND_NOTHING))
        assertTrue(nothingOnWeb.en.contains("nothing for this fault", ignoreCase = true))
    }

    @Test
    fun `every stage has a headline and a body in both languages`() {
        for (state in allStages()) {
            val headline = FaultFixPresentation.headline(state)
            val body = FaultFixPresentation.body(state)
            assertTrue(headline.en.isNotBlank() && headline.ar.isNotBlank())
            assertTrue(body.en.isNotBlank() && body.ar.isNotBlank())
            assertNotEquals("the Arabic text must be a translation, not the English one", headline.en, headline.ar)
            assertNotEquals(body.en, body.ar)
        }
    }

    @Test
    fun `the two answers to a fix are worded differently in both languages`() {
        assertNotEquals(FaultFixPresentation.workedButton.en, FaultFixPresentation.didNotWorkButton.en)
        assertNotEquals(FaultFixPresentation.workedButton.ar, FaultFixPresentation.didNotWorkButton.ar)
        assertTrue(FaultFixPresentation.workedButton.ar.isNotBlank())
    }
}

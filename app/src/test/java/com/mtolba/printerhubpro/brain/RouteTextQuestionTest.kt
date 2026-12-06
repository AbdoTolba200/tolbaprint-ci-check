package com.mtolba.printerhubpro.brain

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The pre-model routing rule is wired into the path the app uses, and it ends the route by rule.
 *
 * A question typed by the user is answered by the rule at a confidence that ends the route
 * (RouterDefaults.RULES_SUFFICIENT), so the model is never read and cannot add a second question of its own.
 * The model here would ask on every text it is given, so a double ask would show up as an Ask in the result
 * or as a call count above zero.
 */
class RouteTextQuestionTest {

    /** Asks on every text and counts the reads, so "never read" is a fact and not an assumption. */
    private class AlwaysAskingModel : LocalTextProvider {
        var calls = 0
        override suspend fun interpret(request: LocalTextRequest): BrainResult.Settings? {
            calls++
            return null
        }

        override suspend fun interpretOrAsk(request: LocalTextRequest): BrainResult? {
            calls++
            return BrainResult.Ask(request.current, null, BrainMeta(0.75f, BrainSource.LOCAL_MODEL, ReasonKey.FROM_REQUEST))
        }
    }

    private fun req(text: String) =
        LocalTextRequest(facts(), DocFacts(FileFormat.PDF, 3, 1), BASE, LocalText.request(text), null)

    private fun router(model: LocalTextProvider) = BrainRouter(
        RulesProvider(), null, null, PASS_ALL, FakeConsent(true), FakeMemory(), FakeEnv(),
        Budgets(300, 300, 1000), localText = model
    )

    @Test fun aQuestionEndsTheRouteAtTheRuleAndTheModelIsNeverRead() {
        val model = AlwaysAskingModel()
        val out = runBlocking { router(model).routeTextOrAsk(req("إيه أفضل جودة للصور؟")) }
        assertEquals("a question must not read the on-device model", 0, model.calls)
        assertFalse("the rule's answer is not an Ask, so there is no second question", out is BrainResult.Ask)
        assertTrue(out is BrainResult.Settings)
        out as BrainResult.Settings
        assertEquals(BrainSource.RULES, out.meta.source)
        assertTrue("confidence must end the route", out.meta.confidence >= RouterDefaults.RULES_SUFFICIENT)
        assertEquals(BASE, out.suggestion)
    }

    @Test fun aQuestionCueWithoutAQuestionMarkEndsTheRouteToo() {
        val model = AlwaysAskingModel()
        val out = runBlocking { router(model).routeTextOrAsk(req("what is the best quality for photos")) }
        assertEquals(0, model.calls)
        assertFalse(out is BrainResult.Ask)
    }

    @Test fun aTextThatIsNotAQuestionStillReachesTheModelOnce() {
        // The other side of the wire: the rule must not silence the model for everything, or the tests above
        // would pass by breaking the ask feature. One text, one read, one ask.
        val model = AlwaysAskingModel()
        val out = runBlocking { router(model).routeTextOrAsk(req("please make the report look nicer on the page")) }
        assertEquals(1, model.calls)
        assertTrue(out is BrainResult.Ask)
    }

    @Test fun anExplicitCommandIsNotSilenced() {
        val out = runBlocking { router(AlwaysAskingModel()).routeTextOrAsk(req("اطبع ٣ نسخ")) } as BrainResult.Settings
        assertEquals(3, out.suggestion.copies)
    }
}
